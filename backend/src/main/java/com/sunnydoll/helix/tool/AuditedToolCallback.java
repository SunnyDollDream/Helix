package com.sunnydoll.helix.tool;

import com.sunnydoll.helix.mapper.ToolInvocationLogMapper;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.po.ToolInvocationLog;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spring AI 2.0 {@link ToolCallback} 审计装饰器。
 * <p>在每次受限工具调用前后自动写入 {@code tool_invocation_log} 审计表、裁剪过长返回值，并推送
 * {@code TOOL_CALLED} 与 {@code TOOL_RESULT} SSE 实时事件。</p>
 */
@Slf4j
public class AuditedToolCallback implements ToolCallback {

    /** 审计表记录参数与返回值摘要的最大截断字符数 */
    private static final int MAX_LOG_SUMMARY_CHARS = 3000;
    /** 返回给大模型上下文的单次工具输出字符硬上限（防止上下文爆炸） */
    private static final int MAX_MODEL_OUTPUT_CHARS = 12000;

    /** 被装饰的底层 Spring AI 工具回调 */
    private final ToolCallback delegate;
    /** 当前任务执行上下文 */
    private final AgentExecutionContext execContext;
    /** 发起调用的 Agent 角色标识 */
    private final String agentRole;
    /** 工具调用审计表 Mapper */
    private final ToolInvocationLogMapper toolLogMapper;
    /** SSE 实时事件广播器 */
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 构造受限工具审计装饰器。
     *
     * @param delegate         底层工具回调
     * @param execContext      任务执行上下文
     * @param agentRole        Agent 角色标识
     * @param toolLogMapper    工具调用审计 Mapper
     * @param eventBroadcaster SSE 事件广播器
     */
    public AuditedToolCallback(ToolCallback delegate,
                               AgentExecutionContext execContext,
                               String agentRole,
                               ToolInvocationLogMapper toolLogMapper,
                               TaskEventBroadcaster eventBroadcaster) {
        this.delegate = delegate;
        this.execContext = execContext;
        this.agentRole = agentRole;
        this.toolLogMapper = toolLogMapper;
        this.eventBroadcaster = eventBroadcaster;
    }

    /**
     * 透传底层工具定义（名称、描述、JSON Schema）。
     *
     * @return 工具定义元数据
     */
    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    /**
     * 透传底层工具扩展元数据。
     *
     * @return 工具元数据
     */
    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    /**
     * 执行无上下文的工具调用并采集审计日志与 SSE 事件。
     *
     * @param toolInput JSON 格式工具入参
     * @return 裁剪后的工具执行输出
     */
    @Override
    public String call(String toolInput) {
        return invokeAndAudit(toolInput, null);
    }

    /**
     * 执行带 {@link ToolContext} 的工具调用并采集审计日志与 SSE 事件。
     *
     * @param toolInput   JSON 格式工具入参
     * @param toolContext Spring AI 工具上下文
     * @return 裁剪后的工具执行输出
     */
    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return invokeAndAudit(toolInput, toolContext);
    }

    /**
     * 统一执行工具调用、计时、异常捕获、审计落库及 {@code TOOL_CALLED} / {@code TOOL_RESULT} SSE 推送。
     *
     * @param toolInput   JSON 格式工具入参
     * @param toolContext 可选工具上下文
     * @return 返回给大模型的文本结果
     */
    private String invokeAndAudit(String toolInput, ToolContext toolContext) {
        String toolName = delegate.getToolDefinition().name();
        Long taskId = execContext != null ? execContext.getTaskId() : null;
        String safeArgsJson = normalizeJsonArgs(toolInput);

        if (taskId != null) {
            eventBroadcaster.publish(taskId, "TOOL_CALLED", Map.of(
                    "taskId", taskId,
                    "agentRole", agentRole,
                    "toolName", toolName,
                    "argsSummary", truncate(toolInput, 400)
            ));
        }

        long startNanos = System.nanoTime();
        boolean success = true;
        String rawResult;
        try {
            rawResult = (toolContext != null)
                    ? delegate.call(toolInput, toolContext)
                    : delegate.call(toolInput);
        } catch (Exception ex) {
            success = false;
            rawResult = "{\"error\": " + JsonUtils.toJsonSafe(ex.getMessage()) + "}";
            log.warn("任务 {} 工具 {} 执行异常: {}", taskId, toolName, ex.getMessage());
        }
        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
        String boundedOutput = truncate(rawResult, MAX_MODEL_OUTPUT_CHARS);

        if (taskId != null) {
            ToolInvocationLog logRow = new ToolInvocationLog();
            logRow.setTaskId(taskId);
            logRow.setAgentRole(agentRole);
            logRow.setToolName(toolName);
            logRow.setArgsJson(safeArgsJson);
            logRow.setResultSummary(truncate(boundedOutput, MAX_LOG_SUMMARY_CHARS));
            logRow.setSuccess(success);
            logRow.setLatencyMs(latencyMs);
            logRow.setCreatedAt(LocalDateTime.now());
            toolLogMapper.insert(logRow);

            Map<String, Object> resultPayload = new LinkedHashMap<>();
            resultPayload.put("taskId", taskId);
            resultPayload.put("agentRole", agentRole);
            resultPayload.put("toolName", toolName);
            resultPayload.put("success", success);
            resultPayload.put("latencyMs", latencyMs);
            resultPayload.put("summary", truncate(boundedOutput, 400));
            eventBroadcaster.publish(taskId, "TOOL_RESULT", resultPayload);
        }

        return boundedOutput;
    }

    /**
     * 确保写入 MySQL JSON 列的工具参数始终为合法 JSON 对象字符串。
     *
     * @param toolInput 原始工具入参文本
     * @return 语法合法的 JSON 字符串
     */
    private String normalizeJsonArgs(String toolInput) {
        if (toolInput == null || toolInput.isBlank()) {
            return "{}";
        }
        String trimmed = toolInput.trim();
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            return truncate(trimmed, MAX_LOG_SUMMARY_CHARS);
        }
        return JsonUtils.toJsonSafe(Map.of("raw", truncate(trimmed, 1500)));
    }

    /**
     * 按最大字符上限裁剪输出文本。
     *
     * @param text     原文本
     * @param maxChars 最大字符数
     * @return 裁剪后文本
     */
    private String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text != null ? text : "";
        }
        return text.substring(0, maxChars) + "\n...[truncated]";
    }
}
