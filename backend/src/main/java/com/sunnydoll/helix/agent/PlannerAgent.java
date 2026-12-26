package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.contract.FixPlan;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.model.result.index.GitCochangeItemResult;
import com.sunnydoll.helix.pojo.model.result.index.SimilarFixCommitResult;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 方案规划 Agent（PlannerAgent）：纯结构化决策节点（不绑定工具），结合诊断报告、本仓库历史相似 Fix 案例
 * （Commit-as-Memory）与 Git 共变文件提示，生成可执行修改计划 {@link FixPlan}。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlannerAgent {

    /** 结构化 JSON 容错解析最大重试次数 */
    private static final int MAX_PARSE_RETRIES = 2;

    /** 兜底规划提示词 */
    private static final String FALLBACK_PROMPT =
            "你是 Helix 方案规划 Agent，负责将诊断报告转化为最小改动、可验证的 Java 修复与测试计划。";

    /** 追加至系统提示词的严格 FixPlan JSON 输出契约说明 */
    private static final String OUTPUT_SCHEMA_SUFFIX = """

            ## 输出格式要求
            请仅输出一个合法的 `json` 代码块，字段严格匹配 `FixPlan`：
            ```json
            {
              "summary": "修复方案总体摘要",
              "steps": [
                {
                  "order": 1,
                  "targetFile": "src/main/java/...",
                  "action": "MODIFY",
                  "description": "具体修改点说明"
                }
              ],
              "plannedTestCases": ["正常路径测试", "缺陷复现测试", "边界与空值测试"],
              "targetFiles": ["src/main/java/...", "src/test/java/..."],
              "llmSuggestedRiskLevel": "LOW",
              "riskReason": "风险评级及共变文件核查理由"
            }
            ```
            """;

    private final ModelRouter modelRouter;
    private final CodeRetrievalService codeRetrievalService;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 基于诊断报告与仓库演进经验生成修改与测试规划方案（默认启用 Commit-as-Memory 与 Git 共变提示）。
     *
     * @param task             维护任务实体
     * @param diagnosis        诊断分析报告
     * @param rejectionComment 若由人工打回重规划，附带审批人的修改意见（首次规划为 null）
     * @param execContext      任务执行上下文
     * @return 结构化修改方案 {@link FixPlan}
     */
    public FixPlan plan(MaintenanceTask task,
                        DiagnosisReport diagnosis,
                        String rejectionComment,
                        AgentExecutionContext execContext) {
        return plan(task, diagnosis, rejectionComment, execContext, true);
    }

    /**
     * 基于诊断报告生成修改与测试规划方案，支持在消融实验中显式开关 Git 历史修复经验与共变提示注入。
     *
     * @param task               维护任务实体
     * @param diagnosis          诊断分析报告
     * @param rejectionComment   若由人工打回重规划，附带审批人的修改意见（首次规划为 null）
     * @param execContext        任务执行上下文
     * @param enableGitEvolution 是否启用 Commit-as-Memory 与 Git 共变提示（消融实验去除 Git 时为 false）
     * @return 结构化修改方案 {@link FixPlan}
     */
    public FixPlan plan(MaintenanceTask task,
                        DiagnosisReport diagnosis,
                        String rejectionComment,
                        AgentExecutionContext execContext,
                        boolean enableGitEvolution) {
        execContext.setCurrentRole("PLANNER");
        eventBroadcaster.publish(task.getId(), "AGENT_STARTED", Map.of(
                "taskId", task.getId(),
                "agentRole", "PLANNER",
                "roundNo", execContext.getCurrentRound(),
                "message", enableGitEvolution
                        ? "方案规划 Agent 启动：结合历史相似 Fix 案例与共变提示生成修复计划"
                        : "方案规划 Agent 启动（消融模式：未注入 Git 演进与历史修复经验）"
        ));

        // 1. 检索本仓库历史上最相似的 3 条 Bugfix 案例（Commit-as-Memory 动态 Few-Shot）
        List<SimilarFixCommitResult> similarFixes = List.of();
        // 2. 收集受影响文件的 Git 高频共变提示（文件路径 -> 共变关联列表）
        Map<String, List<GitCochangeItemResult>> cochangeHints = new LinkedHashMap<>();
        if (enableGitEvolution) {
            String memoryQuery = task.getTitle() + " " + (diagnosis != null && diagnosis.rootCauses() != null
                    ? String.join(" ", diagnosis.rootCauses()) : "");
            similarFixes = codeRetrievalService.searchSimilarFixCommits(task.getRepoId(), memoryQuery, 3);
            if (diagnosis != null && diagnosis.impactedFiles() != null) {
                for (String file : diagnosis.impactedFiles()) {
                    List<GitCochangeItemResult> items = codeRetrievalService.getGitCochange(task.getRepoId(), file, 5);
                    if (!items.isEmpty()) {
                        cochangeHints.put(file, items);
                    }
                }
            }
        }

        String systemPrompt = PromptTemplateLoader.load("planner-agent.md", FALLBACK_PROMPT) + OUTPUT_SCHEMA_SUFFIX;
        String baseUserPrompt = buildUserPrompt(task, diagnosis, similarFixes, cochangeHints, rejectionComment);

        return executeWithRetry(baseUserPrompt, systemPrompt, execContext);
    }

    /**
     * 带 JSON 容错重试执行方案规划模型调用并反序列化为 {@link FixPlan}。
     *
     * @param baseUserPrompt 初始用户提示词
     * @param systemPrompt   系统提示词
     * @param execContext    任务执行上下文
     * @return 解析成功的修复方案
     */
    private FixPlan executeWithRetry(String baseUserPrompt,
                                     String systemPrompt,
                                     AgentExecutionContext execContext) {
        String currentPrompt = baseUserPrompt;
        IllegalArgumentException lastError = null;
        for (int attempt = 0; attempt <= MAX_PARSE_RETRIES; attempt++) {
            String raw = modelRouter.callText(
                    execContext.getModelPreset(),
                    0.2,
                    "PLANNER",
                    systemPrompt,
                    currentPrompt,
                    execContext);
            try {
                return JsonBlockExtractor.extractAndParse(raw, FixPlan.class);
            } catch (IllegalArgumentException ex) {
                lastError = ex;
                log.warn("任务 {} PlannerAgent 第 {} 次 JSON 解析失败: {}",
                        execContext.getTaskId(), attempt + 1, ex.getMessage());
                currentPrompt = baseUserPrompt + "\n\n【格式修正提醒】请仅输出符合 FixPlan 结构的合法 JSON 代码块（错误："
                        + ex.getMessage() + "）。";
            }
        }
        throw lastError != null ? lastError : new IllegalArgumentException("PlannerAgent 输出解析失败");
    }

    /**
     * 拼装方案规划用户输入上下文。
     *
     * @param task             任务实体
     * @param diagnosis        诊断报告
     * @param similarFixes     历史相似修复案例
     * @param cochangeHints    受影响文件的 Git 共变提示映射
     * @param rejectionComment 人工打回意见
     * @return 用户提示词文本
     */
    private String buildUserPrompt(MaintenanceTask task,
                                   DiagnosisReport diagnosis,
                                   List<SimilarFixCommitResult> similarFixes,
                                   Map<String, List<GitCochangeItemResult>> cochangeHints,
                                   String rejectionComment) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 维护任务信息\n")
                .append("- 类型：").append(task.getTaskType()).append("\n")
                .append("- 标题：").append(task.getTitle()).append("\n")
                .append("- 描述：\n").append(task.getDescription()).append("\n\n");

        sb.append("## 诊断分析报告（DiagnosisReport）\n```json\n")
                .append(JsonUtils.toJsonSafe(diagnosis)).append("\n```\n\n");

        if (!similarFixes.isEmpty()) {
            sb.append("## 本仓库历史相似 Bugfix 案例（Commit-as-Memory，请遵循既有代码与异常风格）\n")
                    .append(JsonUtils.toJsonSafe(similarFixes)).append("\n\n");
        }
        if (!cochangeHints.isEmpty()) {
            sb.append("## 受影响文件的 Git 历史高频共变提示（请评估是否需同步修改）\n")
                    .append(JsonUtils.toJsonSafe(cochangeHints)).append("\n\n");
        }
        if (rejectionComment != null && !rejectionComment.isBlank()) {
            sb.append("## 审批人打回重规划意见（请务必按以下要求调整计划）\n")
                    .append(rejectionComment.trim()).append("\n\n");
        }
        sb.append("请输出最小改动、可测试验证的 FixPlan JSON 代码块。");
        return sb.toString();
    }
}
