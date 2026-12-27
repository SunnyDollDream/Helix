package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.*;
import com.sunnydoll.helix.pojo.domain.contract.CodeReviewReport;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.contract.FixPlan;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.*;
import com.sunnydoll.helix.pojo.model.request.task.ConfirmTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreatePrRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskCommentRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.ResolveConflictRequest;
import com.sunnydoll.helix.pojo.model.request.task.RunIssueTaskRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueCommentResult;
import com.sunnydoll.helix.pojo.model.result.task.*;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.service.*;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.type.TypeReference;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 维护任务管理、权限校验、协作评审与 SSE 事件流服务实现类。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskServiceImpl implements TaskService {

    /** 终态任务状态集合（用于同 Issue 防撞车检查与 SSE 流关闭判断） */
    private static final Set<String> TERMINAL_STATUSES = Set.of(
            TaskStatusEnum.COMPLETED.name(),
            TaskStatusEnum.NEED_HUMAN_REVIEW.name(),
            TaskStatusEnum.FAILED.name(),
            TaskStatusEnum.CANCELLED.name()
    );
    /** 构造冲突消解双边意图时，己方源任务补丁 Diff 摘要的最大字符上限 */
    private static final int MAX_CONFLICT_OURS_DIFF_CHARS = 4000;

    private final MaintenanceTaskMapper taskMapper;
    private final CodeRepositoryMapper repoMapper;
    private final RepoIssueMapper issueMapper;
    private final SysUserMapper userMapper;
    private final AgentExecutionTraceMapper traceMapper;
    private final ToolInvocationLogMapper toolLogMapper;
    private final TaskPatchSnapshotMapper snapshotMapper;
    private final TaskCommentMapper commentMapper;
    private final GitRepoStorage gitRepoStorage;
    private final QuotaService quotaService;
    private final SettingsService settingsService;
    private final ActivityService activityService;
    private final TaskEventBroadcaster eventBroadcaster;
    private final TaskOrchestrator taskOrchestrator;
    private final GitHubPullRequestClient gitHubPullRequestClient;
    private final HelixProperties helixProperties;

    /**
     * 手动发起一条维护任务：校验额度 -> 插入任务 -> 读锁克隆隔离工作区与任务分支 -> 异步启动状态机。
     *
     * @param userId  当前登录用户 ID
     * @param request 发起任务请求体
     * @return 新建任务详情视图响应
     */
    @Override
    public CommonResult<TaskDetailResult> createTask(Long userId, CreateTaskRequest request) {
        SysUser user = requireUser(userId);
        quotaService.assertQuotaAvailable(user);
        CodeRepository repo = requireRepo(request.repoId());
        TaskTypeEnum taskType = resolveTaskType(request.taskType(), TaskTypeEnum.AUTO_REPAIR);

        MaintenanceTask created = createAndLaunchTask(
                user, repo, null,
                request.title().trim(),
                taskType,
                request.description().trim(),
                null, null,
                request.modelPreset(),
                Boolean.TRUE.equals(request.requireApproval()),
                request.maxRepairRounds()
        );

        activityService.record(userId, "CREATE_TASK", repo.getId(), created.getId(), null,
                "发起维护任务 #" + created.getId() + "：" + created.getTitle(),
                Map.of("taskType", created.getTaskType(), "modelPreset", created.getModelPreset()));

        return CommonResult.success(toDetail(created, repo));
    }

    /**
     * 基于仓库 Issue 一键发起维护任务（含每日 Token 额度校验与同仓库同 Issue 防撞车拦截 {@code C0409}）。
     *
     * @param userId      当前登录用户 ID
     * @param repoId      仓库 ID
     * @param issueNumber Issue 编号
     * @param request     可选发起参数
     * @return 新建任务详情视图响应
     */
    @Override
    public CommonResult<TaskDetailResult> runIssueTask(Long userId,
                                                       Long repoId,
                                                       Integer issueNumber,
                                                       RunIssueTaskRequest request) {
        SysUser user = requireUser(userId);
        quotaService.assertQuotaAvailable(user);
        CodeRepository repo = requireRepo(repoId);

        RepoIssue issue = issueMapper.selectOne(new LambdaQueryWrapper<RepoIssue>()
                .eq(RepoIssue::getRepoId, repoId)
                .eq(RepoIssue::getIssueNumber, issueNumber));
        if (issue == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "未找到仓库 Issue #" + issueNumber);
        }

        boolean forceDuplicate = request != null && Boolean.TRUE.equals(request.forceDuplicate());
        if (!forceDuplicate) {
            // 同仓库同 Issue 已有运行中（非终态）任务时返回 C0409 及当前处理人信息防撞车
            MaintenanceTask running = taskMapper.selectOne(new LambdaQueryWrapper<MaintenanceTask>()
                    .eq(MaintenanceTask::getRepoId, repoId)
                    .eq(MaintenanceTask::getIssueNumber, issueNumber)
                    .notIn(MaintenanceTask::getStatus, TERMINAL_STATUSES)
                    .orderByDesc(MaintenanceTask::getId)
                    .last("LIMIT 1"));
            if (running != null) {
                SysUser owner = userMapper.selectById(running.getCreatedBy());
                String ownerNickname = owner != null ? owner.getNickname() : "团队成员";
                throw new HelixBaseException(
                        ResultEnum.ISSUE_TASK_RUNNING,
                        String.format("Issue #%d 已有 %s 正在处理（任务 #%d）", issueNumber, ownerNickname, running.getId()),
                        Map.of(
                                "runningTaskId", running.getId(),
                                "ownerUserId", running.getCreatedBy(),
                                "ownerNickname", ownerNickname,
                                "status", running.getStatus()
                        )
                );
            }
        }

        TaskTypeEnum taskType = resolveTaskType(request != null ? request.taskType() : null, TaskTypeEnum.AUTO_REPAIR);
        String combinedDesc = assembleIssueDescription(issue);
        String title = String.format("[#%d] %s", issueNumber, issue.getTitle());
        if (title.length() > 255) {
            title = title.substring(0, 255);
        }

        MaintenanceTask created = createAndLaunchTask(
                user, repo, null,
                title, taskType, combinedDesc,
                issueNumber, issue.getHtmlUrl(),
                request != null ? request.modelPreset() : null,
                request != null && Boolean.TRUE.equals(request.requireApproval()),
                null
        );

        activityService.record(userId, "RUN_ISSUE_TASK", repoId, created.getId(), issueNumber,
                "针对 Issue #" + issueNumber + " 一键发起 " + taskType.getLabel() + " 任务 #" + created.getId(),
                Map.of("issueNumber", issueNumber, "taskType", taskType.name()));

        return CommonResult.success(toDetail(created, repo));
    }

    /**
     * 按可选筛选条件查询全员维护任务列表（按 ID 降序）。
     *
     * @param repoId    可选仓库 ID
     * @param createdBy 可选发起人用户 ID
     * @param status    可选状态枚举名
     * @return 任务摘要列表响应
     */
    @Override
    public CommonResult<List<TaskSummaryResult>> listTasks(Long repoId, Long createdBy, String status) {
        LambdaQueryWrapper<MaintenanceTask> wrapper = new LambdaQueryWrapper<MaintenanceTask>()
                .eq(repoId != null, MaintenanceTask::getRepoId, repoId)
                .eq(createdBy != null, MaintenanceTask::getCreatedBy, createdBy)
                .eq(status != null && !status.isBlank(), MaintenanceTask::getStatus, status)
                .orderByDesc(MaintenanceTask::getId);
        List<MaintenanceTask> tasks = taskMapper.selectList(wrapper);
        if (tasks.isEmpty()) {
            return CommonResult.success(List.of());
        }

        // 批量查表聚合仓库名称与发起人昵称，避免 N+1 查询
        Set<Long> repoIds = tasks.stream().map(MaintenanceTask::getRepoId).collect(Collectors.toSet());
        Map<Long, CodeRepository> repoMap = repoMapper.selectByIds(repoIds).stream()
                .collect(Collectors.toMap(CodeRepository::getId, Function.identity()));
        Set<Long> userIds = tasks.stream().map(MaintenanceTask::getCreatedBy).collect(Collectors.toSet());
        Map<Long, SysUser> userMap = userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));

        List<TaskSummaryResult> items = tasks.stream().map(t -> {
            CodeRepository r = repoMap.get(t.getRepoId());
            SysUser u = userMap.get(t.getCreatedBy());
            return new TaskSummaryResult(
                    t.getId(),
                    t.getRepoId(),
                    r != null ? r.getName() : "",
                    t.getParentTaskId(),
                    t.getTitle(),
                    t.getTaskType(),
                    t.getIssueNumber(),
                    t.getStatus(),
                    t.getRiskLevel(),
                    t.getModelPreset(),
                    t.getCurrentRound() != null ? t.getCurrentRound() : 0,
                    t.getMaxRepairRounds() != null ? t.getMaxRepairRounds() : 3,
                    t.getTotalTokens() != null ? t.getTotalTokens() : 0L,
                    t.getDurationMs() != null ? t.getDurationMs() : 0L,
                    t.getPrUrl(),
                    t.getCreatedBy(),
                    u != null ? u.getNickname() : "",
                    t.getCreatedAt(),
                    t.getFinishedAt()
            );
        }).toList();
        return CommonResult.success(items);
    }

    /**
     * 查询单个维护任务完整详情。
     *
     * @param taskId 任务 ID
     * @return 任务详情响应
     */
    @Override
    public CommonResult<TaskDetailResult> getTaskDetail(Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        CodeRepository repo = repoMapper.selectById(task.getRepoId());
        return CommonResult.success(toDetail(task, repo));
    }

    /**
     * 取消运行中或挂起审批的任务（严格校验操作权限：仅限发起人或 ADMIN）。
     *
     * @param operatorId 操作人 ID
     * @param taskId     任务 ID
     * @return 更新后的任务详情响应
     */
    @Override
    public CommonResult<TaskDetailResult> cancelTask(Long operatorId, Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, task);
        if (TERMINAL_STATUSES.contains(task.getStatus())) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "任务已处于终态（" + task.getStatus() + "），无法取消");
        }

        taskOrchestrator.requestCancel(taskId);
        activityService.record(operatorId, "CANCEL_TASK", task.getRepoId(), taskId, task.getIssueNumber(),
                "取消维护任务 #" + taskId + "：" + task.getTitle(), Map.of("previousStatus", task.getStatus()));

        MaintenanceTask refreshed = requireTask(taskId);
        return CommonResult.success(toDetail(refreshed, repoMapper.selectById(refreshed.getRepoId())));
    }

    /**
     * 对高风险挂起任务执行人工审批（{@code APPROVE}）或附意见打回重规划（{@code REJECT}）。
     *
     * @param operatorId 操作人 ID
     * @param taskId     任务 ID
     * @param request    审批动作与意见
     * @return 更新后的任务详情响应
     */
    @Override
    public CommonResult<TaskDetailResult> confirmTask(Long operatorId, Long taskId, ConfirmTaskRequest request) {
        MaintenanceTask task = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, task);
        if (!TaskStatusEnum.WAITING_CONFIRMATION.name().equals(task.getStatus())) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                    "仅处于 WAITING_CONFIRMATION 状态的任务可执行审批，当前状态：" + task.getStatus());
        }

        String action = request.action().trim().toUpperCase(Locale.ROOT);
        if (!"APPROVE".equals(action) && !"REJECT".equals(action)) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "无效的审批动作（仅支持 APPROVE 或 REJECT）");
        }

        LocalDateTime now = LocalDateTime.now();
        task.setApprovedBy(operatorId);
        task.setApprovalComment(request.comment() != null ? request.comment().trim() : "");
        task.setApprovedAt(now);
        task.setUpdatedAt(now);
        taskMapper.updateById(task);

        if ("APPROVE".equals(action)) {
            activityService.record(operatorId, "APPROVE_TASK", task.getRepoId(), taskId, task.getIssueNumber(),
                    "批准高风险任务 #" + taskId + " 进入实施闭环",
                    Map.of("comment", task.getApprovalComment()));
            taskOrchestrator.resumeAfterApproval(taskId);
        } else {
            activityService.record(operatorId, "REJECT_TASK", task.getRepoId(), taskId, task.getIssueNumber(),
                    "打回高风险任务 #" + taskId + " 重新规划",
                    Map.of("comment", task.getApprovalComment()));
            taskOrchestrator.replanAfterRejection(taskId, task.getApprovalComment());
        }

        MaintenanceTask refreshed = requireTask(taskId);
        return CommonResult.success(toDetail(refreshed, repoMapper.selectById(refreshed.getRepoId())));
    }

    /**
     * 获取任务最新 Unified Git Diff（优先从任务工作区实时计算，工作区不存在时回退读取落库 {@code finalDiff}）。
     *
     * @param taskId 任务 ID
     * @return 任务 Diff 响应
     */
    @Override
    public CommonResult<TaskDiffResult> getTaskDiff(Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        String diff = gitRepoStorage.computeTaskNetDiff(workspaceDir, task.getBaseBranch());
        List<String> files = gitRepoStorage.listTaskNetChangedFiles(workspaceDir, task.getBaseBranch());
        if ((diff == null || diff.isBlank()) && task.getFinalDiff() != null && !task.getFinalDiff().isBlank()) {
            diff = task.getFinalDiff();
        }
        return CommonResult.success(new TaskDiffResult(taskId, task.getTaskBranch(), files, diff != null ? diff : ""));
    }

    /**
     * 查询任务的全部 Agent 调用执行轨迹（按步骤号升序）。
     *
     * @param taskId 任务 ID
     * @return 执行轨迹列表响应
     */
    @Override
    public CommonResult<List<TaskTraceResult>> listTaskTraces(Long taskId) {
        requireTask(taskId);
        List<AgentExecutionTrace> rows = traceMapper.selectList(
                new LambdaQueryWrapper<AgentExecutionTrace>()
                        .eq(AgentExecutionTrace::getTaskId, taskId)
                        .orderByAsc(AgentExecutionTrace::getStepOrder)
                        .orderByAsc(AgentExecutionTrace::getId));
        return CommonResult.success(rows.stream().map(t -> new TaskTraceResult(
                t.getId(),
                t.getTaskId(),
                t.getStepOrder() != null ? t.getStepOrder() : 0,
                t.getRoundNo() != null ? t.getRoundNo() : 0,
                t.getAgentRole(),
                t.getModelName(),
                t.getPromptSummary(),
                t.getOutputJson(),
                t.getPromptTokens() != null ? t.getPromptTokens() : 0,
                t.getCompletionTokens() != null ? t.getCompletionTokens() : 0,
                t.getTotalTokens() != null ? t.getTotalTokens() : 0,
                t.getLatencyMs() != null ? t.getLatencyMs() : 0L,
                Boolean.TRUE.equals(t.getSuccess()),
                t.getErrorMessage(),
                t.getCreatedAt()
        )).toList());
    }

    /**
     * 查询任务的全部受限工具调用审计日志。
     *
     * @param taskId 任务 ID
     * @return 工具调用日志列表响应
     */
    @Override
    public CommonResult<List<TaskToolLogResult>> listTaskToolLogs(Long taskId) {
        requireTask(taskId);
        List<ToolInvocationLog> rows = toolLogMapper.selectList(
                new LambdaQueryWrapper<ToolInvocationLog>()
                        .eq(ToolInvocationLog::getTaskId, taskId)
                        .orderByAsc(ToolInvocationLog::getId));
        return CommonResult.success(rows.stream().map(r -> new TaskToolLogResult(
                r.getId(),
                r.getTaskId(),
                r.getAgentRole(),
                r.getToolName(),
                r.getArgsJson(),
                r.getResultSummary(),
                Boolean.TRUE.equals(r.getSuccess()),
                r.getLatencyMs() != null ? r.getLatencyMs() : 0L,
                r.getCreatedAt()
        )).toList());
    }

    /**
     * 查询任务每轮修改/修复产生的补丁与沙箱验证快照。
     *
     * @param taskId 任务 ID
     * @return 补丁快照列表响应
     */
    @Override
    public CommonResult<List<TaskPatchSnapshotResult>> listTaskSnapshots(Long taskId) {
        requireTask(taskId);
        List<TaskPatchSnapshot> rows = snapshotMapper.selectList(
                new LambdaQueryWrapper<TaskPatchSnapshot>()
                        .eq(TaskPatchSnapshot::getTaskId, taskId)
                        .orderByAsc(TaskPatchSnapshot::getRoundNo)
                        .orderByAsc(TaskPatchSnapshot::getId));
        return CommonResult.success(rows.stream().map(s -> new TaskPatchSnapshotResult(
                s.getId(),
                s.getTaskId(),
                s.getRoundNo() != null ? s.getRoundNo() : 0,
                parseStringList(s.getChangedFilesJson()),
                s.getDiffContent(),
                Boolean.TRUE.equals(s.getCompilePassed()),
                s.getTestsRun() != null ? s.getTestsRun() : 0,
                s.getTestsPassed() != null ? s.getTestsPassed() : 0,
                s.getTestsFailed() != null ? s.getTestsFailed() : 0,
                safeFromJson(s.getTestReportJson(), VerificationReport.class),
                s.getCreatedAt()
        )).toList());
    }

    /**
     * 查询任务的协作评审留言列表（按时间升序）。
     *
     * @param taskId 任务 ID
     * @return 评审留言列表响应
     */
    @Override
    public CommonResult<List<TaskCommentResult>> listComments(Long taskId) {
        requireTask(taskId);
        List<TaskComment> comments = commentMapper.selectList(
                new LambdaQueryWrapper<TaskComment>()
                        .eq(TaskComment::getTaskId, taskId)
                        .orderByAsc(TaskComment::getCreatedAt)
                        .orderByAsc(TaskComment::getId));
        if (comments.isEmpty()) {
            return CommonResult.success(List.of());
        }
        Set<Long> userIds = comments.stream().map(TaskComment::getUserId).collect(Collectors.toSet());
        Map<Long, SysUser> userMap = userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        return CommonResult.success(comments.stream().map(c -> {
            SysUser u = userMap.get(c.getUserId());
            return new TaskCommentResult(
                    c.getId(),
                    c.getTaskId(),
                    c.getUserId(),
                    u != null ? u.getUsername() : "",
                    u != null ? u.getNickname() : "",
                    c.getContent(),
                    c.getCreatedAt()
            );
        }).toList());
    }

    /**
     * 发表任务协作评审留言并记入团队操作动态。
     *
     * @param userId  留言人 ID
     * @param taskId  任务 ID
     * @param request 留言内容请求体
     * @return 新建留言视图响应
     */
    @Override
    public CommonResult<TaskCommentResult> addComment(Long userId, Long taskId, CreateTaskCommentRequest request) {
        MaintenanceTask task = requireTask(taskId);
        SysUser user = requireUser(userId);

        TaskComment comment = new TaskComment();
        comment.setTaskId(taskId);
        comment.setUserId(userId);
        comment.setContent(request.content().trim());
        comment.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(comment);

        activityService.record(userId, "COMMENT_TASK", task.getRepoId(), taskId, task.getIssueNumber(),
                "对任务 #" + taskId + " 发表了评审留言",
                Map.of("commentId", comment.getId()));

        return CommonResult.success(new TaskCommentResult(
                comment.getId(),
                comment.getTaskId(),
                comment.getUserId(),
                user.getUsername(),
                user.getNickname(),
                comment.getContent(),
                comment.getCreatedAt()
        ));
    }

    /**
     * 建立任务实时 SSE 事件订阅流（历史补发 + 实时推送）。
     *
     * @param taskId       任务 ID
     * @param afterEventId 客户端已接收的最大事件 ID
     * @return SSE 发射器
     */
    @Override
    public SseEmitter subscribeEvents(Long taskId, long afterEventId) {
        MaintenanceTask task = requireTask(taskId);
        boolean terminal = TERMINAL_STATUSES.contains(task.getStatus());
        return eventBroadcaster.subscribe(taskId, afterEventId, terminal);
    }

    /**
     * 推送前基线合并预检与自动重验（Merge-and-Reverify）：
     * 同步最新远端基线并在任务隔离工作区执行三方合并；无新提交返回 {@code CLEAN}，无冲突自动合入后触发沙箱全量回归重验，
     * 存在代码冲突时立即中止回滚并抛出 {@code C0410}（附带冲突文件列表与最新基线 Commit）。
     *
     * @param operatorId 操作人 ID（仅限发起人或 ADMIN）
     * @param taskId     维护任务 ID
     * @return 合并预检与重验结果响应
     */
    @Override
    public CommonResult<MergeCheckResult> checkMerge(Long operatorId, Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, task);
        assertDeliverableCodeTask(task, true);
        CodeRepository repo = requireRepo(task.getRepoId());
        Path workspaceDir = requireTaskWorkspaceExists(task);

        // 先尝试同步镜像仓库（对 GITHUB 仓库拉取远端 origin，对 LOCAL_DEMO 返回当前镜像 HEAD）
        syncMirrorAndUpdateRepoHash(repo, task.getBaseBranch());

        GitRepoStorage.BaselineMergeOutcome outcome = gitRepoStorage.inspectAndTryMergeBaseline(
                repo.getId(), workspaceDir, task.getBaseBranch(), buildDefaultCommitMessage(task));

        if ("CONFLICT".equals(outcome.outcomeType())) {
            activityService.record(operatorId, "CHECK_MERGE_CONFLICT", repo.getId(), taskId, task.getIssueNumber(),
                    "任务 #" + taskId + " 推送前合并预检检测到 " + outcome.conflictFiles().size() + " 个冲突文件",
                    Map.of("conflictFiles", outcome.conflictFiles(), "latestBaseCommit", outcome.latestBaseCommit()));
            throw new HelixBaseException(
                    ResultEnum.MERGE_CONFLICT,
                    "检测到与最新远端基线存在 " + outcome.conflictFiles().size() + " 个文件合并冲突，可一键发起 AI 智能冲突消解任务或创建 Draft PR",
                    Map.of(
                            "conflictFiles", outcome.conflictFiles(),
                            "latestBaseCommit", outcome.latestBaseCommit(),
                            "baseBranch", task.getBaseBranch(),
                            "taskId", taskId
                    )
            );
        }

        if ("CLEAN".equals(outcome.outcomeType())) {
            activityService.record(operatorId, "CHECK_MERGE", repo.getId(), taskId, task.getIssueNumber(),
                    "任务 #" + taskId + " 基线合并预检通过（远端基线无新提交）",
                    Map.of("status", "CLEAN", "latestBaseCommit", outcome.latestBaseCommit()));
            return CommonResult.success(new MergeCheckResult(
                    taskId, "CLEAN", false, outcome.latestBaseCommit(), outcome.currentHeadCommit(),
                    false, false, null, List.of(),
                    "远端基线分支无新提交，可直接推送隔离分支并创建 Pull Request"));
        }

        // 基线已推进且无冲突合入：触发 Docker 沙箱全量回归重验（Merge-and-Reverify）
        VerificationReport reverifyReport = executeMergeReverification(task, workspaceDir);
        boolean passed = reverifyReport.allPassed();
        String status = passed ? "MERGED_AND_VERIFIED" : "MERGED_TEST_FAILED";
        String msg = passed
                ? "已自动合入最新基线并通过 Docker 沙箱全量回归重验，可安全推送建 PR"
                : "已自动合入最新基线，但组合后的沙箱全量回归测试未通过，任务已标记为需人工复核";

        activityService.record(operatorId, "CHECK_MERGE", repo.getId(), taskId, task.getIssueNumber(),
                "任务 #" + taskId + " 合入最新基线并完成沙箱重验（" + status + "）",
                Map.of("status", status, "testsRun", reverifyReport.testsRun(), "testsFailed", reverifyReport.testsFailed()));

        return CommonResult.success(new MergeCheckResult(
                taskId, status, true, outcome.latestBaseCommit(), outcome.currentHeadCommit(),
                true, passed, reverifyReport, List.of(), msg));
    }

    /**
     * 基于合并冲突创建 {@code CONFLICT_RESOLVE} 关联子任务（关联 {@code parent_task_id}），保留源任务隔离工作区与补丁，
     * 在新子任务工作区执行 {@code git merge --no-commit} 保留冲突标记并组装双边提交意图后启动完整多 Agent 流水线。
     *
     * @param operatorId 操作人 ID（仅限源任务发起人或 ADMIN）
     * @param taskId     源维护任务 ID
     * @param request    可选冲突消解参数（可指定模型预设）
     * @return 新建冲突消解子任务详情响应
     */
    @Override
    public CommonResult<TaskDetailResult> resolveConflict(Long operatorId, Long taskId, ResolveConflictRequest request) {
        MaintenanceTask sourceTask = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, sourceTask);
        assertDeliverableCodeTask(sourceTask, true);

        SysUser operator = requireUser(operatorId);
        quotaService.assertQuotaAvailable(operator);
        CodeRepository repo = requireRepo(sourceTask.getRepoId());
        Path sourceWorkspaceDir = requireTaskWorkspaceExists(sourceTask);

        // 先同步基础镜像获取最新基线，再基于镜像 + 源任务分支初始化双边冲突工作区
        syncMirrorAndUpdateRepoHash(repo, sourceTask.getBaseBranch());

        String preset = resolveModelPreset(
                request != null && request.modelPreset() != null && !request.modelPreset().isBlank()
                        ? request.modelPreset()
                        : sourceTask.getModelPreset());
        int defaultRounds = settingsService.getIntValue(SettingsServiceImpl.KEY_DEFAULT_MAX_REPAIR_ROUNDS, 3);
        String childTitle = "[冲突消解 #" + sourceTask.getId() + "] " + sourceTask.getTitle();
        if (childTitle.length() > 255) {
            childTitle = childTitle.substring(0, 255);
        }

        LocalDateTime now = LocalDateTime.now();
        MaintenanceTask childTask = new MaintenanceTask();
        childTask.setRepoId(repo.getId());
        childTask.setParentTaskId(sourceTask.getId());
        childTask.setTitle(childTitle);
        childTask.setTaskType(TaskTypeEnum.CONFLICT_RESOLVE.name());
        childTask.setDescription("正在初始化双边冲突上下文...");
        childTask.setIssueNumber(sourceTask.getIssueNumber());
        childTask.setIssueUrl(sourceTask.getIssueUrl());
        childTask.setBaseBranch(sourceTask.getBaseBranch());
        childTask.setTaskBranch("agent/conflict-pending");
        childTask.setWorkspaceRelPath("task-conflict-pending");
        childTask.setModelPreset(preset);
        // 冲突消解涉及双边业务取舍，强制开启修改前人工确认（且 RiskGateEvaluator 亦默认判 HIGH）
        childTask.setRequireApproval(true);
        childTask.setMaxRepairRounds(defaultRounds);
        childTask.setCurrentRound(0);
        childTask.setStatus(TaskStatusEnum.CREATED.name());
        childTask.setTotalPromptTokens(0L);
        childTask.setTotalCompletionTokens(0L);
        childTask.setTotalTokens(0L);
        childTask.setLlmCallCount(0);
        childTask.setDurationMs(0L);
        childTask.setCreatedBy(operator.getId());
        childTask.setCreatedAt(now);
        childTask.setUpdatedAt(now);
        taskMapper.insert(childTask);

        String childBranch = (sourceTask.getIssueNumber() != null)
                ? String.format("agent/issue-%d-conflict-task-%d", sourceTask.getIssueNumber(), childTask.getId())
                : String.format("agent/conflict-task-%d", childTask.getId());
        String childWorkspaceRel = "task-" + childTask.getId();

        GitRepoStorage.ConflictWorkspaceInitResult initResult;
        try {
            initResult = gitRepoStorage.createConflictResolveWorkspace(
                    repo.getId(),
                    Path.of(repo.getLocalBasePath()),
                    sourceWorkspaceDir,
                    sourceTask.getBaseBranch(),
                    childBranch,
                    childWorkspaceRel,
                    buildDefaultCommitMessage(sourceTask));
        } catch (RuntimeException ex) {
            // 若实际无冲突或初始化失败，补偿清理预插的子任务主表记录，避免残留无效任务
            taskMapper.deleteById(childTask.getId());
            throw ex;
        }

        String oursDiff = gitRepoStorage.computeTaskNetDiff(sourceWorkspaceDir, sourceTask.getBaseBranch());
        if ((oursDiff == null || oursDiff.isBlank()) && sourceTask.getFinalDiff() != null) {
            oursDiff = sourceTask.getFinalDiff();
        }
        String bilateralDesc = assembleBilateralConflictDescription(sourceTask, initResult, oursDiff);

        childTask.setTaskBranch(childBranch);
        childTask.setWorkspaceRelPath(childWorkspaceRel);
        childTask.setDescription(bilateralDesc);
        childTask.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(childTask);

        eventBroadcaster.publish(childTask.getId(), "STATE_CHANGED", Map.of(
                "taskId", childTask.getId(),
                "status", TaskStatusEnum.CREATED.name(),
                "parentTaskId", sourceTask.getId(),
                "taskBranch", childBranch,
                "conflictFiles", initResult.conflictFiles(),
                "message", "已创建 AI 冲突消解子任务并保留冲突标记，涉及 " + initResult.conflictFiles().size() + " 个冲突文件"
        ));

        activityService.record(operatorId, "RESOLVE_CONFLICT", repo.getId(), childTask.getId(), sourceTask.getIssueNumber(),
                "针对源任务 #" + sourceTask.getId() + " 发起 AI 智能冲突消解子任务 #" + childTask.getId(),
                Map.of("parentTaskId", sourceTask.getId(), "conflictFiles", initResult.conflictFiles()));

        taskOrchestrator.submitNewTask(childTask.getId());
        return CommonResult.success(toDetail(childTask, repo));
    }

    /**
     * 校验权限与凭证，执行冲突/残留标记防线与基线预检，推送隔离分支并调用平台 API 创建 Pull Request。
     *
     * @param operatorId 操作人 ID（仅限任务发起人或 ADMIN）
     * @param taskId     维护任务 ID
     * @param request    可选建 PR 请求参数
     * @return 创建成功的 Pull Request 元数据响应
     */
    @Override
    public CommonResult<CreatePrResult> createPullRequest(Long operatorId, Long taskId, CreatePrRequest request) {
        MaintenanceTask task = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, task);

        boolean allowConflictDraft = request != null && Boolean.TRUE.equals(request.allowConflictDraft());
        boolean draft = allowConflictDraft || (request != null && Boolean.TRUE.equals(request.draft()));
        assertDeliverableCodeTask(task, draft);

        if (task.getPrUrl() != null && !task.getPrUrl().isBlank()) {
            throw new HelixBaseException(ResultEnum.CONFLICT, "该任务已创建 Pull Request：" + task.getPrUrl());
        }

        CodeRepository repo = requireRepo(task.getRepoId());
        if (RepoPlatformEnum.LOCAL_DEMO.name().equalsIgnoreCase(repo.getPlatformType())) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                    "内置离线演示靶场不支持远端推送建 PR，请使用『下载 .patch 补丁』或『复制标准 PR Markdown』兜底交付");
        }
        String pat = settingsService.getEffectiveGithubPat();
        if (pat == null || pat.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                    "未配置具备写权限的 GitHub PAT，请联系管理员在系统设置中配置，或使用『下载 .patch 补丁』兜底交付");
        }

        Path workspaceDir = requireTaskWorkspaceExists(task);
        List<String> residualMarkers = gitRepoStorage.findResidualConflictMarkerFiles(workspaceDir);
        if (!residualMarkers.isEmpty()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                    "工作区存在未清除的 Git 冲突标记，禁止推送：" + String.join(", ", residualMarkers));
        }

        PrMarkdownResult markdown = buildPrMarkdownResult(task, repo);
        String commitMessage = (request != null && request.commitMessage() != null && !request.commitMessage().isBlank())
                ? request.commitMessage().trim()
                : markdown.suggestedCommitMessage();
        String prTitle = (request != null && request.title() != null && !request.title().isBlank())
                ? request.title().trim()
                : markdown.suggestedTitle();

        String commitHash = gitRepoStorage.commitTaskWorkingChangesIfNeeded(workspaceDir, commitMessage);

        // 非冲突草稿模式：推送前必须确认与最新远端基线兼容，若基线推进则先合并并完成沙箱回归重验
        if (!allowConflictDraft) {
            syncMirrorAndUpdateRepoHash(repo, task.getBaseBranch());
            GitRepoStorage.BaselineMergeOutcome mergeOutcome = gitRepoStorage.inspectAndTryMergeBaseline(
                    repo.getId(), workspaceDir, task.getBaseBranch(), commitMessage);
            if ("CONFLICT".equals(mergeOutcome.outcomeType())) {
                throw new HelixBaseException(
                        ResultEnum.MERGE_CONFLICT,
                        "推送前检测到与最新远端基线存在合并冲突，请先发起 AI 智能冲突消解或选择 allowConflictDraft=true 创建草稿 PR",
                        Map.of(
                                "conflictFiles", mergeOutcome.conflictFiles(),
                                "latestBaseCommit", mergeOutcome.latestBaseCommit(),
                                "baseBranch", task.getBaseBranch(),
                                "taskId", taskId
                        )
                );
            }
            commitHash = mergeOutcome.currentHeadCommit();
            if ("MERGED_CLEANLY".equals(mergeOutcome.outcomeType())) {
                VerificationReport reverify = executeMergeReverification(task, workspaceDir);
                if (!reverify.allPassed()) {
                    throw new HelixBaseException(ResultEnum.FAILURE,
                            "合入最新基线后沙箱全量回归测试未通过，已自动中止推送与创建 PR");
                }
            }
        }

        // 推送隔离任务分支至远端（严禁直推主分支）
        gitRepoStorage.pushTaskBranch(workspaceDir, repo.getRepoUrl(), task.getTaskBranch(), pat);

        // 调用 GitHub API 创建正式或 Draft Pull Request
        GitHubPullRequestClient.CreatedPullRequest createdPr = gitHubPullRequestClient.createPullRequest(
                repo, pat, prTitle, task.getTaskBranch(), task.getBaseBranch(), markdown.markdownBody(), draft);

        task.setPrUrl(createdPr.prUrl());
        task.setPrNumber(createdPr.prNumber());
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);

        activityService.record(operatorId, "CREATE_PR", repo.getId(), taskId, task.getIssueNumber(),
                "为任务 #" + taskId + " 推送分支 " + task.getTaskBranch() + " 并创建 "
                        + (draft ? "Draft PR #" : "PR #") + createdPr.prNumber(),
                Map.of("prNumber", createdPr.prNumber(), "prUrl", createdPr.prUrl(), "draft", draft));

        return CommonResult.success(new CreatePrResult(
                taskId, task.getTaskBranch(), task.getBaseBranch(), commitHash,
                createdPr.prUrl(), createdPr.prNumber(), draft));
    }

    /**
     * 导出任务的标准 Unified {@code .patch} 补丁文件字节流（供离线靶场或无远端写权限时兜底交付）。
     *
     * @param operatorId 操作人 ID（仅限任务发起人或 ADMIN）
     * @param taskId     维护任务 ID
     * @return {@code application/octet-stream} 补丁下载响应
     */
    @Override
    public ResponseEntity<byte[]> exportPatch(Long operatorId, Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        assertTaskOperatorPermission(operatorId, task);

        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        String diff = Files.isDirectory(workspaceDir)
                ? gitRepoStorage.computeTaskNetDiff(workspaceDir, task.getBaseBranch())
                : "";
        if ((diff == null || diff.isBlank()) && task.getFinalDiff() != null) {
            diff = task.getFinalDiff();
        }
        if (diff == null || diff.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "当前任务无可导出的代码变更补丁");
        }

        activityService.record(operatorId, "EXPORT_PATCH", task.getRepoId(), taskId, task.getIssueNumber(),
                "导出任务 #" + taskId + " 的 .patch 补丁文件", Map.of("bytes", diff.getBytes(StandardCharsets.UTF_8).length));

        byte[] bytes = diff.getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"helix-task-" + taskId + ".patch\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(bytes);
    }

    /**
     * 生成与自动建 PR 同款的标准 Pull Request Markdown 描述文本及建议 Conventional Commit 文案。
     *
     * @param taskId 维护任务 ID
     * @return PR Markdown 交付文案响应
     */
    @Override
    public CommonResult<PrMarkdownResult> getPrMarkdown(Long taskId) {
        MaintenanceTask task = requireTask(taskId);
        CodeRepository repo = repoMapper.selectById(task.getRepoId());
        return CommonResult.success(buildPrMarkdownResult(task, repo));
    }

    /**
     * 落库任务主表、切出独立隔离工作区与任务分支、发布 {@code CREATED} 初始事件并提交异步状态机执行。
     *
     * @param creator         任务发起人实体
     * @param repo            目标代码仓库实体
     * @param parentTaskId    可选父任务 ID
     * @param title           任务标题
     * @param taskType        任务类型枚举
     * @param description     任务详细描述
     * @param issueNumber     关联 Issue 编号
     * @param issueUrl        关联 Issue 链接
     * @param presetOverride  可选模型预设覆盖
     * @param requireApproval 是否强制审批
     * @param roundsOverride  可选最大修复轮次覆盖
     * @return 已落库并提交执行的任务实体
     */
    private MaintenanceTask createAndLaunchTask(SysUser creator,
                                                CodeRepository repo,
                                                Long parentTaskId,
                                                String title,
                                                TaskTypeEnum taskType,
                                                String description,
                                                Integer issueNumber,
                                                String issueUrl,
                                                String presetOverride,
                                                boolean requireApproval,
                                                Integer roundsOverride) {
        String preset = resolveModelPreset(presetOverride);
        int defaultRounds = settingsService.getIntValue(SettingsServiceImpl.KEY_DEFAULT_MAX_REPAIR_ROUNDS, 3);
        int maxRounds = roundsOverride != null ? Math.min(Math.max(roundsOverride, 0), 6) : defaultRounds;
        LocalDateTime now = LocalDateTime.now();

        MaintenanceTask task = new MaintenanceTask();
        task.setRepoId(repo.getId());
        task.setParentTaskId(parentTaskId);
        task.setTitle(title);
        task.setTaskType(taskType.name());
        task.setDescription(description);
        task.setIssueNumber(issueNumber);
        task.setIssueUrl(issueUrl);
        task.setBaseBranch(repo.getDefaultBranch());
        task.setTaskBranch("agent/pending");
        task.setWorkspaceRelPath("task-pending");
        task.setModelPreset(preset);
        task.setRequireApproval(requireApproval);
        task.setMaxRepairRounds(maxRounds);
        task.setCurrentRound(0);
        task.setStatus(TaskStatusEnum.CREATED.name());
        task.setTotalPromptTokens(0L);
        task.setTotalCompletionTokens(0L);
        task.setTotalTokens(0L);
        task.setLlmCallCount(0);
        task.setDurationMs(0L);
        task.setCreatedBy(creator.getId());
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);

        String branch = (issueNumber != null)
                ? String.format("agent/issue-%d-task-%d", issueNumber, task.getId())
                : String.format("agent/task-%d", task.getId());
        String workspaceRel = "task-" + task.getId();
        task.setTaskBranch(branch);
        task.setWorkspaceRelPath(workspaceRel);
        taskMapper.updateById(task);

        // 在 @RepoLock(READ) 读锁保护下从仓库基础镜像克隆独立任务工作副本并切出隔离分支
        try {
            gitRepoStorage.createTaskWorkspace(
                    repo.getId(),
                    Path.of(repo.getLocalBasePath()),
                    repo.getDefaultBranch(),
                    branch,
                    workspaceRel);
        } catch (RuntimeException ex) {
            task.setStatus(TaskStatusEnum.FAILED.name());
            task.setErrorMessage("初始化任务隔离工作区失败：" + ex.getMessage());
            task.setFinishedAt(LocalDateTime.now());
            taskMapper.updateById(task);
            throw ex;
        }

        eventBroadcaster.publish(task.getId(), "STATE_CHANGED", Map.of(
                "taskId", task.getId(),
                "status", TaskStatusEnum.CREATED.name(),
                "taskBranch", branch,
                "message", "任务创建完成并已切出隔离分支 " + branch
        ));

        taskOrchestrator.submitNewTask(task.getId());
        return task;
    }

    /**
     * 将 Issue 标题、标签、正文与关键评论拼装为结构化任务描述。
     *
     * @param issue 缓存的 Issue 实体
     * @return 拼装后的任务描述正文
     */
    private String assembleIssueDescription(RepoIssue issue) {
        StringBuilder sb = new StringBuilder();
        sb.append("Issue #").append(issue.getIssueNumber()).append(": ").append(issue.getTitle()).append("\n");
        List<String> labels = parseStringList(issue.getLabelsJson());
        if (!labels.isEmpty()) {
            sb.append("标签: ").append(String.join(", ", labels)).append("\n");
        }
        sb.append("\n## 问题描述\n")
                .append(issue.getBody() != null ? issue.getBody() : "（无详细正文）")
                .append("\n");
        if (issue.getCommentsJson() != null && !issue.getCommentsJson().isBlank()) {
            try {
                List<IssueCommentResult> comments = JsonUtils.fromJson(
                        issue.getCommentsJson(), new TypeReference<List<IssueCommentResult>>() {
                        });
                if (comments != null && !comments.isEmpty()) {
                    sb.append("\n## 关键讨论评论\n");
                    for (IssueCommentResult c : comments) {
                        sb.append("- @").append(c.author()).append(": ").append(c.body()).append("\n");
                    }
                }
            } catch (Exception ignored) {
                // 评论 JSON 异常时忽略不影响主描述
            }
        }
        return sb.toString();
    }

    /**
     * 校验当前操作人是否具备任务写操作权限（仅限任务发起人本人或 ADMIN）。
     *
     * @param operatorId 操作人 ID
     * @param task       目标任务实体
     */
    private void assertTaskOperatorPermission(Long operatorId, MaintenanceTask task) {
        SysUser operator = requireUser(operatorId);
        if (!operator.isAdmin() && !operatorId.equals(task.getCreatedBy())) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "仅任务发起人或管理员可执行该操作");
        }
    }

    /**
     * 解析并校验任务类型枚举。
     *
     * @param raw          原始请求字符串
     * @param defaultValue 留空时的缺省类型
     * @return 合法任务类型枚举
     */
    private TaskTypeEnum resolveTaskType(String raw, TaskTypeEnum defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            return TaskTypeEnum.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "不支持的任务类型: " + raw);
        }
    }

    /**
     * 解析模型档位预设（PRO / FLASH），未传时回退至系统全局默认配置。
     *
     * @param presetOverride 可选预设覆盖
     * @return 规范化后的模型预设名称
     */
    private String resolveModelPreset(String presetOverride) {
        String candidate = (presetOverride != null && !presetOverride.isBlank())
                ? presetOverride.trim().toUpperCase(Locale.ROOT)
                : settingsService.getStringValue(SettingsServiceImpl.KEY_DEFAULT_MODEL_PRESET, ModelRouter.PRESET_PRO);
        if (ModelRouter.PRESET_FLASH.equalsIgnoreCase(candidate) || "FAST".equalsIgnoreCase(candidate)) {
            return ModelRouter.PRESET_FLASH;
        }
        return ModelRouter.PRESET_PRO;
    }

    /**
     * 将任务实体转换为完整详情视图对象。
     *
     * @param task 维护任务实体
     * @param repo 关联代码仓库实体
     * @return 任务详情视图
     */
    private TaskDetailResult toDetail(MaintenanceTask task, CodeRepository repo) {
        SysUser creator = userMapper.selectById(task.getCreatedBy());
        SysUser approver = task.getApprovedBy() != null ? userMapper.selectById(task.getApprovedBy()) : null;
        return new TaskDetailResult(
                task.getId(),
                task.getRepoId(),
                repo != null ? repo.getName() : "",
                task.getParentTaskId(),
                task.getTitle(),
                task.getTaskType(),
                task.getDescription(),
                task.getIssueNumber(),
                task.getIssueUrl(),
                task.getBaseBranch(),
                task.getTaskBranch(),
                task.getModelPreset(),
                Boolean.TRUE.equals(task.getRequireApproval()),
                task.getMaxRepairRounds() != null ? task.getMaxRepairRounds() : 3,
                task.getCurrentRound() != null ? task.getCurrentRound() : 0,
                task.getStatus(),
                task.getRiskLevel(),
                parseStringList(task.getRiskWarningsJson()),
                safeFromJson(task.getDiagnosisJson(), DiagnosisReport.class),
                safeFromJson(task.getFixPlanJson(), FixPlan.class),
                safeFromJson(task.getReviewJson(), CodeReviewReport.class),
                task.getPrUrl(),
                task.getPrNumber(),
                task.getErrorMessage(),
                task.getTotalPromptTokens() != null ? task.getTotalPromptTokens() : 0L,
                task.getTotalCompletionTokens() != null ? task.getTotalCompletionTokens() : 0L,
                task.getTotalTokens() != null ? task.getTotalTokens() : 0L,
                task.getLlmCallCount() != null ? task.getLlmCallCount() : 0,
                task.getDurationMs() != null ? task.getDurationMs() : 0L,
                task.getCreatedBy(),
                creator != null ? creator.getNickname() : "",
                task.getApprovedBy(),
                approver != null ? approver.getNickname() : null,
                task.getApprovalComment(),
                task.getApprovedAt(),
                task.getCreatedAt(),
                task.getStartedAt(),
                task.getFinishedAt()
        );
    }

    /**
     * 校验并返回用户实体。
     *
     * @param userId 用户 ID
     * @return 用户实体
     */
    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "用户不存在: " + userId);
        }
        return user;
    }

    /**
     * 校验并返回仓库实体。
     *
     * @param repoId 仓库 ID
     * @return 仓库实体
     */
    private CodeRepository requireRepo(Long repoId) {
        CodeRepository repo = repoMapper.selectById(repoId);
        if (repo == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "代码仓库不存在: " + repoId);
        }
        return repo;
    }

    /**
     * 校验并返回任务实体。
     *
     * @param taskId 任务 ID
     * @return 任务实体
     */
    private MaintenanceTask requireTask(Long taskId) {
        MaintenanceTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "维护任务不存在: " + taskId);
        }
        return task;
    }

    /**
     * 安全反序列化 JSON 数组为字符串列表。
     *
     * @param json JSON 文本
     * @return 字符串列表
     */
    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = JsonUtils.fromJson(json, new TypeReference<List<String>>() {
            });
            return list != null ? list : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }

    /**
     * 安全反序列化 JSON 为目标契约类型（解析失败返回 null 不阻断查询接口）。
     *
     * @param json  JSON 文本
     * @param clazz 目标类型
     * @param <T>   泛型参数
     * @return 解析结果或 null
     */
    private <T> T safeFromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonUtils.fromJson(json, clazz);
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 校验目标任务是否为具备代码变更的可交付任务（排除 {@code DIAGNOSE_ONLY} 及未终结的运行中任务）。
     *
     * @param task                维护任务实体
     * @param allowHumanReviewSt  是否允许处于 {@code NEED_HUMAN_REVIEW} 状态的任务执行操作
     */
    private void assertDeliverableCodeTask(MaintenanceTask task, boolean allowHumanReviewSt) {
        if (TaskTypeEnum.DIAGNOSE_ONLY.name().equals(task.getTaskType())) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "仅根因定位任务（DIAGNOSE_ONLY）不含代码修改，不支持合并预检或建 PR");
        }
        boolean completed = TaskStatusEnum.COMPLETED.name().equals(task.getStatus());
        boolean humanReview = allowHumanReviewSt && TaskStatusEnum.NEED_HUMAN_REVIEW.name().equals(task.getStatus());
        if (!completed && !humanReview) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                    "当前任务状态（" + task.getStatus() + "）不允许执行此交付操作，请待任务完成后重试");
        }
    }

    /**
     * 校验并返回任务隔离工作区目录路径，若工作区已被清理不存在则抛出 {@code NOT_FOUND}。
     *
     * @param task 维护任务实体
     * @return 存在的隔离工作区目录路径
     */
    private Path requireTaskWorkspaceExists(MaintenanceTask task) {
        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        if (!Files.isDirectory(workspaceDir)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "任务隔离工作区不存在或已被回收: " + task.getWorkspaceRelPath());
        }
        return workspaceDir;
    }

    /**
     * 同步仓库基础镜像至最新远端基线（对无 origin 的离线靶场直接读取镜像 HEAD），并在基线推进时更新仓库表 {@code lastCommitHash}。
     *
     * @param repo       代码仓库实体
     * @param baseBranch 目标基线分支名
     */
    private void syncMirrorAndUpdateRepoHash(CodeRepository repo, String baseBranch) {
        String latestHash = gitRepoStorage.syncRemoteMirror(
                repo.getId(),
                Path.of(repo.getLocalBasePath()),
                baseBranch,
                settingsService.getEffectiveGithubPat());
        if (latestHash != null && !latestHash.isBlank() && !latestHash.equals(repo.getLastCommitHash())) {
            repo.setLastCommitHash(latestHash);
            repo.setUpdatedAt(LocalDateTime.now());
            repoMapper.updateById(repo);
        }
    }

    /**
     * 合入最新远端基线后执行 Docker 沙箱全量回归重验（Merge-and-Reverify），更新任务净 Diff 并持久化重验快照。
     *
     * @param task         维护任务实体
     * @param workspaceDir 任务工作区根目录
     * @return 沙箱全量回归验证报告
     */
    private VerificationReport executeMergeReverification(MaintenanceTask task, Path workspaceDir) {
        VerificationReport report = taskOrchestrator.getEffectiveSandboxExecutor()
                .runVerification(task.getId(), task.getWorkspaceRelPath(), workspaceDir, null);

        String netDiff = gitRepoStorage.computeTaskNetDiff(workspaceDir, task.getBaseBranch());
        List<String> netFiles = gitRepoStorage.listTaskNetChangedFiles(workspaceDir, task.getBaseBranch());
        int nextRound = (task.getCurrentRound() != null ? task.getCurrentRound() : 0) + 1;

        TaskPatchSnapshot snapshot = new TaskPatchSnapshot();
        snapshot.setTaskId(task.getId());
        snapshot.setRoundNo(nextRound);
        snapshot.setDiffContent(netDiff);
        snapshot.setChangedFilesJson(JsonUtils.toJsonSafe(netFiles));
        snapshot.setCompilePassed(report.compilePassed());
        snapshot.setTestsRun(report.testsRun());
        snapshot.setTestsPassed(report.testsPassed());
        snapshot.setTestsFailed(report.testsFailed());
        snapshot.setTestReportJson(JsonUtils.toJsonSafe(report));
        snapshot.setSandboxLogTail(report.logTail());
        snapshot.setCreatedAt(LocalDateTime.now());
        snapshotMapper.insert(snapshot);

        task.setCurrentRound(nextRound);
        task.setFinalDiff(netDiff);
        if (!report.allPassed()) {
            task.setStatus(TaskStatusEnum.NEED_HUMAN_REVIEW.name());
            task.setErrorMessage("合入最新基线后沙箱全量回归测试未通过（失败用例数：" + report.testsFailed() + "），请人工复核");
        }
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.updateById(task);
        return report;
    }

    /**
     * 组装 {@code CONFLICT_RESOLVE} 冲突消解子任务的双边意图任务描述（含冲突文件、己方源任务意图与 Diff、远端基线领先提交意图及消解红线）。
     *
     * @param sourceTask 源维护任务实体
     * @param initResult 冲突工作区初始化结果
     * @param oursDiff   己方源任务净 Unified Diff
     * @return 结构化双边意图任务描述文本
     */
    private String assembleBilateralConflictDescription(MaintenanceTask sourceTask,
                                                        GitRepoStorage.ConflictWorkspaceInitResult initResult,
                                                        String oursDiff) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 1. 多分支合并冲突概览\n")
                .append("- 源任务 ID：#").append(sourceTask.getId()).append("（").append(sourceTask.getTitle()).append("）\n")
                .append("- 目标基线分支：`origin/").append(sourceTask.getBaseBranch()).append("`（最新提交 `")
                .append(abbreviateSha(initResult.latestBaseCommit())).append("`）\n")
                .append("- 冲突文件清单（已在工作区保留标准冲突标记 `<<<<<<<` / `=======` / `>>>>>>>`）：\n");
        for (String file : initResult.conflictFiles()) {
            sb.append("  - `").append(file).append("`\n");
        }

        sb.append("\n## 2. 己方源任务修改意图（HEAD / Ours）\n")
                .append(sourceTask.getDescription() != null ? sourceTask.getDescription().trim() : "").append("\n");
        if (oursDiff != null && !oursDiff.isBlank()) {
            String trimmedOurs = oursDiff.length() > MAX_CONFLICT_OURS_DIFF_CHARS
                    ? oursDiff.substring(0, MAX_CONFLICT_OURS_DIFF_CHARS) + "\n...[truncated]"
                    : oursDiff;
            sb.append("\n### 己方已验证补丁摘要\n```diff\n").append(trimmedOurs).append("\n```\n");
        }

        sb.append("\n## 3. 远端基线领先提交意图（origin/").append(sourceTask.getBaseBranch()).append(" / Theirs）\n")
                .append(initResult.upstreamCommitsContext()).append("\n");

        sb.append("\n## 4. 智能冲突消解硬性要求\n")
                .append("1. 必须同时保留己方修复/功能意图与远端基线队友提交的业务逻辑，严禁粗暴覆盖丢弃任一方有效代码；\n")
                .append("2. 使用 `read_file` 与 `replace_code` 彻底消除全部冲突文件中的 `<<<<<<<` / `=======` / `>>>>>>>` 标记；\n")
                .append("3. 必须通过 JavaParser 语法快检及 Docker 沙箱双边全量回归单测（`mvn -o test`）。\n");
        return sb.toString();
    }

    /**
     * 依据任务类型与标题生成符合 Conventional Commits 规范的默认 Git 提交说明。
     *
     * @param task 维护任务实体
     * @return Conventional Commits 提交说明
     */
    private String buildDefaultCommitMessage(MaintenanceTask task) {
        String prefix;
        if (TaskTypeEnum.TEST_GEN.name().equals(task.getTaskType())) {
            prefix = "test";
        } else if (TaskTypeEnum.CONFLICT_RESOLVE.name().equals(task.getTaskType())) {
            prefix = "fix(conflict)";
        } else {
            prefix = "fix";
        }
        String cleanTitle = task.getTitle() != null ? task.getTitle().replaceAll("\\s+", " ").trim() : "resolve maintenance task";
        if (cleanTitle.length() > 72) {
            cleanTitle = cleanTitle.substring(0, 72);
        }
        String issueSuffix = task.getIssueNumber() != null ? " (#" + task.getIssueNumber() + ")" : " (task #" + task.getId() + ")";
        return prefix + ": " + cleanTitle + issueSuffix;
    }

    /**
     * 组装标准排版的 Pull Request 标题、提交说明与 Markdown 正文（供 {@code create-pr} 与 {@code pr-markdown} 共用）。
     *
     * @param task 维护任务实体
     * @param repo 关联代码仓库实体（可为 null）
     * @return 标准 PR 交付文案视图
     */
    private PrMarkdownResult buildPrMarkdownResult(MaintenanceTask task, CodeRepository repo) {
        String suggestedCommit = buildDefaultCommitMessage(task);
        String suggestedTitle = task.getIssueNumber() != null
                ? String.format("[Helix] %s (#%d)", task.getTitle(), task.getIssueNumber())
                : String.format("[Helix] %s", task.getTitle());

        DiagnosisReport diagnosis = safeFromJson(task.getDiagnosisJson(), DiagnosisReport.class);
        FixPlan fixPlan = safeFromJson(task.getFixPlanJson(), FixPlan.class);
        CodeReviewReport review = safeFromJson(task.getReviewJson(), CodeReviewReport.class);

        TaskPatchSnapshot latestSnapshot = snapshotMapper.selectOne(new LambdaQueryWrapper<TaskPatchSnapshot>()
                .eq(TaskPatchSnapshot::getTaskId, task.getId())
                .orderByDesc(TaskPatchSnapshot::getRoundNo)
                .orderByDesc(TaskPatchSnapshot::getId)
                .last("LIMIT 1"));

        Path workspaceDir = gitRepoStorage.resolveTaskWorkspaceDir(task.getWorkspaceRelPath());
        List<String> changedFiles = Files.isDirectory(workspaceDir)
                ? gitRepoStorage.listTaskNetChangedFiles(workspaceDir, task.getBaseBranch())
                : (latestSnapshot != null ? parseStringList(latestSnapshot.getChangedFilesJson()) : List.of());

        String actualModel = ModelRouter.PRESET_FLASH.equalsIgnoreCase(task.getModelPreset())
                ? helixProperties.getLlm().getModelFlash()
                : helixProperties.getLlm().getModelPro();

        StringBuilder md = new StringBuilder();
        md.append("## 变更概述\n");
        if (task.getIssueNumber() != null) {
            md.append("Fixes #").append(task.getIssueNumber()).append("\n\n");
        }
        if (task.getParentTaskId() != null) {
            md.append("> 本 PR 由多分支合并冲突智能消解任务生成（关联源任务 `#")
                    .append(task.getParentTaskId()).append("`）。\n\n");
        }
        md.append(fixPlan != null && fixPlan.summary() != null && !fixPlan.summary().isBlank()
                ? fixPlan.summary() : task.getTitle()).append("\n\n");

        // 根因诊断与源码行号证据
        md.append("## 根因分析与代码证据\n");
        if (diagnosis != null && diagnosis.rootCauses() != null && !diagnosis.rootCauses().isEmpty()) {
            for (String cause : diagnosis.rootCauses()) {
                md.append("- ").append(cause).append("\n");
            }
            if (diagnosis.evidences() != null && !diagnosis.evidences().isEmpty()) {
                md.append("\n**源码定位证据：**\n");
                for (DiagnosisReport.CodeEvidence ev : diagnosis.evidences()) {
                    md.append("- `").append(ev.filePath()).append(":")
                            .append(ev.startLine()).append("-").append(ev.endLine())
                            .append("` — ").append(ev.reason()).append("\n");
                }
            }
        } else {
            md.append("- 详见 Helix 诊断轨迹记录。\n");
        }

        // 变更文件清单
        md.append("\n## 变更文件清单\n");
        if (!changedFiles.isEmpty()) {
            for (String file : changedFiles) {
                md.append("- `").append(file).append("`\n");
            }
        } else {
            md.append("- （无已检测到变更文件）\n");
        }

        // Docker 沙箱单测统计
        md.append("\n## Docker 无网沙箱验证结果\n");
        if (latestSnapshot != null) {
            md.append("- 编译校验：").append(Boolean.TRUE.equals(latestSnapshot.getCompilePassed()) ? "[PASS] 通过" : "[FAIL] 失败").append("\n")
                    .append("- 单测统计：共运行 **").append(latestSnapshot.getTestsRun() != null ? latestSnapshot.getTestsRun() : 0)
                    .append("** 项，通过 **").append(latestSnapshot.getTestsPassed() != null ? latestSnapshot.getTestsPassed() : 0)
                    .append("** 项，失败 **").append(latestSnapshot.getTestsFailed() != null ? latestSnapshot.getTestsFailed() : 0)
                    .append("** 项（总迭代轮次：").append(task.getCurrentRound() != null ? task.getCurrentRound() : 1).append("）\n");
        } else {
            md.append("- 尚未产生沙箱测试快照。\n");
        }

        // 独立代码审查摘要
        md.append("\n## 独立代码审查摘要\n");
        if (review != null) {
            md.append("- 审查评级：`").append(review.overallRating()).append("`（建议合并：")
                    .append(review.recommendMerge() ? "是" : "否").append("）\n")
                    .append("- 审查结论：").append(review.summary()).append("\n");
            if (review.testCoverageAssessment() != null && !review.testCoverageAssessment().isBlank()) {
                md.append("- 测试覆盖评估：").append(review.testCoverageAssessment()).append("\n");
            }
            if (review.cochangeOmissionWarnings() != null && !review.cochangeOmissionWarnings().isEmpty()) {
                md.append("- Git 共变提示：").append(String.join("；", review.cochangeOmissionWarnings())).append("\n");
            }
        } else {
            md.append("- 暂无独立代码审查结论。\n");
        }

        // AI 溯源审计尾注
        md.append("\n---\n")
                .append("### AI 协作溯源（Helix Platform）\n")
                .append("- 仓库：`").append(repo != null ? repo.getName() : task.getRepoId()).append("` | 分支：`")
                .append(task.getTaskBranch()).append("` -> `").append(task.getBaseBranch()).append("`\n")
                .append("- 推理模型：`").append(actualModel).append("`（预设 `").append(task.getModelPreset()).append("`）\n")
                .append("- 累计调用：").append(task.getLlmCallCount() != null ? task.getLlmCallCount() : 0)
                .append(" 次 | Token 消耗：").append(task.getTotalTokens() != null ? task.getTotalTokens() : 0L).append("\n")
                .append("- 执行轨迹溯源：`Helix Task #").append(task.getId())
                .append("`（Trace API: `/api/tasks/").append(task.getId()).append("/traces`）\n");

        return new PrMarkdownResult(
                task.getId(),
                suggestedTitle,
                suggestedCommit,
                task.getTaskBranch(),
                task.getBaseBranch(),
                md.toString());
    }

    /**
     * 截取 Git SHA-1 哈希前 8 位短哈希用于人类可读展示。
     *
     * @param sha 完整 SHA-1 字符串
     * @return 8 位短哈希（为空时返回空串）
     */
    private String abbreviateSha(String sha) {
        if (sha == null || sha.isBlank()) {
            return "";
        }
        return sha.length() > 8 ? sha.substring(0, 8) : sha;
    }
}
