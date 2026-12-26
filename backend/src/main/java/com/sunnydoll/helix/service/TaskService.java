package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.task.ConfirmTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreatePrRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskCommentRequest;
import com.sunnydoll.helix.pojo.model.request.task.CreateTaskRequest;
import com.sunnydoll.helix.pojo.model.request.task.ResolveConflictRequest;
import com.sunnydoll.helix.pojo.model.request.task.RunIssueTaskRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.task.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 维护任务全生命周期管理、协作评审留言与 SSE 实时事件流服务接口。
 */
public interface TaskService {

    /**
     * 手动发起一条维护任务（校验每日 Token 额度、创建隔离工作区并提交异步状态机）。
     *
     * @param userId  当前登录用户 ID
     * @param request 发起任务请求体
     * @return 新建任务详情视图响应
     */
    CommonResult<TaskDetailResult> createTask(Long userId, CreateTaskRequest request);

    /**
     * 基于仓库 Issue 一键发起维护任务（含每日额度校验与同 Issue 运行中防撞车拦截 {@code C0409}）。
     *
     * @param userId      当前登录用户 ID
     * @param repoId      仓库 ID
     * @param issueNumber Issue 编号
     * @param request     可选发起参数（可为 null 使用默认 AUTO_REPAIR）
     * @return 新建任务详情视图响应
     */
    CommonResult<TaskDetailResult> runIssueTask(Long userId,
                                                Long repoId,
                                                Integer issueNumber,
                                                RunIssueTaskRequest request);

    /**
     * 按仓库、发起人或状态筛选查询全员维护任务列表。
     *
     * @param repoId    可选仓库 ID
     * @param createdBy 可选发起人用户 ID
     * @param status    可选任务状态
     * @return 任务摘要列表响应
     */
    CommonResult<List<TaskSummaryResult>> listTasks(Long repoId, Long createdBy, String status);

    /**
     * 查询单个维护任务的完整详情（诊断报告、修复方案、风险预警、审查结论与 Token 统计）。
     *
     * @param taskId 任务主键 ID
     * @return 任务详情响应
     */
    CommonResult<TaskDetailResult> getTaskDetail(Long taskId);

    /**
     * 取消运行中或等待审批的任务（仅限任务发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     任务主键 ID
     * @return 取消后的任务详情响应
     */
    CommonResult<TaskDetailResult> cancelTask(Long operatorId, Long taskId);

    /**
     * 对处于 {@code WAITING_CONFIRMATION} 的高风险任务执行批准或打回重规划（仅限发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     任务主键 ID
     * @param request    审批请求体（APPROVE / REJECT + comment）
     * @return 操作后的任务详情响应
     */
    CommonResult<TaskDetailResult> confirmTask(Long operatorId, Long taskId, ConfirmTaskRequest request);

    /**
     * 获取任务隔离工作区最新 Unified Git Diff 与变更文件清单。
     *
     * @param taskId 任务主键 ID
     * @return 任务 Diff 响应
     */
    CommonResult<TaskDiffResult> getTaskDiff(Long taskId);

    /**
     * 查询任务的全部 Agent 调用执行轨迹（用于工作台轨迹回放）。
     *
     * @param taskId 任务主键 ID
     * @return 执行轨迹列表响应
     */
    CommonResult<List<TaskTraceResult>> listTaskTraces(Long taskId);

    /**
     * 查询任务的全部受限工具调用审计日志。
     *
     * @param taskId 任务主键 ID
     * @return 工具调用日志列表响应
     */
    CommonResult<List<TaskToolLogResult>> listTaskToolLogs(Long taskId);

    /**
     * 查询任务每轮修改/修复产生的代码补丁与沙箱验证快照列表。
     *
     * @param taskId 任务主键 ID
     * @return 补丁快照列表响应
     */
    CommonResult<List<TaskPatchSnapshotResult>> listTaskSnapshots(Long taskId);

    /**
     * 查询任务协作评审留言列表。
     *
     * @param taskId 任务主键 ID
     * @return 评审留言列表响应
     */
    CommonResult<List<TaskCommentResult>> listComments(Long taskId);

    /**
     * 对指定任务发表协作评审留言并写入团队操作动态。
     *
     * @param userId  留言人用户 ID
     * @param taskId  任务主键 ID
     * @param request 留言请求体
     * @return 新建留言视图响应
     */
    CommonResult<TaskCommentResult> addComment(Long userId, Long taskId, CreateTaskCommentRequest request);

    /**
     * 建立任务实时 SSE 事件订阅流（支持 {@code afterEventId} 断线增量重放）。
     *
     * @param taskId       任务主键 ID
     * @param afterEventId 已接收的最后事件 ID（默认 0）
     * @return SSE 发射器
     */
    SseEmitter subscribeEvents(Long taskId, long afterEventId);

    /**
     * 推送前基线合并预检与自动重验（Merge-and-Reverify，仅限任务发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     任务主键 ID
     * @return 基线预检与回归重验结果（冲突时抛出 {@code C0410} 异常并附带冲突文件清单）
     */
    CommonResult<MergeCheckResult> checkMerge(Long operatorId, Long taskId);

    /**
     * 基于合并冲突创建 {@code CONFLICT_RESOLVE} 关联子任务，保留原任务补丁并走完整多 Agent 智能冲突消解闭环（仅限任务发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     源任务主键 ID
     * @param request    可选冲突消解请求参数
     * @return 新建冲突消解子任务详情视图响应
     */
    CommonResult<TaskDetailResult> resolveConflict(Long operatorId, Long taskId, ResolveConflictRequest request);

    /**
     * 推送隔离任务分支至远端并自动创建正式或 Draft Pull Request（仅限任务发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     任务主键 ID
     * @param request    可选建 PR 请求参数
     * @return 已创建的 Pull Request 元数据响应
     */
    CommonResult<CreatePrResult> createPullRequest(Long operatorId, Long taskId, CreatePrRequest request);

    /**
     * 导出任务标准 Unified {@code .patch} 补丁文件流（离线或无写权限兜底交付，仅限任务发起人或 ADMIN）。
     *
     * @param operatorId 操作人用户 ID
     * @param taskId     任务主键 ID
     * @return {@code application/octet-stream} 补丁文件下载响应实体
     */
    ResponseEntity<byte[]> exportPatch(Long operatorId, Long taskId);

    /**
     * 生成标准排版的 Pull Request Markdown 交付说明与建议 Conventional Commit 文案（供一键复制兜底交付）。
     *
     * @param taskId 任务主键 ID
     * @return 标准 PR Markdown 文案响应
     */
    CommonResult<PrMarkdownResult> getPrMarkdown(Long taskId);
}
