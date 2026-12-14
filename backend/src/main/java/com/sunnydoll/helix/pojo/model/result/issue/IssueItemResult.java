package com.sunnydoll.helix.pojo.model.result.issue;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 仓库 Issue 列表与详情视图（包含团队协同防撞车任务徽章）。
 *
 * @param id             本地缓存主键 ID
 * @param repoId         所属代码仓库 ID
 * @param issueNumber    仓库内 Issue 编号（如 #1）
 * @param title          Issue 标题
 * @param body           Issue 正文描述
 * @param state          Issue 状态（{@code open} / {@code closed}）
 * @param authorLogin    Issue 提出者账号名
 * @param labels         标签名称列表
 * @param comments       同步保留的前若干条评论列表
 * @param commentCount   Issue 总评论数
 * @param htmlUrl        Issue 页面访问链接
 * @param issueUpdatedAt 远端或演示源记录的 Issue 最后更新时间
 * @param syncedAt       最近一次同步入库时间
 * @param activeTask     当前正在进行中的维护任务徽章（用于防撞车提示，无则为 null）
 * @param latestTask     最近一条关联维护任务徽章（含已完成/失败任务，无则为 null）
 */
public record IssueItemResult(
        /** 本地缓存主键 ID */
        Long id,
        /** 所属代码仓库 ID */
        Long repoId,
        /** 仓库内 Issue 编号 */
        Integer issueNumber,
        /** Issue 标题 */
        String title,
        /** Issue 正文描述 */
        String body,
        /** Issue 状态（open / closed） */
        String state,
        /** Issue 提出者账号名 */
        String authorLogin,
        /** 标签名称列表 */
        List<String> labels,
        /** 同步保留的前若干条评论列表 */
        List<IssueCommentResult> comments,
        /** Issue 总评论数 */
        int commentCount,
        /** Issue 页面访问链接 */
        String htmlUrl,
        /** 远端或演示源记录的 Issue 最后更新时间 */
        LocalDateTime issueUpdatedAt,
        /** 最近一次同步入库时间 */
        LocalDateTime syncedAt,
        /** 当前正在进行中的维护任务徽章（用于防撞车提示，无则为 null） */
        IssueTaskBadgeResult activeTask,
        /** 最近一条关联维护任务徽章（含已完结任务，无则为 null） */
        IssueTaskBadgeResult latestTask
) {
}
