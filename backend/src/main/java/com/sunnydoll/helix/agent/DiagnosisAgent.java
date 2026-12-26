package com.sunnydoll.helix.agent;

import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.pojo.domain.contract.*;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.tool.TaskToolFactory;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;

/**
 * 诊断分析 Agent（DiagnosisAgent）：结合 Code-HyDE 查询改写与缺陷模式排查假设，持只读工具自主多轮取证并输出 {@link DiagnosisReport}。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DiagnosisAgent {

    /** 结构化 JSON 容错解析最大重试次数（符合 FR-04-06 规范 <= 2 次） */
    private static final int MAX_PARSE_RETRIES = 2;

    /** 兜底系统提示词 */
    private static final String FALLBACK_PROMPT =
            "你是 Helix 诊断分析 Agent。请通过只读工具排查源码并仅输出符合 DiagnosisReport 结构的 JSON 代码块。";

    private final ModelRouter modelRouter;
    private final TaskToolFactory toolFactory;
    private final QueryRewriteService queryRewriteService;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 执行缺陷根因定位与影响链路诊断。
     *
     * @param task              维护任务实体
     * @param workspaceRoot     任务隔离工作区根目录
     * @param execContext       任务执行上下文
     * @param retrievalChannels 检索通道与改写消融开关
     * @return 结构化诊断报告 {@link DiagnosisReport}
     */
    public DiagnosisReport diagnose(MaintenanceTask task,
                                    Path workspaceRoot,
                                    AgentExecutionContext execContext,
                                    RetrievalChannels retrievalChannels) {
        execContext.setCurrentRole("DIAGNOSIS");
        eventBroadcaster.publish(task.getId(), "AGENT_STARTED", Map.of(
                "taskId", task.getId(),
                "agentRole", "DIAGNOSIS",
                "roundNo", execContext.getCurrentRound(),
                "message", "诊断分析 Agent 启动：执行 Code-HyDE 查询改写与四维线索排查"
        ));

        // 1. 预先执行仓库词表扩展 + Code-HyDE 查询改写，提取 2~3 条缺陷模式假设作为候选排查清单
        String initialQuery = task.getTitle() + "\n" + task.getDescription();
        QueryRewriteResult rewrite = queryRewriteService.rewrite(
                task.getRepoId(), initialQuery, retrievalChannels, execContext);

        // 2. 装配最小权限只读与四维检索工具集
        ToolCallback[] tools = toolFactory.buildDiagnosisTools(execContext, workspaceRoot, retrievalChannels);
        String systemPrompt = PromptTemplateLoader.load("diagnosis-agent.md", FALLBACK_PROMPT);
        String baseUserPrompt = buildUserPrompt(task, rewrite);

        return executeWithRetry(baseUserPrompt, systemPrompt, execContext, tools);
    }

    /**
     * 带 JSON 容错重试（最多 2 次）执行模型推理与 {@link DiagnosisReport} 反序列化。
     *
     * @param baseUserPrompt 初始用户提示词
     * @param systemPrompt   系统提示词
     * @param execContext    任务执行上下文
     * @param tools          授权工具回调数组
     * @return 解析成功的诊断报告
     */
    private DiagnosisReport executeWithRetry(String baseUserPrompt,
                                             String systemPrompt,
                                             AgentExecutionContext execContext,
                                             ToolCallback[] tools) {
        String currentPrompt = baseUserPrompt;
        IllegalArgumentException lastParseError = null;
        for (int attempt = 0; attempt <= MAX_PARSE_RETRIES; attempt++) {
            String raw = modelRouter.callText(
                    execContext.getModelPreset(),
                    0.2,
                    "DIAGNOSIS",
                    systemPrompt,
                    currentPrompt,
                    execContext,
                    tools);
            try {
                return JsonBlockExtractor.extractAndParse(raw, DiagnosisReport.class);
            } catch (IllegalArgumentException ex) {
                lastParseError = ex;
                log.warn("任务 {} DiagnosisAgent 第 {} 次 JSON 解析失败: {}",
                        execContext.getTaskId(), attempt + 1, ex.getMessage());
                currentPrompt = baseUserPrompt + "\n\n【格式修正提醒】你上一次输出未能解析为合法 DiagnosisReport JSON（错误："
                        + ex.getMessage() + "）。请直接输出且仅输出一个合法的 ```json ... ``` 代码块。";
            }
        }
        throw lastParseError != null ? lastParseError : new IllegalArgumentException("DiagnosisAgent 输出解析失败");
    }

    /**
     * 拼装诊断分析 Agent 的用户输入上下文（融入词表命中术语、候选标识符与 2~3 条缺陷模式排查假设）。
     *
     * @param task    维护任务实体
     * @param rewrite 前置查询改写结果
     * @return 结构化用户提示词
     */
    private String buildUserPrompt(MaintenanceTask task, QueryRewriteResult rewrite) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 待诊断维护任务\n")
                .append("- 任务类型：").append(task.getTaskType()).append("\n")
                .append("- 标题：").append(task.getTitle()).append("\n")
                .append("- 详细描述：\n").append(task.getDescription()).append("\n\n");

        if (rewrite != null) {
            if (rewrite.matchedGlossaryHints() != null && !rewrite.matchedGlossaryHints().isEmpty()) {
                sb.append("## 本仓库已确认术语映射提示\n");
                for (String hint : rewrite.matchedGlossaryHints()) {
                    sb.append("- ").append(hint).append("\n");
                }
                sb.append("\n");
            }
            if (rewrite.defectHypotheses() != null && !rewrite.defectHypotheses().isEmpty()) {
                sb.append("## 候选代码级缺陷模式排查清单（仅供参考，必须读源码并以真实文件行号证据核实）\n");
                for (int i = 0; i < rewrite.defectHypotheses().size(); i++) {
                    sb.append(i + 1).append(". ").append(rewrite.defectHypotheses().get(i)).append("\n");
                }
                sb.append("\n");
            }
            if (rewrite.candidateIdentifiers() != null && !rewrite.candidateIdentifiers().isEmpty()) {
                sb.append("## 优先检索的候选代码标识符\n")
                        .append(String.join(", ", rewrite.candidateIdentifiers())).append("\n\n");
            }
        }
        sb.append("请先使用 `hybrid_search` / `find_symbol_and_calls` / `read_file` / `get_git_cochange` / `get_git_blame_context` 取证，确认根因后输出标准 JSON 代码块。");
        return sb.toString();
    }
}
