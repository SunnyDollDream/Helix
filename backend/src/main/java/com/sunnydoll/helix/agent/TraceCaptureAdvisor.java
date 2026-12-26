package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.AgentExecutionTraceMapper;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.po.AgentExecutionTrace;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spring AI 2.0 全链路可观测性拦截器（{@link CallAdvisor}）。
 * <p>在每次模型调用前后自动执行取消检查与单任务 LLM 调用次数硬熔断，精准采集 Prompt/Completion Token 与耗时并落库至
 * {@code agent_execution_trace}，同时推送 {@code AGENT_COMPLETED} SSE 事件。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TraceCaptureAdvisor implements CallAdvisor {

    /** Advisor 上下文键：当前任务执行上下文对象 {@link AgentExecutionContext} */
    public static final String CTX_EXECUTION_CONTEXT = "helix.executionContext";
    /** Advisor 上下文键：当前调用归属的 Agent 角色名称 */
    public static final String CTX_AGENT_ROLE = "helix.agentRole";
    /** Advisor 上下文键：本次路由解析出的目标模型名称 */
    public static final String CTX_MODEL_NAME = "helix.modelName";
    /** Advisor 上下文键：当前所处修复轮次编号 */
    public static final String CTX_ROUND_NO = "helix.roundNo";

    /** 轨迹表中保存 Prompt 摘要与模型输出文本的最大截断字符数 */
    private static final int MAX_TRACE_TEXT_CHARS = 4000;

    private final AgentExecutionTraceMapper traceMapper;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 返回当前拦截器唯一名称。
     *
     * @return 拦截器名称
     */
    @Override
    public String getName() {
        return "HelixTraceCaptureAdvisor";
    }

    /**
     * 返回拦截器执行优先级（置为靠前位置以准确统计端到端耗时与 Token）。
     *
     * @return 优先级序号
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 100;
    }

    /**
     * 拦截同步模型调用：校验取消/熔断门限、执行下游调用、提取 Token Usage 落库并广播 SSE 进度。
     *
     * @param chatClientRequest Spring AI 2.0 请求对象
     * @param callAdvisorChain  下游拦截链
     * @return 模型响应对象
     */
    @Override
    public ChatClientResponse adviseCall(ChatClientRequest chatClientRequest, CallAdvisorChain callAdvisorChain) {
        Map<String, Object> ctx = chatClientRequest.context();
        AgentExecutionContext execCtx = (ctx != null && ctx.get(CTX_EXECUTION_CONTEXT) instanceof AgentExecutionContext c)
                ? c : null;

        // 1. 若绑定了任务上下文，先检查取消标志与单任务最大 LLM 调用次数硬熔断
        if (execCtx != null) {
            if (execCtx.isCancelled()) {
                throw new TaskCancelledException("任务已取消，中止模型调用");
            }
            int currentCalls = execCtx.incrementLlmCalls();
            if (execCtx.getMaxLlmCalls() > 0 && currentCalls > execCtx.getMaxLlmCalls()) {
                throw new LlmBudgetExceededException("单任务模型调用次数已达熔断上限（" + execCtx.getMaxLlmCalls() + " 次）");
            }
        }

        String agentRole = resolveString(ctx, CTX_AGENT_ROLE, execCtx != null ? execCtx.getCurrentRole() : "SYSTEM");
        String modelName = resolveString(ctx, CTX_MODEL_NAME, "unknown");
        int roundNo = resolveInt(ctx, CTX_ROUND_NO, execCtx != null ? execCtx.getCurrentRound() : 0);
        String promptSummary = truncate(chatClientRequest.prompt() != null ? chatClientRequest.prompt().getContents() : "",
                MAX_TRACE_TEXT_CHARS);

        long startNanos = System.nanoTime();
        try {
            ChatClientResponse response = callAdvisorChain.nextCall(chatClientRequest);
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            recordTraceSuccess(execCtx, agentRole, modelName, roundNo, promptSummary, response, latencyMs);
            return response;
        } catch (RuntimeException ex) {
            long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            recordTraceFailure(execCtx, agentRole, modelName, roundNo, promptSummary, ex, latencyMs);
            throw ex;
        }
    }

    /**
     * 记录成功的模型调用轨迹并推送 {@code AGENT_COMPLETED} SSE 事件。
     *
     * @param execCtx       任务执行上下文（无关联任务时跳过落库）
     * @param agentRole     Agent 角色标识
     * @param modelName     实际模型名
     * @param roundNo       当前轮次号
     * @param promptSummary 裁剪后的输入摘要
     * @param response      模型响应
     * @param latencyMs     调用耗时（毫秒）
     */
    private void recordTraceSuccess(AgentExecutionContext execCtx,
                                    String agentRole,
                                    String modelName,
                                    int roundNo,
                                    String promptSummary,
                                    ChatClientResponse response,
                                    long latencyMs) {
        if (execCtx == null || execCtx.getTaskId() == null) {
            return;
        }
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        String outputText = "";

        ChatResponse chatResponse = response != null ? response.chatResponse() : null;
        if (chatResponse != null) {
            if (chatResponse.getMetadata() != null && chatResponse.getMetadata().getUsage() != null) {
                Usage usage = chatResponse.getMetadata().getUsage();
                promptTokens = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
                completionTokens = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
                totalTokens = usage.getTotalTokens() != null ? usage.getTotalTokens() : (promptTokens + completionTokens);
            }
            if (chatResponse.getResult() != null && chatResponse.getResult().getOutput() != null
                    && chatResponse.getResult().getOutput().getText() != null) {
                outputText = chatResponse.getResult().getOutput().getText();
            }
        }

        AgentExecutionTrace trace = new AgentExecutionTrace();
        trace.setTaskId(execCtx.getTaskId());
        trace.setUserId(execCtx.getUserId());
        trace.setStepOrder(execCtx.nextStepOrder());
        trace.setRoundNo(roundNo);
        trace.setAgentRole(agentRole);
        trace.setModelName(modelName);
        trace.setPromptSummary(promptSummary);
        trace.setOutputJson(truncate(outputText, MAX_TRACE_TEXT_CHARS));
        trace.setPromptTokens(promptTokens);
        trace.setCompletionTokens(completionTokens);
        trace.setTotalTokens(totalTokens);
        trace.setLatencyMs(latencyMs);
        trace.setSuccess(true);
        trace.setCreatedAt(LocalDateTime.now());
        traceMapper.insert(trace);

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("taskId", execCtx.getTaskId());
        eventPayload.put("traceId", trace.getId());
        eventPayload.put("agentRole", agentRole);
        eventPayload.put("modelName", modelName);
        eventPayload.put("roundNo", roundNo);
        eventPayload.put("promptTokens", promptTokens);
        eventPayload.put("completionTokens", completionTokens);
        eventPayload.put("totalTokens", totalTokens);
        eventPayload.put("latencyMs", latencyMs);
        eventPayload.put("success", true);
        eventBroadcaster.publish(execCtx.getTaskId(), "AGENT_COMPLETED", eventPayload);
    }

    /**
     * 记录失败的模型调用轨迹并广播失败事件，便于后续故障复盘与回放。
     *
     * @param execCtx       任务执行上下文
     * @param agentRole     Agent 角色标识
     * @param modelName     实际模型名
     * @param roundNo       当前轮次号
     * @param promptSummary 输入摘要
     * @param ex            捕获的运行时异常
     * @param latencyMs     调用耗时（毫秒）
     */
    private void recordTraceFailure(AgentExecutionContext execCtx,
                                    String agentRole,
                                    String modelName,
                                    int roundNo,
                                    String promptSummary,
                                    RuntimeException ex,
                                    long latencyMs) {
        if (execCtx == null || execCtx.getTaskId() == null) {
            return;
        }
        AgentExecutionTrace trace = new AgentExecutionTrace();
        trace.setTaskId(execCtx.getTaskId());
        trace.setUserId(execCtx.getUserId());
        trace.setStepOrder(execCtx.nextStepOrder());
        trace.setRoundNo(roundNo);
        trace.setAgentRole(agentRole);
        trace.setModelName(modelName);
        trace.setPromptSummary(promptSummary);
        trace.setPromptTokens(0);
        trace.setCompletionTokens(0);
        trace.setTotalTokens(0);
        trace.setLatencyMs(latencyMs);
        trace.setSuccess(false);
        trace.setErrorMessage(truncate(ex.getMessage(), 1000));
        trace.setCreatedAt(LocalDateTime.now());
        traceMapper.insert(trace);

        eventBroadcaster.publish(execCtx.getTaskId(), "AGENT_COMPLETED", Map.of(
                "taskId", execCtx.getTaskId(),
                "traceId", trace.getId(),
                "agentRole", agentRole,
                "modelName", modelName,
                "roundNo", roundNo,
                "latencyMs", latencyMs,
                "success", false,
                "error", truncate(ex.getMessage(), 300)
        ));
    }

    /**
     * 从 Advisor 上下文 Map 安全读取字符串属性。
     *
     * @param ctx          上下文 Map
     * @param key          键名
     * @param defaultValue 缺省值
     * @return 读取结果或缺省值
     */
    private String resolveString(Map<String, Object> ctx, String key, String defaultValue) {
        if (ctx != null && ctx.get(key) instanceof String str && !str.isBlank()) {
            return str;
        }
        return defaultValue;
    }

    /**
     * 从 Advisor 上下文 Map 安全读取整数属性。
     *
     * @param ctx          上下文 Map
     * @param key          键名
     * @param defaultValue 缺省值
     * @return 读取结果或缺省值
     */
    private int resolveInt(Map<String, Object> ctx, String key, int defaultValue) {
        if (ctx != null && ctx.get(key) instanceof Number num) {
            return num.intValue();
        }
        return defaultValue;
    }

    /**
     * 裁剪超长文本以控制轨迹表存储体积。
     *
     * @param text     原始文本
     * @param maxChars 最大字符数
     * @return 裁剪后文本
     */
    private String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text != null ? text : "";
        }
        return text.substring(0, maxChars) + "...[truncated]";
    }

    /**
     * 任务已被取消导致的受控中断异常（编排器捕获后将状态落为 CANCELLED）。
     */
    public static class TaskCancelledException extends HelixBaseException {
        /**
         * 构造取消中断异常。
         *
         * @param message 取消说明
         */
        public TaskCancelledException(String message) {
            super(ResultEnum.FAILURE, message);
        }
    }

    /**
     * 单任务 LLM 调用次数达到硬熔断上限异常（编排器捕获后将状态转交 NEED_HUMAN_REVIEW）。
     */
    public static class LlmBudgetExceededException extends HelixBaseException {
        /**
         * 构造模型调用预算超限异常。
         *
         * @param message 超限说明
         */
        public LlmBudgetExceededException(String message) {
            super(ResultEnum.FAILURE, message);
        }
    }
}
