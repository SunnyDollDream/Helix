package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.CodeReviewReport;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.model.result.index.GitCochangeItemResult;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 独立代码审查 Agent（ReviewerAgent）：以完全独立上下文（无工具）审查最终 Git Diff、沙箱验证结果与 Git 共变遗漏情况，
 * 输出 {@link CodeReviewReport}。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReviewerAgent {

    /** 结构化 JSON 容错解析最大重试次数 */
    private static final int MAX_PARSE_RETRIES = 2;

    /** 兜底审查提示词 */
    private static final String FALLBACK_PROMPT =
            "你是 Helix 独立代码审查 Agent，请以审慎的第三方视角审查最终代码补丁与测试报告。";

    /** 追加至系统提示词的严格 CodeReviewReport JSON 输出契约 */
    private static final String OUTPUT_SCHEMA_SUFFIX = """

            ## 输出格式要求
            请仅输出一个合法的 `json` 代码块，字段严格匹配 `CodeReviewReport`：
            ```json
            {
              "overallRating": "APPROVE",
              "recommendMerge": true,
              "summary": "代码审查总体结论",
              "potentialSideEffects": ["如无明显副作用则留空数组"],
              "cochangeOmissionWarnings": ["如无共变遗漏则留空数组"],
              "testCoverageAssessment": "单元测试覆盖度评估说明"
            }
            ```
            """;

    private final ModelRouter modelRouter;
    private final CodeRetrievalService codeRetrievalService;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 对通过沙箱验证的最终补丁执行独立代码审查（默认启用 Git 共变遗漏核查提示）。
     *
     * @param task         维护任务实体
     * @param finalDiff    最终 Unified Git Diff
     * @param changedFiles 最终变更文件路径列表
     * @param verification 沙箱验证通过报告
     * @param execContext  任务执行上下文
     * @return 独立代码审查报告 {@link CodeReviewReport}
     */
    public CodeReviewReport review(MaintenanceTask task,
                                   String finalDiff,
                                   List<String> changedFiles,
                                   VerificationReport verification,
                                   AgentExecutionContext execContext) {
        return review(task, finalDiff, changedFiles, verification, execContext, true);
    }

    /**
     * 对通过沙箱验证的最终补丁执行独立代码审查，支持在消融实验中显式开关 Git 共变遗漏提示。
     *
     * @param task               维护任务实体
     * @param finalDiff          最终 Unified Git Diff
     * @param changedFiles       最终变更文件路径列表
     * @param verification       沙箱验证通过报告
     * @param execContext        任务执行上下文
     * @param enableGitEvolution 是否启用 Git 共变遗漏核查提示
     * @return 独立代码审查报告 {@link CodeReviewReport}
     */
    public CodeReviewReport review(MaintenanceTask task,
                                   String finalDiff,
                                   List<String> changedFiles,
                                   VerificationReport verification,
                                   AgentExecutionContext execContext,
                                   boolean enableGitEvolution) {
        execContext.setCurrentRole("REVIEWER");
        eventBroadcaster.publish(task.getId(), "AGENT_STARTED", Map.of(
                "taskId", task.getId(),
                "agentRole", "REVIEWER",
                "roundNo", execContext.getCurrentRound(),
                "message", "独立代码审查 Agent 启动：审查最终 Diff、副作用与共变完整性"
        ));

        // 确定性计算本次实际修改文件相对于 Git 历史高频共变表的潜在遗漏文件清单
        List<String> deterministicCochangeAlerts = enableGitEvolution
                ? collectCochangeOmissionHints(task.getRepoId(), changedFiles)
                : List.of();

        String systemPrompt = PromptTemplateLoader.load("reviewer-agent.md", FALLBACK_PROMPT) + OUTPUT_SCHEMA_SUFFIX;
        String baseUserPrompt = buildUserPrompt(task, finalDiff, changedFiles, verification, deterministicCochangeAlerts);

        return executeWithRetry(baseUserPrompt, systemPrompt, execContext);
    }

    /**
     * 带 JSON 容错重试执行独立审查模型调用并反序列化为 {@link CodeReviewReport}。
     *
     * @param baseUserPrompt 初始用户提示词
     * @param systemPrompt   系统提示词
     * @param execContext    任务执行上下文
     * @return 解析成功的审查报告
     */
    private CodeReviewReport executeWithRetry(String baseUserPrompt,
                                              String systemPrompt,
                                              AgentExecutionContext execContext) {
        String currentPrompt = baseUserPrompt;
        IllegalArgumentException lastError = null;
        for (int attempt = 0; attempt <= MAX_PARSE_RETRIES; attempt++) {
            String raw = modelRouter.callText(
                    execContext.getModelPreset(),
                    0.1,
                    "REVIEWER",
                    systemPrompt,
                    currentPrompt,
                    execContext);
            try {
                return JsonBlockExtractor.extractAndParse(raw, CodeReviewReport.class);
            } catch (IllegalArgumentException ex) {
                lastError = ex;
                log.warn("任务 {} ReviewerAgent 第 {} 次 JSON 解析失败: {}",
                        execContext.getTaskId(), attempt + 1, ex.getMessage());
                currentPrompt = baseUserPrompt + "\n\n【格式修正提醒】请仅输出符合 CodeReviewReport 结构的合法 JSON 代码块（错误："
                        + ex.getMessage() + "）。";
            }
        }
        throw lastError != null ? lastError : new IllegalArgumentException("ReviewerAgent 输出解析失败");
    }

    /**
     * 针对最终修改文件列表，检查是否存在高置信度历史共变文件未被同步触及，生成确定性核查提示。
     *
     * @param repoId       仓库 ID
     * @param changedFiles 本次实际变更文件列表
     * @return 共变核查提示文案列表
     */
    private List<String> collectCochangeOmissionHints(Long repoId, List<String> changedFiles) {
        if (changedFiles == null || changedFiles.isEmpty()) {
            return List.of();
        }
        Set<String> changedSet = new HashSet<>(changedFiles);
        List<String> hints = new ArrayList<>();
        for (String file : changedFiles) {
            List<GitCochangeItemResult> items = codeRetrievalService.getGitCochange(repoId, file, 5);
            for (GitCochangeItemResult item : items) {
                if (item.cochangeCount() >= 3 && item.confidence() >= 0.70 && !changedSet.contains(item.relatedFile())) {
                    hints.add(String.format("文件 %s 历史上与 %s 共变 %d 次（置信度 %.0f%%），但本次未修改后者",
                            file, item.relatedFile(), item.cochangeCount(), item.confidence() * 100));
                }
            }
        }
        return hints;
    }

    /**
     * 拼装独立代码审查 Agent 的用户输入文本。
     *
     * @param task            维护任务实体
     * @param finalDiff       最终 Unified Diff
     * @param changedFiles    变更文件清单
     * @param verification    沙箱验证报告
     * @param cochangeAlerts  共变遗漏提示
     * @return 用户提示词文本
     */
    private String buildUserPrompt(MaintenanceTask task,
                                   String finalDiff,
                                   List<String> changedFiles,
                                   VerificationReport verification,
                                   List<String> cochangeAlerts) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 原始维护需求\n")
                .append("- 标题：").append(task.getTitle()).append("\n")
                .append("- 描述：\n").append(task.getDescription()).append("\n\n");

        sb.append("## 变更文件列表\n").append(JsonUtils.toJsonSafe(changedFiles)).append("\n\n");
        sb.append("## 最终 Unified Git Diff\n```diff\n")
                .append(finalDiff != null && finalDiff.length() > 6000
                        ? finalDiff.substring(0, 6000) + "\n...[truncated]"
                        : (finalDiff != null ? finalDiff : ""))
                .append("\n```\n\n");

        sb.append("## Docker 沙箱验证结果\n```json\n").append(JsonUtils.toJsonSafe(verification)).append("\n```\n\n");
        if (!cochangeAlerts.isEmpty()) {
            sb.append("## Git 历史共变遗漏核查提示\n");
            for (String alert : cochangeAlerts) {
                sb.append("- ").append(alert).append("\n");
            }
            sb.append("\n");
        }
        sb.append("请以独立第三方审查视角输出 CodeReviewReport JSON 代码块。");
        return sb.toString();
    }
}
