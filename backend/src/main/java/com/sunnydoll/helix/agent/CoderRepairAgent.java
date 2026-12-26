package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.pojo.domain.contract.*;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.tool.TaskToolFactory;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;

/**
 * 实现与修复 Agent（CoderRepairAgent）：负责首次代码修改与单元测试补充（{@code IMPLEMENTING}），
 * 以及沙箱编译/单测失败后的迭代自动修复（{@code REPAIRING}）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CoderRepairAgent {

    /** 结构化 JSON 容错解析最大重试次数 */
    private static final int MAX_PARSE_RETRIES = 2;

    /** 兜底系统提示词 */
    private static final String FALLBACK_PROMPT =
            "你是 Helix 实现与修复 Agent。请通过 replace_code/create_file 修改代码并补充单元测试，最后仅输出 ImplementationSummary JSON 代码块。";

    private final ModelRouter modelRouter;
    private final TaskToolFactory toolFactory;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 执行单轮代码实现或基于失败测试报告的迭代修复。
     *
     * @param task              维护任务实体
     * @param workspaceRoot     任务隔离工作区根目录
     * @param diagnosis         诊断报告
     * @param fixPlan           已批准的修复计划
     * @param lastVerification  上一轮沙箱验证失败报告（首次实施时为 null）
     * @param currentDiff       当前工作区最新 Unified Diff（首次实施时可为空）
     * @param execContext       任务执行上下文
     * @param retrievalChannels 混合检索通道开关
     * @return 本轮代码实现或修复摘要 {@link ImplementationSummary}
     */
    public ImplementationSummary implementOrRepair(MaintenanceTask task,
                                                   Path workspaceRoot,
                                                   DiagnosisReport diagnosis,
                                                   FixPlan fixPlan,
                                                   VerificationReport lastVerification,
                                                   String currentDiff,
                                                   AgentExecutionContext execContext,
                                                   RetrievalChannels retrievalChannels) {
        boolean isRepairRound = lastVerification != null;
        execContext.setCurrentRole("CODER_REPAIR");
        eventBroadcaster.publish(task.getId(), "AGENT_STARTED", Map.of(
                "taskId", task.getId(),
                "agentRole", "CODER_REPAIR",
                "roundNo", execContext.getCurrentRound(),
                "message", isRepairRound
                        ? "实现与修复 Agent 启动第 " + execContext.getCurrentRound() + " 轮失败修复"
                        : "实现与修复 Agent 启动：按方案修改源码并补充单元测试"
        ));

        ToolCallback[] tools = toolFactory.buildCoderRepairTools(execContext, workspaceRoot, retrievalChannels);
        String systemPrompt = PromptTemplateLoader.load("coder-repair-agent.md", FALLBACK_PROMPT);
        String baseUserPrompt = buildUserPrompt(task, diagnosis, fixPlan, lastVerification, currentDiff);

        return executeWithRetry(baseUserPrompt, systemPrompt, execContext, tools);
    }

    /**
     * 基准对比实验（{@code BASELINE_LLM} / {@code BASELINE_SINGLE_AGENT}）专用单次直改入口：
     * 不依赖前置诊断报告与修复方案，直接基于原始问题描述与受限工具执行单轮代码修改并输出 {@link ImplementationSummary}。
     *
     * @param task            维护任务实体
     * @param tools           按基线模式裁剪后的授权工具数组
     * @param modeDescription 基线模式中文说明
     * @param execContext     任务执行上下文
     * @return 单轮代码实现摘要
     */
    public ImplementationSummary implementDirectBaseline(MaintenanceTask task,
                                                         ToolCallback[] tools,
                                                         String modeDescription,
                                                         AgentExecutionContext execContext) {
        execContext.setCurrentRole("CODER_REPAIR");
        eventBroadcaster.publish(task.getId(), "AGENT_STARTED", Map.of(
                "taskId", task.getId(),
                "agentRole", "CODER_REPAIR",
                "roundNo", execContext.getCurrentRound(),
                "message", modeDescription + "：单轮直接修改代码并补充单元测试"
        ));

        String systemPrompt = PromptTemplateLoader.load("coder-repair-agent.md", FALLBACK_PROMPT);
        StringBuilder sb = new StringBuilder();
        sb.append("## 基准评测单轮直接修复任务（").append(modeDescription).append("）\n")
                .append("- 类型：").append(task.getTaskType()).append("\n")
                .append("- 标题：").append(task.getTitle()).append("\n")
                .append("- 详细描述：\n").append(task.getDescription()).append("\n\n")
                .append("请直接使用可用工具定位并修改代码、补充单元测试，最后仅输出符合 ImplementationSummary 结构的合法 JSON 代码块。");
        return executeWithRetry(sb.toString(), systemPrompt, execContext, tools);
    }

    /**
     * 带 JSON 容错重试执行代码实现/修复模型推理并解析为 {@link ImplementationSummary}。
     *
     * @param baseUserPrompt 初始用户提示词
     * @param systemPrompt   系统提示词
     * @param execContext    任务执行上下文
     * @param tools          授权的读写与 Git 工具数组
     * @return 解析成功的实施摘要
     */
    private ImplementationSummary executeWithRetry(String baseUserPrompt,
                                                   String systemPrompt,
                                                   AgentExecutionContext execContext,
                                                   ToolCallback[] tools) {
        String currentPrompt = baseUserPrompt;
        IllegalArgumentException lastError = null;
        for (int attempt = 0; attempt <= MAX_PARSE_RETRIES; attempt++) {
            String raw = modelRouter.callText(
                    execContext.getModelPreset(),
                    0.2,
                    "CODER_REPAIR",
                    systemPrompt,
                    currentPrompt,
                    execContext,
                    tools);
            try {
                return JsonBlockExtractor.extractAndParse(raw, ImplementationSummary.class);
            } catch (IllegalArgumentException ex) {
                lastError = ex;
                log.warn("任务 {} CoderRepairAgent 第 {} 次 JSON 解析失败: {}",
                        execContext.getTaskId(), attempt + 1, ex.getMessage());
                currentPrompt = baseUserPrompt + "\n\n【格式修正提醒】请仅输出符合 ImplementationSummary 结构的合法 JSON 代码块（错误："
                        + ex.getMessage() + "）。";
            }
        }
        throw lastError != null ? lastError : new IllegalArgumentException("CoderRepairAgent 输出解析失败");
    }

    /**
     * 拼装代码实施或失败修复的用户提示词。
     *
     * @param task             维护任务实体
     * @param diagnosis        诊断报告
     * @param fixPlan          修复计划
     * @param lastVerification 上一轮失败验证报告（首次实施为 null）
     * @param currentDiff      当前工作区 Diff
     * @return 拼装完成的用户提示词
     */
    private String buildUserPrompt(MaintenanceTask task,
                                   DiagnosisReport diagnosis,
                                   FixPlan fixPlan,
                                   VerificationReport lastVerification,
                                   String currentDiff) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 维护任务\n")
                .append("- 类型：").append(task.getTaskType()).append("\n")
                .append("- 标题：").append(task.getTitle()).append("\n")
                .append("- 描述：\n").append(task.getDescription()).append("\n\n");

        sb.append("## 诊断报告\n```json\n").append(JsonUtils.toJsonSafe(diagnosis)).append("\n```\n\n");
        sb.append("## 已批准的执行计划（FixPlan）\n```json\n").append(JsonUtils.toJsonSafe(fixPlan)).append("\n```\n\n");

        if (lastVerification != null) {
            sb.append("## 上一轮 Docker 沙箱验证失败反馈（请针对以下编译或测试失败进行精准修复）\n")
                    .append("```json\n").append(JsonUtils.toJsonSafe(lastVerification)).append("\n```\n\n");
            if (currentDiff != null && !currentDiff.isBlank()) {
                sb.append("## 当前工作区已修改 Diff\n```diff\n")
                        .append(currentDiff.length() > 4000 ? currentDiff.substring(0, 4000) + "\n...[truncated]" : currentDiff)
                        .append("\n```\n\n");
            }
            sb.append("请使用 `read_file` / `replace_code` / `create_file` / `get_git_diff` 修正错误后输出 ImplementationSummary JSON 代码块。");
        } else {
            sb.append("请严格按 FixPlan 调用 `read_file` / `replace_code` / `create_file` 实施修改与单元测试补充，收尾前调用 `get_git_diff` 自检并输出 ImplementationSummary JSON 代码块。");
        }
        return sb.toString();
    }
}
