package com.sunnydoll.helix.pojo.model.result.issue;

import java.time.LocalDateTime;

/**
 * Issue 关联的维护任务协同状态徽章（用于提示其他成员避免重复修复）。
 *
 * @param taskId        维护任务 ID
 * @param status        维护任务当前状态（如 RUNNING、WAITING_REVIEW、PR_CREATED）
 * @param ownerUserId   任务发起人/负责人用户 ID
 * @param ownerNickname 任务负责人展示昵称
 * @param prUrl         已创建的 Pull Request 链接（尚未推送 PR 时为 null）
 * @param updatedAt     任务最近更新时间
 */
public record IssueTaskBadgeResult(
        /** 维护任务 ID */
        Long taskId,
        /** 维护任务当前状态 */
        String status,
        /** 任务负责人用户 ID */
        Long ownerUserId,
        /** 任务负责人展示昵称 */
        String ownerNickname,
        /** 已创建的 Pull Request 链接（未创建时为 null） */
        String prUrl,
        /** 任务最近更新时间 */
        LocalDateTime updatedAt
) {
}
