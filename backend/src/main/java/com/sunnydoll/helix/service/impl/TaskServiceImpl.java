package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.agent.TaskOrchestrator;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.*;
import com.sunnydoll.helix.pojo.domain.contract.CodeReviewReport;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.contract.FixPlan;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.pojo.domain.po.*;
import com.sunnydoll.helix.pojo.model.request.task.ConfirmTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskCommentRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.RunIssueTaskRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueCommentResult;
import com.sunnydoll.helix.pojo.model.result.task.*;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.service.*;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.type.TypeReference;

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
        String diff = gitRepoStorage.computeWorkingDiff(workspaceDir);
        List<String> files = gitRepoStorage.listChangedFiles(workspaceDir);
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
}
