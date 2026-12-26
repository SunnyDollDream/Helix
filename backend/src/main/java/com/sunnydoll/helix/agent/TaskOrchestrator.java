package com.sunnydoll.helix.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.mapper.AgentExecutionTraceMapper;
import com.sunnydoll.helix.mapper.MaintenanceTaskMapper;
import com.sunnydoll.helix.mapper.TaskPatchSnapshotMapper;
import com.sunnydoll.helix.pojo.domain.contract.*;
import com.sunnydoll.helix.pojo.domain.po.AgentExecutionTrace;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.domain.po.TaskPatchSnapshot;
import com.sunnydoll.helix.pojo.model.result.index.HybridSearchHitResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ExperimentModeEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.sandbox.SandboxExecutor;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.service.impl.SettingsServiceImpl;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.tool.TaskToolFactory;
import com.sunnydoll.helix.util.JsonUtils;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 确定性维护任务状态机编排器（TaskOrchestrator）。
 * <p>集中管控 12 态确定性流转、取消标志与 Docker 容器回收、单任务最大 LLM 调用熔断、
 * 演进感知风险门禁审批挂起/恢复、测试失败限轮次自动修复闭环、终态 Token 结算与完工术语自学习钩子。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskOrchestrator {

    /** 后台任务异步执行池固定线程数（避免无界创建线程） */
    private static final int WORKER_THREADS = 4;

    private final MaintenanceTaskMapper taskMapper;
    private final AgentExecutionTraceMapper traceMapper;
    private final TaskPatchSnapshotMapper snapshotMapper;
    private final GitRepoStorage gitRepoStorage;
    private final SandboxExecutor sandboxExecutor;
    private final DiagnosisAgent diagnosisAgent;
    private final PlannerAgent plannerAgent;
    private final CoderRepairAgent coderRepairAgent;
    private final ReviewerAgent reviewerAgent;
    private final RiskGateEvaluator riskGateEvaluator;
    private final KeywordGlossaryService keywordGlossaryService;
    private final CodeRetrievalService codeRetrievalService;
    private final TaskToolFactory taskToolFactory;
    private final SettingsService settingsService;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 无人值守基准评测单用例同步执行结果汇总。
     *
     * @param fileHitTop5   真实缺陷文件是否命中 Top-5 候选文件
     * @param compilePassed 沙箱编译校验是否通过
     * @param testsPassed   沙箱单元测试是否全部通过
     * @param taskCompleted 任务是否最终达到 COMPLETED 完成态
     * @param repairRounds  测试失败触发的额外修复轮次（首轮通过为 0）
     * @param totalTokens   本用例累计总 Token 消耗
     * @param durationMs    本用例端到端耗时（毫秒）
     * @param top5Files     检索或诊断命中的 Top-5 文件路径列表
     * @param changedFiles  本用例实际修改的文件路径列表
     * @param errorMessage  异常或未通过原因说明（通过时为 null）
     */
    public record BenchmarkCaseExecutionResult(
            /** 真实缺陷文件是否命中 Top-5 候选文件 */
            boolean fileHitTop5,
            /** 沙箱编译校验是否通过 */
            boolean compilePassed,
            /** 沙箱单元测试是否全部通过 */
            boolean testsPassed,
            /** 任务是否最终达到 COMPLETED 完成态 */
            boolean taskCompleted,
            /** 测试失败触发的额外修复轮次 */
            int repairRounds,
            /** 本用例累计总 Token 消耗 */
            long totalTokens,
            /** 本用例端到端执行耗时（毫秒） */
            long durationMs,
            /** 检索或诊断命中的 Top-5 候选文件列表 */
            List<String> top5Files,
            /** 本用例实际修改的文件路径列表 */
            List<String> changedFiles,
            /** 异常或未通过原因说明 */
            String errorMessage
    ) {
    }

    /** 受控后台任务执行线程池 */
    private final ExecutorService executorService = Executors.newFixedThreadPool(WORKER_THREADS, r -> {
        Thread t = new Thread(r, "helix-task-worker");
        t.setDaemon(true);
        return t;
    });

    /** 任务 ID -> 取消标志位映射（用户取消时置 true 以中断模型循环与状态机推进） */
    private final ConcurrentHashMap<Long, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();

    /** 单元测试或仿真场景可注入的沙箱执行器替代实现（为 null 时使用默认 DockerSandboxService） */
    private volatile SandboxExecutor overrideSandboxExecutor;

    /**
     * 注入测试/仿真用自定义 {@link SandboxExecutor}（传 null 可恢复默认 Docker 沙箱实现）。
     *
     * @param customExecutor 自定义沙箱执行器
     */
    public void setOverrideSandboxExecutor(SandboxExecutor customExecutor) {
        this.overrideSandboxExecutor = customExecutor;
    }

    /**
     * 异步提交一个新建维护任务进入状态机流水线（从 {@code CREATED -> ANALYZING} 开始）。
     *
     * @param taskId 维护任务主键 ID
     * @return 异步执行 Future（便于测试等待或观测）
     */
    public Future<?> submitNewTask(Long taskId) {
        cancelFlags.put(taskId, new AtomicBoolean(false));
        return executorService.submit(() -> runFromDiagnosis(taskId));
    }

    /**
     * 高风险审批通过后，异步恢复挂起任务继续进入实施、沙箱验证与代码审查闭环。
     *
     * @param taskId 维护任务主键 ID
     * @return 异步执行 Future
     */
    public Future<?> resumeAfterApproval(Long taskId) {
        cancelFlags.putIfAbsent(taskId, new AtomicBoolean(false));
        return executorService.submit(() -> runImplementationAndReview(taskId));
    }

    /**
     * 高风险审批打回后，异步附带审批人意见重新执行方案规划与风险门禁评估。
     *
     * @param taskId           维护任务主键 ID
     * @param rejectionComment 审批人打回修改意见
     * @return 异步执行 Future
     */
    public Future<?> replanAfterRejection(Long taskId, String rejectionComment) {
        cancelFlags.putIfAbsent(taskId, new AtomicBoolean(false));
        return executorService.submit(() -> runPlanningPhase(taskId, rejectionComment));
    }

    /**
     * 触发运行中任务的即时取消：置位取消标志、强制回收活跃 Docker 沙箱容器，并在挂起态时直接落终态结算。
     *
     * @param taskId 维护任务主键 ID
     */
    public void requestCancel(Long taskId) {
        AtomicBoolean flag = cancelFlags.computeIfAbsent(taskId, k -> new AtomicBoolean(true));
        flag.set(true);
        effectiveSandbox().killActiveSandbox(taskId);

        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task != null && TaskStatusEnum.WAITING_CONFIRMATION.name().equals(task.getStatus())) {
            // 挂起等待人工审批阶段没有活跃工作线程，需立即落终态并结算已产生的诊断/规划 Token
            finalizeTask(task, TaskStatusEnum.CANCELLED, "任务在等待人工审批阶段被取消", null, null);
        }
    }

    /**
     * 容器销毁时关闭任务执行线程池。
     */
    @PreDestroy
    public void shutdown() {
        executorService.shutdownNow();
    }

    /**
     * 执行阶段一（诊断分析）并衔接规划阶段；若任务类型为 {@code DIAGNOSE_ONLY}，诊断完成后直接完结结算。
     *
     * @param taskId 维护任务 ID
     */
    private void runFromDiagnosis(Long taskId) {
        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        AgentExecutionContext ctx = createExecutionContext(task);
        try {
            if (task.getStartedAt() == null) {
                task.setStartedAt(LocalDateTime.now());
                taskMapper.updateById(task);
            }
            checkNotCancelled(ctx);

            // 状态流转：CREATED -> ANALYZING
            transitionState(task, TaskStatusEnum.ANALYZING, "开始诊断分析与四维混合代码检索");
            Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());

            DiagnosisReport diagnosis = diagnosisAgent.diagnose(task, workspaceDir, ctx, RetrievalChannels.allEnabled());
            task.setDiagnosisJson(JsonUtils.toJsonSafe(diagnosis));
            task.setUpdatedAt(LocalDateTime.now());
            taskMapper.updateById(task);
            checkNotCancelled(ctx);

            // DIAGNOSE_ONLY 任务仅定位根因，诊断完成即进入终态 COMPLETED（不触发代码修改与术语自动入库）
            if (TaskTypeEnum.DIAGNOSE_ONLY.name().equals(task.getTaskType())) {
                finalizeTask(task, TaskStatusEnum.COMPLETED, null, diagnosis, ctx);
                return;
            }

            // 继续执行方案规划与风险门禁阶段
            executePlanningAndGate(task, diagnosis, null, ctx);
        } catch (TraceCaptureAdvisor.TaskCancelledException ex) {
            finalizeTask(task, TaskStatusEnum.CANCELLED, ex.getMessage(), null, ctx);
        } catch (TraceCaptureAdvisor.LlmBudgetExceededException ex) {
            finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, ex.getMessage(), null, ctx);
        } catch (Exception ex) {
            log.error("任务 {} 诊断阶段异常终止: {}", taskId, ex.getMessage(), ex);
            finalizeTask(task, TaskStatusEnum.FAILED, "诊断或规划阶段异常: " + ex.getMessage(), null, ctx);
        }
    }

    /**
     * 审批打回后重跑方案规划与风险门禁评估。
     *
     * @param taskId           任务 ID
     * @param rejectionComment 审批人修改意见
     */
    private void runPlanningPhase(Long taskId, String rejectionComment) {
        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        AgentExecutionContext ctx = createExecutionContext(task);
        try {
            checkNotCancelled(ctx);
            DiagnosisReport diagnosis = JsonUtils.fromJson(task.getDiagnosisJson(), DiagnosisReport.class);
            executePlanningAndGate(task, diagnosis, rejectionComment, ctx);
        } catch (TraceCaptureAdvisor.TaskCancelledException ex) {
            finalizeTask(task, TaskStatusEnum.CANCELLED, ex.getMessage(), null, ctx);
        } catch (TraceCaptureAdvisor.LlmBudgetExceededException ex) {
            finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, ex.getMessage(), null, ctx);
        } catch (Exception ex) {
            log.error("任务 {} 重规划阶段异常: {}", taskId, ex.getMessage(), ex);
            finalizeTask(task, TaskStatusEnum.FAILED, "重新规划阶段异常: " + ex.getMessage(), null, ctx);
        }
    }

    /**
     * 执行 {@code PLANNING} 状态、演进感知风险门禁评估，并按结果挂起至 {@code WAITING_CONFIRMATION} 或直通实施闭环。
     *
     * @param task             维护任务实体
     * @param diagnosis        诊断分析报告
     * @param rejectionComment 可选审批打回意见
     * @param ctx              当前执行上下文
     */
    private void executePlanningAndGate(MaintenanceTask task,
                                        DiagnosisReport diagnosis,
                                        String rejectionComment,
                                        AgentExecutionContext ctx) {
        transitionState(task, TaskStatusEnum.PLANNING,
                rejectionComment != null ? "根据审批打回意见重新制定修复方案" : "开始制定修复与测试方案");
        FixPlan fixPlan = plannerAgent.plan(task, diagnosis, rejectionComment, ctx);
        checkNotCancelled(ctx);

        // 演进感知风险门禁综合评定静态规则 + 历史缺陷热点 + 共变遗漏
        RiskEvaluationResult risk = riskGateEvaluator.evaluate(task, fixPlan);
        task.setFixPlanJson(JsonUtils.toJsonSafe(fixPlan));
        task.setRiskLevel(risk.riskLevel().name());
        task.setRiskWarningsJson(JsonUtils.toJsonSafe(risk.warnings()));
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        if (risk.requireApproval()) {
            transitionState(task, TaskStatusEnum.WAITING_CONFIRMATION, "命中风险门禁或前置确认，等待人工审批");
            eventBroadcaster.publish(task.getId(), "HUMAN_CONFIRM_REQUIRED", Map.of(
                    "taskId", task.getId(),
                    "riskLevel", risk.riskLevel().name(),
                    "riskWarnings", risk.warnings(),
                    "targetFiles", fixPlan.targetFiles() != null ? fixPlan.targetFiles() : List.of(),
                    "summary", fixPlan.summary() != null ? fixPlan.summary() : ""
            ));
            // 挂起状态不进入终态、不关闭 SSE 流，等待人工调用 /confirm 恢复
            return;
        }

        // 中/低风险且未勾选强制审批时，自动直通实施、沙箱测试与审查闭环
        executeImplementationAndReviewLoop(task, diagnosis, fixPlan, ctx, RetrievalChannels.allEnabled(), true);
    }

    /**
     * 人工审批通过后从数据库恢复上下文并执行实施、沙箱测试与独立代码审查闭环。
     *
     * @param taskId 维护任务 ID
     */
    private void runImplementationAndReview(Long taskId) {
        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        AgentExecutionContext ctx = createExecutionContext(task);
        try {
            checkNotCancelled(ctx);
            DiagnosisReport diagnosis = JsonUtils.fromJson(task.getDiagnosisJson(), DiagnosisReport.class);
            FixPlan fixPlan = JsonUtils.fromJson(task.getFixPlanJson(), FixPlan.class);
            executeImplementationAndReviewLoop(task, diagnosis, fixPlan, ctx, RetrievalChannels.allEnabled(), true);
        } catch (TraceCaptureAdvisor.TaskCancelledException ex) {
            finalizeTask(task, TaskStatusEnum.CANCELLED, ex.getMessage(), null, ctx);
        } catch (TraceCaptureAdvisor.LlmBudgetExceededException ex) {
            finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, ex.getMessage(), null, ctx);
        } catch (Exception ex) {
            log.error("任务 {} 实施验证闭环异常: {}", taskId, ex.getMessage(), ex);
            finalizeTask(task, TaskStatusEnum.FAILED, "实施或验证阶段异常: " + ex.getMessage(), null, ctx);
        }
    }

    /**
     * 无人值守基准评测单用例同步执行器（支持 {@code BASELINE_LLM} / {@code BASELINE_SINGLE_AGENT} / {@code ABLATION_*} / {@code OURS}），
     * 自动跳过人工确认挂起并禁用词表自学习写回，确保不同消融组在同一受控条件下可复现对比。
     *
     * @param taskId           已建好隔离工作区的评测任务 ID
     * @param mode             实验模式枚举
     * @param groundTruthFiles 基准数据集标准答案文件路径列表（用于计算 Top-5 命中率）
     * @return 单用例定量评测指标汇总结果
     */
    public BenchmarkCaseExecutionResult runUnattendedBenchmarkCase(Long taskId,
                                                                   ExperimentModeEnum mode,
                                                                   List<String> groundTruthFiles) {
        long wallStart = System.currentTimeMillis();
        cancelFlags.put(taskId, new AtomicBoolean(false));
        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return new BenchmarkCaseExecutionResult(
                    false, false, false, false, 0, 0L, 0L, List.of(), List.of(), "任务记录不存在");
        }
        AgentExecutionContext ctx = createExecutionContext(task);
        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        RetrievalChannels channels = mode.getRetrievalChannels();

        // 收集检索/诊断命中的去重有序 Top-5 候选文件路径
        LinkedHashSet<String> top5CandidateFiles = new LinkedHashSet<>();
        boolean compilePassed = false;
        boolean testsPassed = false;
        int repairRounds = 0;
        List<String> changedFiles = List.of();
        String failureNote = null;

        try {
            task.setStartedAt(LocalDateTime.now());
            taskMapper.updateById(task);

            // 1. 凡启用检索通道的实验模式（含 Baseline-2、所有消融组与 Ours），统一记录 Top-5 检索命中文件
            if (mode.isRetrievalEnabled()) {
                String query = task.getTitle() + "\n" + task.getDescription();
                List<HybridSearchHitResult> hits = codeRetrievalService.hybridSearch(
                        task.getRepoId(), query, 5, channels, ctx);
                for (HybridSearchHitResult hit : hits) {
                    if (hit != null && hit.filePath() != null && !hit.filePath().isBlank()) {
                        top5CandidateFiles.add(normalizeEvalPath(hit.filePath()));
                    }
                    if (top5CandidateFiles.size() >= 5) {
                        break;
                    }
                }
            }

            if (!mode.isMultiAgentPipeline()) {
                // Baseline-1（单 LLM 无检索）与 Baseline-2（单 Agent + 基础检索）：单轮直接修改 + 一次沙箱验证，无多轮修复闭环
                ctx.setCurrentRound(1);
                task.setCurrentRound(1);
                transitionState(task, TaskStatusEnum.IMPLEMENTING, mode.getLabel() + "：执行单轮直接代码修改");

                ToolCallback[] tools = (mode == ExperimentModeEnum.BASELINE_LLM)
                        ? taskToolFactory.buildMinimalFileOnlyTools(ctx, workspaceDir)
                        : taskToolFactory.buildCoderRepairTools(ctx, workspaceDir, channels);
                ImplementationSummary impl = coderRepairAgent.implementDirectBaseline(
                        task, tools, mode.getLabel(), ctx);

                String diff = gitRepoStorage.computeWorkingDiff(workspaceDir);
                changedFiles = gitRepoStorage.listChangedFiles(workspaceDir);
                // BASELINE_LLM 无检索工具，以其单轮修改文件（或声明变更文件）作为 Top-5 定位候选
                if (!mode.isRetrievalEnabled()) {
                    for (String f : changedFiles) {
                        if (top5CandidateFiles.size() < 5) {
                            top5CandidateFiles.add(normalizeEvalPath(f));
                        }
                    }
                    if (impl != null && impl.changedFiles() != null) {
                        for (String f : impl.changedFiles()) {
                            if (top5CandidateFiles.size() < 5) {
                                top5CandidateFiles.add(normalizeEvalPath(f));
                            }
                        }
                    }
                }

                transitionState(task, TaskStatusEnum.TESTING, mode.getLabel() + "：执行单次无网沙箱编译与测试验证");
                VerificationReport report = effectiveSandbox().runVerification(
                        task.getId(), task.getWorkspaceRelPath(), workspaceDir,
                        impl != null ? impl.targetTestPattern() : null);
                persistPatchSnapshot(task.getId(), 1, diff, changedFiles, report);
                task.setFinalDiff(diff);

                compilePassed = report.compilePassed();
                testsPassed = report.allPassed();
                if (testsPassed) {
                    finalizeTask(task, TaskStatusEnum.COMPLETED, null, null, ctx, false);
                } else {
                    failureNote = report.sandboxError() != null ? report.sandboxError() : "单轮验证测试未通过";
                    finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, failureNote, null, ctx, false);
                }
            } else {
                // Ours 与各检索/演进消融组：完整 4-Agent 协作与多轮沙箱自修复闭环（无人值守自动跳过 HITL 挂起）
                transitionState(task, TaskStatusEnum.ANALYZING, mode.getLabel() + "：诊断分析与混合代码检索");
                DiagnosisReport diagnosis = diagnosisAgent.diagnose(task, workspaceDir, ctx, channels);
                task.setDiagnosisJson(JsonUtils.toJsonSafe(diagnosis));
                taskMapper.updateById(task);

                // 若检索返回不足 5 个文件，补充诊断报告中证据/影响文件至 Top-5 候选集合
                if (diagnosis != null && top5CandidateFiles.size() < 5) {
                    if (diagnosis.evidences() != null) {
                        for (DiagnosisReport.CodeEvidence ev : diagnosis.evidences()) {
                            if (ev != null && ev.filePath() != null && top5CandidateFiles.size() < 5) {
                                top5CandidateFiles.add(normalizeEvalPath(ev.filePath()));
                            }
                        }
                    }
                    if (diagnosis.impactedFiles() != null) {
                        for (String f : diagnosis.impactedFiles()) {
                            if (f != null && top5CandidateFiles.size() < 5) {
                                top5CandidateFiles.add(normalizeEvalPath(f));
                            }
                        }
                    }
                }

                transitionState(task, TaskStatusEnum.PLANNING, mode.getLabel() + "：制定修复与测试方案");
                FixPlan fixPlan = plannerAgent.plan(task, diagnosis, null, ctx, channels.enableGitEvolution());
                RiskEvaluationResult risk = riskGateEvaluator.evaluate(task, fixPlan);
                task.setFixPlanJson(JsonUtils.toJsonSafe(fixPlan));
                task.setRiskLevel(risk.riskLevel().name());
                task.setRiskWarningsJson(JsonUtils.toJsonSafe(risk.warnings()));
                taskMapper.updateById(task);

                // 无人值守基准评测：跳过人工审批挂起，直接运行实施 -> 多轮沙箱验证 -> 独立审查（禁用词表自动写回）
                executeImplementationAndReviewLoop(task, diagnosis, fixPlan, ctx, channels, false);

                MaintenanceTask latestTask = taskMapper.selectById(taskId);
                int executedRounds = (latestTask != null && latestTask.getCurrentRound() != null)
                        ? latestTask.getCurrentRound() : 0;
                repairRounds = Math.max(0, executedRounds - 1);
                changedFiles = gitRepoStorage.listChangedFiles(workspaceDir);

                TaskPatchSnapshot latestSnap = snapshotMapper.selectOne(new LambdaQueryWrapper<TaskPatchSnapshot>()
                        .eq(TaskPatchSnapshot::getTaskId, taskId)
                        .orderByDesc(TaskPatchSnapshot::getRoundNo)
                        .orderByDesc(TaskPatchSnapshot::getId)
                        .last("LIMIT 1"));
                if (latestSnap != null) {
                    compilePassed = Boolean.TRUE.equals(latestSnap.getCompilePassed());
                    testsPassed = compilePassed && (latestSnap.getTestsFailed() == null || latestSnap.getTestsFailed() == 0);
                }
                if (latestTask != null) {
                    failureNote = latestTask.getErrorMessage();
                }
            }
        } catch (Exception ex) {
            failureNote = ex.getMessage();
            log.warn("基准评测用例任务 {} 执行异常: {}", taskId, ex.getMessage());
            finalizeTask(task, TaskStatusEnum.FAILED, "评测执行异常: " + ex.getMessage(), null, ctx, false);
        }

        MaintenanceTask settled = taskMapper.selectById(taskId);
        boolean taskCompleted = settled != null && TaskStatusEnum.COMPLETED.name().equals(settled.getStatus());
        long totalTokens = (settled != null && settled.getTotalTokens() != null) ? settled.getTotalTokens() : 0L;
        long elapsedMs = Math.max(1L, System.currentTimeMillis() - wallStart);
        List<String> top5List = new ArrayList<>(top5CandidateFiles);
        boolean fileHitTop5 = isGroundTruthHit(top5List, groundTruthFiles);

        return new BenchmarkCaseExecutionResult(
                fileHitTop5,
                compilePassed,
                testsPassed,
                taskCompleted,
                repairRounds,
                totalTokens,
                elapsedMs,
                top5List,
                changedFiles,
                failureNote);
    }

    /**
     * 核心闭环：{@code IMPLEMENTING -> TESTING -> (失败则 REPAIRING 最多 maxRepairRounds 轮) -> REVIEWING -> COMPLETED / NEED_HUMAN_REVIEW}。
     *
     * @param task                    维护任务实体
     * @param diagnosis               诊断报告
     * @param fixPlan                 已确认的修复方案
     * @param ctx                     任务执行上下文
     * @param retrievalChannels       四维检索与改写消融开关
     * @param triggerGlossaryLearning 任务完成时是否触发仓库术语自学习（基准评测时为 false）
     */
    private void executeImplementationAndReviewLoop(MaintenanceTask task,
                                                    DiagnosisReport diagnosis,
                                                    FixPlan fixPlan,
                                                    AgentExecutionContext ctx,
                                                    RetrievalChannels retrievalChannels,
                                                    boolean triggerGlossaryLearning) {
        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        int maxRepairRounds = task.getMaxRepairRounds() != null ? Math.max(0, task.getMaxRepairRounds()) : 3;
        // 总轮次 = 首次实施（第 1 轮） + 最多 maxRepairRounds 次失败修复
        int maxTotalRounds = 1 + maxRepairRounds;

        VerificationReport lastVerification = null;
        String latestDiff = "";
        List<String> latestChangedFiles = List.of();
        boolean verifiedPassed = false;

        for (int round = 1; round <= maxTotalRounds; round++) {
            checkNotCancelled(ctx);
            ctx.setCurrentRound(round);
            task.setCurrentRound(round);
            taskMapper.updateById(task);

            if (round == 1) {
                transitionState(task, TaskStatusEnum.IMPLEMENTING, "第 1 轮：按方案修改源码并编写单元测试");
            } else {
                transitionState(task, TaskStatusEnum.REPAIRING,
                        "第 " + round + " 轮（修复迭代 " + (round - 1) + "/" + maxRepairRounds + "）：结合失败堆栈自动修复");
            }

            ImplementationSummary impl = coderRepairAgent.implementOrRepair(
                    task, workspaceDir, diagnosis, fixPlan, lastVerification, latestDiff, ctx, retrievalChannels);
            checkNotCancelled(ctx);

            latestDiff = gitRepoStorage.computeWorkingDiff(workspaceDir);
            latestChangedFiles = gitRepoStorage.listChangedFiles(workspaceDir);

            // Agent 主动判断存在不可自动解决的环境或需求障碍，直接转人工
            if (impl.isNeedHumanReview()) {
                task.setFinalDiff(latestDiff);
                String reason = (impl.humanReviewReason() != null && !impl.humanReviewReason().isBlank())
                        ? impl.humanReviewReason()
                        : "实现与修复 Agent 请求人工介入";
                finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, reason, diagnosis, ctx, triggerGlossaryLearning);
                return;
            }

            // 进入无网 Docker 沙箱执行分级验证（编译 -> 定向单测 -> 全量回归）
            transitionState(task, TaskStatusEnum.TESTING, "第 " + round + " 轮：启动无网 Docker 沙箱执行编译与单测回归");
            lastVerification = effectiveSandbox().runVerification(
                    task.getId(), task.getWorkspaceRelPath(), workspaceDir, impl.targetTestPattern());
            checkNotCancelled(ctx);

            // 每轮持久化补丁与沙箱验证快照至 task_patch_snapshot
            persistPatchSnapshot(task.getId(), round, latestDiff, latestChangedFiles, lastVerification);

            // 沙箱基础设施级故障（如 Docker 不可用、超时）不可靠反复修改代码恢复，直接转人工
            if (lastVerification.sandboxError() != null && !lastVerification.sandboxError().isBlank()) {
                task.setFinalDiff(latestDiff);
                finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW,
                        "沙箱环境异常：" + lastVerification.sandboxError(), diagnosis, ctx, triggerGlossaryLearning);
                return;
            }

            if (lastVerification.allPassed()) {
                verifiedPassed = true;
                break;
            }

            if (round >= maxTotalRounds) {
                task.setFinalDiff(latestDiff);
                finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW,
                        String.format("自动修复已达上限轮次（%d 轮），仍有 %d 个测试失败或编译未通过，转交人工接管",
                                maxRepairRounds, lastVerification.testsFailed()),
                        diagnosis, ctx, triggerGlossaryLearning);
                return;
            }
        }

        if (!verifiedPassed) {
            finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW, "沙箱验证未通过，转交人工接管", diagnosis, ctx, triggerGlossaryLearning);
            return;
        }

        // 测试全部通过：进入独立代码审查 Agent（REVIEWING）
        checkNotCancelled(ctx);
        transitionState(task, TaskStatusEnum.REVIEWING, "沙箱测试全部通过，启动独立代码审查 Agent");
        CodeReviewReport review = reviewerAgent.review(
                task, latestDiff, latestChangedFiles, lastVerification, ctx, retrievalChannels.enableGitEvolution());
        task.setFinalDiff(latestDiff);
        task.setReviewJson(JsonUtils.toJsonSafe(review));
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        if (review != null && "REQUEST_CHANGES".equalsIgnoreCase(review.overallRating())) {
            finalizeTask(task, TaskStatusEnum.NEED_HUMAN_REVIEW,
                    "独立代码审查评级为 REQUEST_CHANGES，请人工复核审查意见：" + review.summary(), diagnosis, ctx, triggerGlossaryLearning);
            return;
        }

        finalizeTask(task, TaskStatusEnum.COMPLETED, null, diagnosis, ctx, triggerGlossaryLearning);
    }

    /**
     * 终态统一收敛（默认在常规修改类任务通过验证后启用术语自学习）。
     *
     * @param task         维护任务实体
     * @param finalStatus  目标终态枚举
     * @param errorMessage 异常或转人工原因说明（成功时为 null）
     * @param diagnosis    诊断报告（供术语自学习参考，可为 null）
     * @param ctx          任务执行上下文（可为 null）
     */
    private void finalizeTask(MaintenanceTask task,
                              TaskStatusEnum finalStatus,
                              String errorMessage,
                              DiagnosisReport diagnosis,
                              AgentExecutionContext ctx) {
        finalizeTask(task, finalStatus, errorMessage, diagnosis, ctx, true);
    }

    /**
     * 终态统一收敛：
     * 1) 若为通过验证的修改类 {@code COMPLETED} 任务且开启学习开关，先触发仓库自学习关键词映射表提炼（异常隔离）；
     * 2) 汇总 {@code agent_execution_trace} 完成 Token 与耗时终态结算；
     * 3) 推送最终 {@code STATE_CHANGED} 并优雅关闭 SSE 订阅流。
     *
     * @param task                    维护任务实体
     * @param finalStatus             目标终态枚举
     * @param errorMessage            异常或转人工原因说明（成功时为 null）
     * @param diagnosis               诊断报告（供术语自学习参考，可为 null）
     * @param ctx                     任务执行上下文（可为 null）
     * @param triggerGlossaryLearning 是否触发仓库自学习关键词映射提炼
     */
    private void finalizeTask(MaintenanceTask task,
                              TaskStatusEnum finalStatus,
                              String errorMessage,
                              DiagnosisReport diagnosis,
                              AgentExecutionContext ctx,
                              boolean triggerGlossaryLearning) {
        try {
            task.setStatus(finalStatus.name());
            if (errorMessage != null && !errorMessage.isBlank()) {
                task.setErrorMessage(errorMessage);
            }

            // 验证通过的修改类任务在终态 Token 结算前执行术语自学习，使提炼消耗的少量快模型 Token 也准确纳入记账
            if (triggerGlossaryLearning
                    && finalStatus == TaskStatusEnum.COMPLETED
                    && !TaskTypeEnum.DIAGNOSE_ONLY.name().equals(task.getTaskType())) {
                keywordGlossaryService.learnFromCompletedTask(task, diagnosis, ctx);
            }

            // 汇总本任务全部 Agent 执行轨迹的 Token 用量与调用次数（包括查询改写与术语提炼）
            List<AgentExecutionTrace> traces = traceMapper.selectList(
                    new LambdaQueryWrapper<AgentExecutionTrace>().eq(AgentExecutionTrace::getTaskId, task.getId()));
            long sumPrompt = 0L;
            long sumCompletion = 0L;
            long sumTotal = 0L;
            for (AgentExecutionTrace t : traces) {
                sumPrompt += t.getPromptTokens() != null ? t.getPromptTokens() : 0;
                sumCompletion += t.getCompletionTokens() != null ? t.getCompletionTokens() : 0;
                sumTotal += t.getTotalTokens() != null ? t.getTotalTokens() : 0;
            }

            LocalDateTime finishedAt = LocalDateTime.now();
            LocalDateTime startBasis = task.getStartedAt() != null ? task.getStartedAt() : task.getCreatedAt();
            long durationMs = startBasis != null ? Math.max(0L, Duration.between(startBasis, finishedAt).toMillis()) : 0L;

            task.setTotalPromptTokens(sumPrompt);
            task.setTotalCompletionTokens(sumCompletion);
            task.setTotalTokens(sumTotal);
            task.setLlmCallCount(traces.size());
            task.setDurationMs(durationMs);
            task.setFinishedAt(finishedAt);
            task.setUpdatedAt(finishedAt);
            taskMapper.updateById(task);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("taskId", task.getId());
            payload.put("status", finalStatus.name());
            payload.put("message", errorMessage != null ? errorMessage : "任务进入终态：" + finalStatus.name());
            payload.put("totalTokens", sumTotal);
            payload.put("durationMs", durationMs);
            eventBroadcaster.publish(task.getId(), "STATE_CHANGED", payload);
        } finally {
            eventBroadcaster.completeTaskStream(task.getId());
            cancelFlags.remove(task.getId());
        }
    }

    /**
     * 持久化单轮修改/修复补丁与沙箱验证快照至 {@code task_patch_snapshot}。
     *
     * @param taskId       任务 ID
     * @param roundNo      当前轮次号
     * @param diff         Unified Diff
     * @param changedFiles 变更文件列表
     * @param report       沙箱验证报告
     */
    private void persistPatchSnapshot(Long taskId,
                                      int roundNo,
                                      String diff,
                                      List<String> changedFiles,
                                      VerificationReport report) {
        TaskPatchSnapshot snapshot = new TaskPatchSnapshot();
        snapshot.setTaskId(taskId);
        snapshot.setRoundNo(roundNo);
        snapshot.setDiffContent(diff);
        snapshot.setChangedFilesJson(JsonUtils.toJsonSafe(changedFiles));
        snapshot.setCompilePassed(report.compilePassed());
        snapshot.setTestsRun(report.testsRun());
        snapshot.setTestsPassed(report.testsPassed());
        snapshot.setTestsFailed(report.testsFailed());
        snapshot.setTestReportJson(JsonUtils.toJsonSafe(report));
        snapshot.setSandboxLogTail(report.logTail());
        snapshot.setCreatedAt(LocalDateTime.now());
        snapshotMapper.insert(snapshot);
    }

    /**
     * 执行确定性状态切换、更新主表状态并推送 {@code STATE_CHANGED} SSE 事件。
     *
     * @param task      维护任务实体
     * @param newStatus 目标状态枚举
     * @param message   状态流转可读说明
     */
    private void transitionState(MaintenanceTask task, TaskStatusEnum newStatus, String message) {
        String previous = task.getStatus();
        task.setStatus(newStatus.name());
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        eventBroadcaster.publish(task.getId(), "STATE_CHANGED", Map.of(
                "taskId", task.getId(),
                "fromStatus", previous != null ? previous : "",
                "status", newStatus.name(),
                "currentRound", task.getCurrentRound() != null ? task.getCurrentRound() : 0,
                "message", message
        ));
    }

    /**
     * 依据任务主表与已有历史轨迹数构造运行时 {@link AgentExecutionContext}（审批恢复时续接步号与调用计数）。
     *
     * @param task 维护任务实体
     * @return 运行时上下文对象
     */
    private AgentExecutionContext createExecutionContext(MaintenanceTask task) {
        int maxLlmCalls = settingsService.getIntValue(SettingsServiceImpl.KEY_MAX_LLM_CALLS_PER_TASK, 25);
        AtomicBoolean flag = cancelFlags.computeIfAbsent(task.getId(), k -> new AtomicBoolean(false));
        AgentExecutionContext ctx = new AgentExecutionContext(
                task.getId(),
                task.getRepoId(),
                task.getCreatedBy(),
                task.getModelPreset(),
                maxLlmCalls,
                flag);

        // 审批恢复或重规划时续接已有轨迹条数，保证 step_order 单调递增且 llmCallCount 跨恢复连续计数
        long existingCount = traceMapper.selectCount(
                new LambdaQueryWrapper<AgentExecutionTrace>().eq(AgentExecutionTrace::getTaskId, task.getId()));
        ctx.getStepCounter().set((int) existingCount);
        ctx.getLlmCallCounter().set((int) existingCount);
        ctx.setCurrentRound(task.getCurrentRound() != null ? task.getCurrentRound() : 0);
        return ctx;
    }

    /**
     * 检查当前上下文取消标志位，若已取消立即抛出受控取消异常。
     *
     * @param ctx 任务执行上下文
     */
    private void checkNotCancelled(AgentExecutionContext ctx) {
        if (ctx.isCancelled()) {
            throw new TraceCaptureAdvisor.TaskCancelledException("用户已取消任务");
        }
    }

    /**
     * 获取当前生效的沙箱执行器（对外开放以便合并预检重验与基准评测共享测试覆盖桩）。
     *
     * @return 生效的 {@link SandboxExecutor}
     */
    public SandboxExecutor getEffectiveSandboxExecutor() {
        return effectiveSandbox();
    }

    /**
     * 获取当前生效的沙箱执行器（测试覆盖优先）。
     *
     * @return 生效的 {@link SandboxExecutor}
     */
    private SandboxExecutor effectiveSandbox() {
        return overrideSandboxExecutor != null ? overrideSandboxExecutor : sandboxExecutor;
    }

    /**
     * 判定候选 Top-5 文件列表是否命中基准标准答案文件集合中的任意文件（大小写与斜杠规范化匹配）。
     *
     * @param top5Files        候选 Top-5 文件路径列表
     * @param groundTruthFiles 标准答案文件路径列表
     * @return 若命中任意标准答案文件返回 true
     */
    private boolean isGroundTruthHit(List<String> top5Files, List<String> groundTruthFiles) {
        if (top5Files == null || top5Files.isEmpty() || groundTruthFiles == null || groundTruthFiles.isEmpty()) {
            return false;
        }
        // 规范化后的标准答案文件路径集合（小写正斜杠）
        Set<String> truthSet = new LinkedHashSet<>();
        for (String gt : groundTruthFiles) {
            if (gt != null && !gt.isBlank()) {
                truthSet.add(normalizeEvalPath(gt).toLowerCase(Locale.ROOT));
            }
        }
        for (String candidate : top5Files) {
            String norm = normalizeEvalPath(candidate).toLowerCase(Locale.ROOT);
            if (truthSet.contains(norm)) {
                return true;
            }
            // 容错后缀路径匹配（例如带模块前缀路径匹配标准相对路径）
            for (String truth : truthSet) {
                if (norm.endsWith(truth) || truth.endsWith(norm)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 规范化评测对比用的源码文件路径（统一正斜杠并去除首部斜杠）。
     *
     * @param raw 原始文件路径
     * @return 规范化后的相对路径
     */
    private String normalizeEvalPath(String raw) {
        if (raw == null) {
            return "";
        }
        String norm = raw.replace('\\', '/').trim();
        while (norm.startsWith("/")) {
            norm = norm.substring(1);
        }
        return norm;
    }
}
