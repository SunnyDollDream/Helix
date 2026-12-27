package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.CodeRepositoryMapper;
import com.sunnydoll.helix.mapper.EvalCaseResultMapper;
import com.sunnydoll.helix.mapper.EvalRunMapper;
import com.sunnydoll.helix.mapper.MaintenanceTaskMapper;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.contract.BenchmarkCase;
import com.sunnydoll.helix.pojo.domain.contract.EvalSummaryMetrics;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.EvalCaseResult;
import com.sunnydoll.helix.pojo.domain.po.EvalRun;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.request.eval.CreateEvalRunRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalCaseItemResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalDatasetInfoResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunDetailResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ExperimentModeEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.EvalService;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.WorkspacePathUtils;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 开源基准评测调度与定量分析服务实现类。
 * <p>支持 {@code BASELINE_LLM}、{@code BASELINE_SINGLE_AGENT}、6 组检索/演进消融实验与 {@code OURS} 完整方案的
 * 无人值守批量执行、实时进度落库、多维度指标聚合及 CSV / Markdown 论文表格导出。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalServiceImpl implements EvalService {

    /** 默认基准评测数据集文件名 */
    private static final String DEFAULT_DATASET_FILE = "java-maintenance-bench.json";
    /** 自动生成评测批次名称使用的时间戳格式 */
    private static final DateTimeFormatter RUN_NAME_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final EvalRunMapper evalRunMapper;
    private final EvalCaseResultMapper evalCaseResultMapper;
    private final CodeRepositoryMapper repoMapper;
    private final MaintenanceTaskMapper taskMapper;
    private final SysUserMapper userMapper;
    private final GitRepoStorage gitRepoStorage;
    private final TaskOrchestrator taskOrchestrator;
    private final SettingsService settingsService;
    private final ActivityService activityService;
    private final HelixProperties properties;

    /** 单线程串行评测执行器，避免批量评测并发打满 Docker 沙箱与模型速率限制 */
    private final ExecutorService evalExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "helix-eval-runner");
        t.setDaemon(true);
        return t;
    });

    /**
     * 容器销毁时关闭后台基准评测线程池。
     */
    @PreDestroy
    public void shutdown() {
        evalExecutor.shutdownNow();
    }

    /**
     * 扫描基准评测集目录并返回所有 {@code .json} 数据集的用例总数、类别分布与样例 ID。
     *
     * @return 数据集元信息列表响应
     */
    @Override
    public CommonResult<List<EvalDatasetInfoResult>> listDatasets() {
        Path benchmarksRoot = resolveBenchmarksRoot();
        if (!Files.isDirectory(benchmarksRoot)) {
            return CommonResult.success(List.of());
        }
        // 扫描到的合法基准评测数据集元信息列表
        List<EvalDatasetInfoResult> datasets = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(benchmarksRoot, 2)) {
            List<Path> jsonFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
                    .sorted()
                    .toList();
            for (Path file : jsonFiles) {
                String rel = benchmarksRoot.relativize(file).toString().replace('\\', '/');
                try {
                    List<BenchmarkCase> cases = parseDatasetFile(file);
                    // 按用例类别统计分布（类别名 -> 数量）
                    Map<String, Integer> categoryCounts = new LinkedHashMap<>();
                    for (BenchmarkCase c : cases) {
                        String cat = (c.category() != null && !c.category().isBlank()) ? c.category() : "GENERAL";
                        categoryCounts.merge(cat, 1, Integer::sum);
                    }
                    List<String> samples = cases.stream()
                            .limit(5)
                            .map(BenchmarkCase::caseId)
                            .toList();
                    datasets.add(new EvalDatasetInfoResult(rel, cases.size(), categoryCounts, samples));
                } catch (Exception ex) {
                    log.warn("跳过无法解析的基准评测集文件 {}: {}", rel, ex.getMessage());
                }
            }
        } catch (IOException ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "扫描 benchmarks 目录失败: " + ex.getMessage());
        }
        return CommonResult.success(datasets);
    }

    /**
     * 校验实验模式与数据集，落库 {@code eval_run} 批次记录并提交后台无人值守批量执行。
     *
     * @param adminUserId 触发评测的管理员用户 ID
     * @param request     评测批次配置请求体
     * @return 新建评测批次摘要响应
     */
    @Override
    public CommonResult<EvalRunResult> startEvalRun(Long adminUserId, CreateEvalRunRequest request) {
        ExperimentModeEnum mode = resolveExperimentMode(request.experimentMode());
        String datasetRel = (request.datasetPath() != null && !request.datasetPath().isBlank())
                ? request.datasetPath().trim().replace('\\', '/')
                : DEFAULT_DATASET_FILE;
        List<BenchmarkCase> allCases = loadDatasetCases(datasetRel);
        List<BenchmarkCase> selectedCases = filterCases(allCases, request.caseIds(), request.maxCases());
        if (selectedCases.isEmpty()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "筛选后的基准评测用例列表为空，请检查 datasetPath 或 caseIds");
        }

        CodeRepository targetRepo = resolveTargetRepository(request.repoId());
        String preset = resolveModelPreset(request.modelPreset());
        String runName = (request.name() != null && !request.name().isBlank())
                ? request.name().trim()
                : String.format("%s-%s", mode.name(), LocalDateTime.now().format(RUN_NAME_TIME_FMT));
        if (runName.length() > 128) {
            runName = runName.substring(0, 128);
        }

        EvalSummaryMetrics emptyMetrics = buildSummaryMetrics(selectedCases.size(), List.of());
        EvalRun run = new EvalRun();
        run.setName(runName);
        run.setDatasetPath(datasetRel);
        run.setExperimentMode(mode.name());
        run.setModelPreset(preset);
        run.setStatus("RUNNING");
        run.setTotalCases(selectedCases.size());
        run.setCompletedCases(0);
        run.setSummaryJson(JsonUtils.toJsonSafe(emptyMetrics));
        run.setTriggeredBy(adminUserId);
        run.setStartedAt(LocalDateTime.now());
        evalRunMapper.insert(run);

        activityService.record(adminUserId, "START_EVAL_RUN", targetRepo.getId(), null, null,
                "发起基准评测批次 #" + run.getId() + "（" + mode.getLabel() + "，共 " + selectedCases.size() + " 条用例）",
                Map.of("evalRunId", run.getId(), "experimentMode", mode.name(), "totalCases", selectedCases.size()));

        final Long runId = run.getId();
        evalExecutor.submit(() -> executeEvalBatch(runId, adminUserId, targetRepo, mode, preset, selectedCases));

        SysUser admin = userMapper.selectById(adminUserId);
        return CommonResult.success(toRunResult(run, admin));
    }

    /**
     * 按 ID 倒序查询全部基准评测批次摘要列表（支持按实验模式筛选）。
     *
     * @param experimentMode 可选实验模式枚举名
     * @return 评测批次摘要列表响应
     */
    @Override
    public CommonResult<List<EvalRunResult>> listEvalRuns(String experimentMode) {
        LambdaQueryWrapper<EvalRun> wrapper = new LambdaQueryWrapper<EvalRun>()
                .eq(experimentMode != null && !experimentMode.isBlank(),
                        EvalRun::getExperimentMode,
                        experimentMode != null ? experimentMode.trim().toUpperCase(Locale.ROOT) : null)
                .orderByDesc(EvalRun::getId);
        List<EvalRun> runs = evalRunMapper.selectList(wrapper);
        if (runs.isEmpty()) {
            return CommonResult.success(List.of());
        }
        // 批量聚合触发人用户信息（用户 ID -> 用户实体）避免 N+1 查询
        Set<Long> userIds = runs.stream().map(EvalRun::getTriggeredBy).collect(Collectors.toSet());
        Map<Long, SysUser> userMap = userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        List<EvalRunResult> results = runs.stream()
                .map(r -> toRunResult(r, userMap.get(r.getTriggeredBy())))
                .toList();
        return CommonResult.success(results);
    }

    /**
     * 查询指定评测批次的聚合指标与全部单用例明细记录。
     *
     * @param runId 评测批次主键 ID
     * @return 评测批次完整详情响应
     */
    @Override
    public CommonResult<EvalRunDetailResult> getEvalRunSummary(Long runId) {
        EvalRun run = requireEvalRun(runId);
        SysUser creator = userMapper.selectById(run.getTriggeredBy());
        List<EvalCaseResult> rows = evalCaseResultMapper.selectList(
                new LambdaQueryWrapper<EvalCaseResult>()
                        .eq(EvalCaseResult::getEvalRunId, runId)
                        .orderByAsc(EvalCaseResult::getId));
        List<EvalCaseItemResult> caseItems = rows.stream().map(this::toCaseItemResult).toList();
        return CommonResult.success(new EvalRunDetailResult(toRunResult(run, creator), caseItems));
    }

    /**
     * 导出评测批次统计汇总及逐用例明细为 CSV 或 Markdown 论文表格（支持多批次横向对比）。
     *
     * @param runId         主评测批次 ID
     * @param format        导出格式（{@code csv} / {@code markdown} / {@code md}）
     * @param compareRunIds 可选附带横向对比的其他批次 ID 列表
     * @return UTF-8 文件下载响应实体
     */
    @Override
    public ResponseEntity<byte[]> exportEvalRun(Long runId, String format, List<Long> compareRunIds) {
        EvalRun primaryRun = requireEvalRun(runId);
        // 有序去重收集参与横向对比汇总的批次列表（主批次排首位）
        LinkedHashMap<Long, EvalRun> runsToCompare = new LinkedHashMap<>();
        runsToCompare.put(primaryRun.getId(), primaryRun);
        if (compareRunIds != null) {
            for (Long cid : compareRunIds) {
                if (cid != null && !runsToCompare.containsKey(cid)) {
                    EvalRun other = evalRunMapper.selectById(cid);
                    if (other != null) {
                        runsToCompare.put(other.getId(), other);
                    }
                }
            }
        }

        List<EvalCaseResult> primaryCases = evalCaseResultMapper.selectList(
                new LambdaQueryWrapper<EvalCaseResult>()
                        .eq(EvalCaseResult::getEvalRunId, runId)
                        .orderByAsc(EvalCaseResult::getId));

        String normalizedFmt = (format != null ? format.trim().toLowerCase(Locale.ROOT) : "csv");
        boolean isMarkdown = "markdown".equals(normalizedFmt) || "md".equals(normalizedFmt);
        if (!isMarkdown && !"csv".equals(normalizedFmt)) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "不支持的导出格式（仅支持 csv 或 markdown）: " + format);
        }

        String content = isMarkdown
                ? buildMarkdownExport(new ArrayList<>(runsToCompare.values()), primaryRun, primaryCases)
                : buildCsvExport(new ArrayList<>(runsToCompare.values()), primaryRun, primaryCases);
        String ext = isMarkdown ? "md" : "csv";
        MediaType mediaType = isMarkdown
                ? MediaType.parseMediaType("text/markdown;charset=UTF-8")
                : MediaType.parseMediaType("text/csv;charset=UTF-8");

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"helix-eval-run-" + runId + "." + ext + "\"")
                .contentType(mediaType)
                .body(content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 后台顺序执行批次内所有基准测试用例，实时更新进度与聚合指标并在每条用例后回收临时工作区。
     *
     * @param runId       评测批次 ID
     * @param adminUserId 触发管理员 ID
     * @param repo        目标代码仓库实体
     * @param mode        实验模式枚举
     * @param modelPreset 模型档位预设
     * @param cases       选中的基准测试用例列表
     */
    private void executeEvalBatch(Long runId,
                                  Long adminUserId,
                                  CodeRepository repo,
                                  ExperimentModeEnum mode,
                                  String modelPreset,
                                  List<BenchmarkCase> cases) {
        EvalRun run = evalRunMapper.selectById(runId);
        if (run == null) {
            return;
        }
        int defaultMaxRounds = settingsService.getIntValue(SettingsServiceImpl.KEY_DEFAULT_MAX_REPAIR_ROUNDS, 3);
        int caseMaxRounds = mode.isMultiAgentPipeline() ? defaultMaxRounds : 0;
        // 累积已完成用例结果列表，用于逐条实时重算聚合指标
        List<EvalCaseResult> collectedResults = new ArrayList<>();

        try {
            for (BenchmarkCase benchCase : cases) {
                EvalCaseResult caseResult = executeSingleBenchmarkCase(
                        runId, adminUserId, repo, mode, modelPreset, caseMaxRounds, benchCase);
                evalCaseResultMapper.insert(caseResult);
                collectedResults.add(caseResult);

                EvalSummaryMetrics progressMetrics = buildSummaryMetrics(cases.size(), collectedResults);
                run.setCompletedCases(collectedResults.size());
                run.setSummaryJson(JsonUtils.toJsonSafe(progressMetrics));
                evalRunMapper.updateById(run);
            }

            EvalSummaryMetrics finalMetrics = buildSummaryMetrics(cases.size(), collectedResults);
            run.setStatus("COMPLETED");
            run.setCompletedCases(collectedResults.size());
            run.setSummaryJson(JsonUtils.toJsonSafe(finalMetrics));
            run.setFinishedAt(LocalDateTime.now());
            evalRunMapper.updateById(run);
        } catch (Exception ex) {
            log.error("基准评测批次 #{} 执行异常终止: {}", runId, ex.getMessage(), ex);
            run.setStatus("FAILED");
            run.setSummaryJson(JsonUtils.toJsonSafe(buildSummaryMetrics(cases.size(), collectedResults)));
            run.setFinishedAt(LocalDateTime.now());
            evalRunMapper.updateById(run);
        }
    }

    /**
     * 为单条基准用例创建隔离维护任务与工作副本，同步执行无人值守评测并清理临时工作区目录。
     *
     * @param runId        评测批次 ID
     * @param adminUserId  触发管理员 ID
     * @param repo         目标代码仓库实体
     * @param mode         实验模式枚举
     * @param modelPreset  模型预设
     * @param maxRounds    允许的最大自动修复轮次
     * @param benchCase    单条基准测试用例
     * @return 单条用例执行结果实体
     */
    private EvalCaseResult executeSingleBenchmarkCase(Long runId,
                                                      Long adminUserId,
                                                      CodeRepository repo,
                                                      ExperimentModeEnum mode,
                                                      String modelPreset,
                                                      int maxRounds,
                                                      BenchmarkCase benchCase) {
        LocalDateTime now = LocalDateTime.now();
        String taskTitle = String.format("[Eval #%d][%s] %s", runId, benchCase.caseId(), benchCase.title());
        if (taskTitle.length() > 255) {
            taskTitle = taskTitle.substring(0, 255);
        }
        String resolvedTaskType = resolveCaseTaskType(benchCase.taskType());

        MaintenanceTask task = new MaintenanceTask();
        task.setRepoId(repo.getId());
        task.setTitle(taskTitle);
        task.setTaskType(resolvedTaskType);
        task.setDescription(benchCase.description());
        task.setIssueNumber(benchCase.issueNumber());
        task.setBaseBranch(repo.getDefaultBranch());
        task.setTaskBranch("eval/pending");
        task.setWorkspaceRelPath("eval-pending");
        task.setModelPreset(modelPreset);
        task.setRequireApproval(false);
        task.setMaxRepairRounds(maxRounds);
        task.setCurrentRound(0);
        task.setStatus(TaskStatusEnum.CREATED.name());
        task.setTotalPromptTokens(0L);
        task.setTotalCompletionTokens(0L);
        task.setTotalTokens(0L);
        task.setLlmCallCount(0);
        task.setDurationMs(0L);
        task.setCreatedBy(adminUserId);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);

        String safeCaseSlug = benchCase.caseId().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        String branch = String.format("eval/run-%d-%s-task-%d", runId, safeCaseSlug, task.getId());
        String workspaceRel = "task-" + task.getId();
        task.setTaskBranch(branch);
        task.setWorkspaceRelPath(workspaceRel);
        taskMapper.updateById(task);

        Path workspaceDir = null;
        try {
            workspaceDir = gitRepoStorage.createTaskWorkspace(
                    repo.getId(), Path.of(repo.getLocalBasePath()), repo.getDefaultBranch(), branch, workspaceRel);

            TaskOrchestrator.BenchmarkCaseExecutionResult exec = taskOrchestrator.runUnattendedBenchmarkCase(
                    task.getId(), mode, benchCase.groundTruthFiles());

            // 归因明细载荷（记录检索/诊断 Top-5 文件、修改文件、标准答案与错误原因）
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("category", benchCase.category());
            detail.put("difficulty", benchCase.difficulty());
            detail.put("groundTruthFiles", benchCase.groundTruthFiles() != null ? benchCase.groundTruthFiles() : List.of());
            detail.put("top5Files", exec.top5Files());
            detail.put("changedFiles", exec.changedFiles());
            if (exec.errorMessage() != null && !exec.errorMessage().isBlank()) {
                detail.put("errorMessage", exec.errorMessage());
            }

            EvalCaseResult row = new EvalCaseResult();
            row.setEvalRunId(runId);
            row.setCaseId(benchCase.caseId());
            row.setTaskId(task.getId());
            row.setFileHitTop5(exec.fileHitTop5());
            row.setCompilePassed(exec.compilePassed());
            row.setTestsPassed(exec.testsPassed());
            row.setTaskCompleted(exec.taskCompleted());
            row.setRepairRounds(exec.repairRounds());
            row.setTotalTokens(exec.totalTokens());
            row.setDurationMs(exec.durationMs());
            row.setDetailJson(JsonUtils.toJsonSafe(detail));
            return row;
        } catch (Exception ex) {
            log.warn("基准用例 {} 执行失败: {}", benchCase.caseId(), ex.getMessage());
            task.setStatus(TaskStatusEnum.FAILED.name());
            task.setErrorMessage(ex.getMessage());
            task.setFinishedAt(LocalDateTime.now());
            taskMapper.updateById(task);

            EvalCaseResult failed = new EvalCaseResult();
            failed.setEvalRunId(runId);
            failed.setCaseId(benchCase.caseId());
            failed.setTaskId(task.getId());
            failed.setFileHitTop5(false);
            failed.setCompilePassed(false);
            failed.setTestsPassed(false);
            failed.setTaskCompleted(false);
            failed.setRepairRounds(0);
            failed.setTotalTokens(0L);
            failed.setDurationMs(0L);
            failed.setDetailJson(JsonUtils.toJsonSafe(Map.of("errorMessage", String.valueOf(ex.getMessage()))));
            return failed;
        } finally {
            // 评测任务已将 finalDiff 与快照持久化落库，及时清理临时工作区避免批量评测占满磁盘
            if (workspaceDir != null) {
                gitRepoStorage.deleteTaskWorkspace(workspaceDir);
            }
        }
    }

    /**
     * 基于已完成的单用例结果列表聚合计算 Top-5 命中率、编译通过率、单测通过率、完成率、平均修复轮次、Token 与耗时指标。
     *
     * @param totalCases 批次计划总用例数
     * @param results    已完成用例结果列表
     * @return 聚合定量指标对象
     */
    private EvalSummaryMetrics buildSummaryMetrics(int totalCases, List<EvalCaseResult> results) {
        int completed = results.size();
        // 各项指标命中与累计数统计计数器
        int hitCount = 0;
        int compileCount = 0;
        int testCount = 0;
        int taskDoneCount = 0;
        long sumRepairRounds = 0L;
        long sumTokens = 0L;
        long sumDurationMs = 0L;

        for (EvalCaseResult r : results) {
            if (Boolean.TRUE.equals(r.getFileHitTop5())) {
                hitCount++;
            }
            if (Boolean.TRUE.equals(r.getCompilePassed())) {
                compileCount++;
            }
            if (Boolean.TRUE.equals(r.getTestsPassed())) {
                testCount++;
            }
            if (Boolean.TRUE.equals(r.getTaskCompleted())) {
                taskDoneCount++;
            }
            sumRepairRounds += r.getRepairRounds() != null ? r.getRepairRounds() : 0;
            sumTokens += r.getTotalTokens() != null ? r.getTotalTokens() : 0L;
            sumDurationMs += r.getDurationMs() != null ? r.getDurationMs() : 0L;
        }

        double denom = completed > 0 ? completed : 1.0;
        return new EvalSummaryMetrics(
                totalCases,
                completed,
                hitCount,
                completed > 0 ? round4(hitCount / denom) : 0.0,
                compileCount,
                completed > 0 ? round4(compileCount / denom) : 0.0,
                testCount,
                completed > 0 ? round4(testCount / denom) : 0.0,
                taskDoneCount,
                completed > 0 ? round4(taskDoneCount / denom) : 0.0,
                completed > 0 ? round2(sumRepairRounds / denom) : 0.0,
                completed > 0 ? round2(sumTokens / denom) : 0.0,
                sumTokens,
                completed > 0 ? round2(sumDurationMs / denom) : 0.0,
                sumDurationMs
        );
    }

    /**
     * 构建适合论文实验章节直接引用的 Markdown 横向对比汇总表与逐用例明细表。
     *
     * @param comparedRuns 参与横向对比的评测批次列表
     * @param primaryRun   主评测批次
     * @param primaryCases 主批次的逐用例结果列表
     * @return 标准 Markdown 文本
     */
    private String buildMarkdownExport(List<EvalRun> comparedRuns,
                                       EvalRun primaryRun,
                                       List<EvalCaseResult> primaryCases) {
        StringBuilder md = new StringBuilder();
        md.append("# Helix 基准评测对比实验报告\n\n");
        md.append("## 1. 实验批次聚合指标对比\n\n");
        md.append("| Run ID | 批次名称 | 实验模式 | 模型预设 | 完成/总数 | Top-5 命中率 | 编译通过率 | 单测通过率 | 任务完成率 | 平均修复轮次 | 平均 Token | 平均耗时(ms) |\n");
        md.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
        for (EvalRun r : comparedRuns) {
            EvalSummaryMetrics m = parseMetrics(r.getSummaryJson(), r.getTotalCases());
            md.append("| #").append(r.getId())
                    .append(" | ").append(escapeMd(r.getName()))
                    .append(" | `").append(r.getExperimentMode()).append("`")
                    .append(" | ").append(r.getModelPreset())
                    .append(" | ").append(m.completedCases()).append("/").append(m.totalCases())
                    .append(" | ").append(formatPercent(m.fileHitTop5Rate()))
                    .append(" | ").append(formatPercent(m.compilePassRate()))
                    .append(" | ").append(formatPercent(m.testPassRate()))
                    .append(" | ").append(formatPercent(m.taskCompletionRate()))
                    .append(" | ").append(String.format(Locale.ROOT, "%.2f", m.avgRepairRounds()))
                    .append(" | ").append(String.format(Locale.ROOT, "%.1f", m.avgTokens()))
                    .append(" | ").append(String.format(Locale.ROOT, "%.1f", m.avgDurationMs()))
                    .append(" |\n");
        }

        md.append("\n## 2. 主批次逐用例明细（Run #").append(primaryRun.getId())
                .append(" - ").append(escapeMd(primaryRun.getName())).append("）\n\n");
        md.append("| Case ID | Task ID | Top-5 命中 | 编译通过 | 单测通过 | 任务完成 | 修复轮次 | Token | 耗时(ms) |\n");
        md.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
        for (EvalCaseResult c : primaryCases) {
            md.append("| ").append(c.getCaseId())
                    .append(" | ").append(c.getTaskId() != null ? "#" + c.getTaskId() : "-")
                    .append(" | ").append(Boolean.TRUE.equals(c.getFileHitTop5()) ? "PASS" : "FAIL")
                    .append(" | ").append(Boolean.TRUE.equals(c.getCompilePassed()) ? "PASS" : "FAIL")
                    .append(" | ").append(Boolean.TRUE.equals(c.getTestsPassed()) ? "PASS" : "FAIL")
                    .append(" | ").append(Boolean.TRUE.equals(c.getTaskCompleted()) ? "PASS" : "FAIL")
                    .append(" | ").append(c.getRepairRounds() != null ? c.getRepairRounds() : 0)
                    .append(" | ").append(c.getTotalTokens() != null ? c.getTotalTokens() : 0L)
                    .append(" | ").append(c.getDurationMs() != null ? c.getDurationMs() : 0L)
                    .append(" |\n");
        }
        return md.toString();
    }

    /**
     * 构建结构化 UTF-8 CSV 统计表格（含批次聚合对比区块与主批次逐用例明细区块）。
     *
     * @param comparedRuns 参与对比的评测批次列表
     * @param primaryRun   主评测批次
     * @param primaryCases 主批次逐用例明细列表
     * @return 标准 CSV 文本
     */
    private String buildCsvExport(List<EvalRun> comparedRuns,
                                  EvalRun primaryRun,
                                  List<EvalCaseResult> primaryCases) {
        StringBuilder csv = new StringBuilder();
        csv.append("section,run_id,name,experiment_mode,model_preset,completed_cases,total_cases,")
                .append("file_hit_top5_rate,compile_pass_rate,test_pass_rate,task_completion_rate,")
                .append("avg_repair_rounds,avg_tokens,total_tokens,avg_duration_ms\n");
        for (EvalRun r : comparedRuns) {
            EvalSummaryMetrics m = parseMetrics(r.getSummaryJson(), r.getTotalCases());
            csv.append("SUMMARY,")
                    .append(r.getId()).append(',')
                    .append(escapeCsv(r.getName())).append(',')
                    .append(escapeCsv(r.getExperimentMode())).append(',')
                    .append(escapeCsv(r.getModelPreset())).append(',')
                    .append(m.completedCases()).append(',')
                    .append(m.totalCases()).append(',')
                    .append(m.fileHitTop5Rate()).append(',')
                    .append(m.compilePassRate()).append(',')
                    .append(m.testPassRate()).append(',')
                    .append(m.taskCompletionRate()).append(',')
                    .append(m.avgRepairRounds()).append(',')
                    .append(m.avgTokens()).append(',')
                    .append(m.totalTokens()).append(',')
                    .append(m.avgDurationMs()).append('\n');
        }
        csv.append("\nsection,run_id,case_id,task_id,file_hit_top5,compile_passed,tests_passed,")
                .append("task_completed,repair_rounds,total_tokens,duration_ms\n");
        for (EvalCaseResult c : primaryCases) {
            csv.append("CASE,")
                    .append(primaryRun.getId()).append(',')
                    .append(escapeCsv(c.getCaseId())).append(',')
                    .append(c.getTaskId() != null ? c.getTaskId() : "").append(',')
                    .append(Boolean.TRUE.equals(c.getFileHitTop5())).append(',')
                    .append(Boolean.TRUE.equals(c.getCompilePassed())).append(',')
                    .append(Boolean.TRUE.equals(c.getTestsPassed())).append(',')
                    .append(Boolean.TRUE.equals(c.getTaskCompleted())).append(',')
                    .append(c.getRepairRounds() != null ? c.getRepairRounds() : 0).append(',')
                    .append(c.getTotalTokens() != null ? c.getTotalTokens() : 0L).append(',')
                    .append(c.getDurationMs() != null ? c.getDurationMs() : 0L).append('\n');
        }
        return csv.toString();
    }

    /**
     * 解析 {@code benchmarks/} 根目录绝对路径。
     *
     * @return 规范化后的基准集目录路径
     */
    private Path resolveBenchmarksRoot() {
        return Path.of(properties.getWorkspace().getBenchmarksDir()).toAbsolutePath().normalize();
    }

    /**
     * 经路径安全护栏校验后读取并解析指定基准评测集 JSON 文件。
     *
     * @param datasetRelPath 相对于 {@code benchmarks/} 目录的数据集路径
     * @return 基准测试用例列表
     */
    private List<BenchmarkCase> loadDatasetCases(String datasetRelPath) {
        Path root = resolveBenchmarksRoot();
        Path file = WorkspacePathUtils.resolveSafePath(root, datasetRelPath);
        if (!Files.isRegularFile(file)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "未找到基准评测集文件: " + datasetRelPath);
        }
        try {
            return parseDatasetFile(file);
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "解析基准评测集 JSON 失败: " + ex.getMessage());
        }
    }

    /**
     * 读取并反序列化单个基准评测集 JSON 文件为 {@link BenchmarkCase} 列表。
     *
     * @param file JSON 文件绝对路径
     * @return 解析后的用例列表
     * @throws IOException 读取文件失败时抛出
     */
    private List<BenchmarkCase> parseDatasetFile(Path file) throws IOException {
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        List<BenchmarkCase> cases = JsonUtils.fromJson(raw, new TypeReference<List<BenchmarkCase>>() {
        });
        return cases != null ? cases : List.of();
    }

    /**
     * 按可选用例 ID 白名单与最大用例数上限筛选本次评测实际运行的用例集合。
     *
     * @param allCases 全量用例列表
     * @param caseIds  可选用例 ID 白名单
     * @param maxCases 可选最大运行条数上限
     * @return 筛选后的用例列表
     */
    private List<BenchmarkCase> filterCases(List<BenchmarkCase> allCases, List<String> caseIds, Integer maxCases) {
        List<BenchmarkCase> filtered = allCases;
        if (caseIds != null && !caseIds.isEmpty()) {
            // 规范化白名单用例编号集合（大写）
            Set<String> allowSet = caseIds.stream()
                    .filter(Objects::nonNull)
                    .map(s -> s.trim().toUpperCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            filtered = allCases.stream()
                    .filter(c -> c.caseId() != null && allowSet.contains(c.caseId().toUpperCase(Locale.ROOT)))
                    .toList();
        }
        if (maxCases != null && maxCases > 0 && filtered.size() > maxCases) {
            return filtered.subList(0, maxCases);
        }
        return filtered;
    }

    /**
     * 定位评测目标代码仓库（显式指定 {@code repoId} 优先；缺省时优先匹配最近导入的 {@code LOCAL_DEMO} 仓库）。
     *
     * @param repoId 可选仓库 ID
     * @return 目标代码仓库实体
     */
    private CodeRepository resolveTargetRepository(Long repoId) {
        if (repoId != null) {
            CodeRepository repo = repoMapper.selectById(repoId);
            if (repo == null) {
                throw new HelixBaseException(ResultEnum.NOT_FOUND, "指定的评测目标仓库不存在: " + repoId);
            }
            return repo;
        }
        CodeRepository demo = repoMapper.selectOne(new LambdaQueryWrapper<CodeRepository>()
                .eq(CodeRepository::getPlatformType, RepoPlatformEnum.LOCAL_DEMO.name())
                .orderByDesc(CodeRepository::getId)
                .last("LIMIT 1"));
        if (demo != null) {
            return demo;
        }
        CodeRepository anyRepo = repoMapper.selectOne(new LambdaQueryWrapper<CodeRepository>()
                .orderByDesc(CodeRepository::getId)
                .last("LIMIT 1"));
        if (anyRepo == null) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "当前尚未导入任何代码仓库，请先导入内置演示靶场（LOCAL_DEMO）后再运行评测");
        }
        return anyRepo;
    }

    /**
     * 解析并校验实验模式枚举。
     *
     * @param raw 原始实验模式字符串
     * @return 合法实验模式枚举
     */
    private ExperimentModeEnum resolveExperimentMode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "experimentMode 不能为空");
        }
        try {
            return ExperimentModeEnum.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "不支持的实验模式: " + raw);
        }
    }

    /**
     * 解析基准评测使用的模型档位预设（PRO / FLASH）。
     *
     * @param presetOverride 可选预设覆盖
     * @return 规范化后的预设名
     */
    private String resolveModelPreset(String presetOverride) {
        String candidate = (presetOverride != null && !presetOverride.isBlank())
                ? presetOverride.trim().toUpperCase(Locale.ROOT)
                : settingsService.getStringValue(SettingsServiceImpl.KEY_DEFAULT_MODEL_PRESET, ModelRouter.PRESET_PRO);
        return ModelRouter.PRESET_FLASH.equalsIgnoreCase(candidate) ? ModelRouter.PRESET_FLASH : ModelRouter.PRESET_PRO;
    }

    /**
     * 规范化单条基准用例的任务类型（默认回退为 {@code AUTO_REPAIR}）。
     *
     * @param raw 用例 JSON 中的任务类型字段
     * @return 合法任务类型枚举名
     */
    private String resolveCaseTaskType(String raw) {
        if (raw == null || raw.isBlank()) {
            return TaskTypeEnum.AUTO_REPAIR.name();
        }
        try {
            return TaskTypeEnum.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ex) {
            return TaskTypeEnum.AUTO_REPAIR.name();
        }
    }

    /**
     * 校验并返回指定主键的评测批次实体。
     *
     * @param runId 评测批次 ID
     * @return 评测批次实体
     */
    private EvalRun requireEvalRun(Long runId) {
        EvalRun run = evalRunMapper.selectById(runId);
        if (run == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "基准评测批次不存在: " + runId);
        }
        return run;
    }

    /**
     * 将 {@link EvalRun} 数据库实体转换为前端展示视图。
     *
     * @param run     评测批次实体
     * @param creator 触发人管理员实体（可为 null）
     * @return 评测批次摘要视图
     */
    private EvalRunResult toRunResult(EvalRun run, SysUser creator) {
        String label = run.getExperimentMode();
        try {
            label = ExperimentModeEnum.valueOf(run.getExperimentMode()).getLabel();
        } catch (Exception ignored) {
        }
        int total = run.getTotalCases() != null ? run.getTotalCases() : 0;
        int completed = run.getCompletedCases() != null ? run.getCompletedCases() : 0;
        return new EvalRunResult(
                run.getId(),
                run.getName(),
                run.getDatasetPath(),
                run.getExperimentMode(),
                label,
                run.getModelPreset(),
                run.getStatus(),
                total,
                completed,
                parseMetrics(run.getSummaryJson(), total),
                run.getTriggeredBy(),
                creator != null ? creator.getNickname() : "",
                run.getStartedAt(),
                run.getFinishedAt()
        );
    }

    /**
     * 将 {@link EvalCaseResult} 数据库实体转换为单用例明细视图（反序列化归因明细中的文件清单与错误原因）。
     *
     * @param row 单用例结果实体
     * @return 单用例明细视图
     */
    private EvalCaseItemResult toCaseItemResult(EvalCaseResult row) {
        List<String> top5Files = List.of();
        List<String> changedFiles = List.of();
        String errorMessage = null;
        if (row.getDetailJson() != null && !row.getDetailJson().isBlank()) {
            try {
                Map<String, Object> detail = JsonUtils.fromJson(row.getDetailJson(), new TypeReference<Map<String, Object>>() {
                });
                if (detail != null) {
                    top5Files = extractStringList(detail.get("top5Files"));
                    changedFiles = extractStringList(detail.get("changedFiles"));
                    Object err = detail.get("errorMessage");
                    errorMessage = err != null ? String.valueOf(err) : null;
                }
            } catch (Exception ignored) {
            }
        }
        return new EvalCaseItemResult(
                row.getId(),
                row.getCaseId(),
                row.getTaskId(),
                Boolean.TRUE.equals(row.getFileHitTop5()),
                Boolean.TRUE.equals(row.getCompilePassed()),
                Boolean.TRUE.equals(row.getTestsPassed()),
                Boolean.TRUE.equals(row.getTaskCompleted()),
                row.getRepairRounds() != null ? row.getRepairRounds() : 0,
                row.getTotalTokens() != null ? row.getTotalTokens() : 0L,
                row.getDurationMs() != null ? row.getDurationMs() : 0L,
                top5Files,
                changedFiles,
                errorMessage
        );
    }

    /**
     * 从反序列化后的松散 Map 字段安全提取字符串列表。
     *
     * @param raw 原始对象
     * @return 字符串列表
     */
    private List<String> extractStringList(Object raw) {
        if (!(raw instanceof Collection<?> col)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : col) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return result;
    }

    /**
     * 安全反序列化 {@code summaryJson} 为 {@link EvalSummaryMetrics}，解析失败或为空时返回零值指标对象。
     *
     * @param json       聚合指标 JSON
     * @param totalCases 计划总用例数
     * @return 聚合指标对象
     */
    private EvalSummaryMetrics parseMetrics(String json, Integer totalCases) {
        int safeTotal = totalCases != null ? totalCases : 0;
        if (json == null || json.isBlank()) {
            return buildSummaryMetrics(safeTotal, List.of());
        }
        try {
            EvalSummaryMetrics parsed = JsonUtils.fromJson(json, EvalSummaryMetrics.class);
            return parsed != null ? parsed : buildSummaryMetrics(safeTotal, List.of());
        } catch (Exception ex) {
            return buildSummaryMetrics(safeTotal, List.of());
        }
    }

    /**
     * 将小数比例保留两位百分比格式化（如 {@code 0.875 -> "87.5%"}）。
     *
     * @param rate 比率值（0.0 ~ 1.0）
     * @return 百分比字符串
     */
    private String formatPercent(double rate) {
        return String.format(Locale.ROOT, "%.1f%%", rate * 100.0);
    }

    /**
     * 将浮点指标四舍五入保留 4 位小数。
     *
     * @param val 原始浮点值
     * @return 4 位小数精度值
     */
    private double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }

    /**
     * 将浮点均值四舍五入保留 2 位小数。
     *
     * @param val 原始浮点值
     * @return 2 位小数精度值
     */
    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    /**
     * 对 Markdown 表格单元格中的竖线与换行字符做安全转义。
     *
     * @param raw 原始单元格文本
     * @return 安全转义后的文本
     */
    private String escapeMd(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }

    /**
     * 对 CSV 单元格执行 RFC 4180 双引号包裹与转义。
     *
     * @param raw 原始单元格文本
     * @return 转义后的 CSV 字段值
     */
    private String escapeCsv(String raw) {
        if (raw == null) {
            return "";
        }
        String escaped = raw.replace("\"", "\"\"").replace("\r", "").replace("\n", " ");
        if (escaped.contains(",") || escaped.contains("\"")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }
}
