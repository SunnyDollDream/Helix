package com.sunnydoll.helix.pojo.model.result.activity;

import java.time.LocalDateTime;

/**
 * 团队操作审计日志视图项。
 *
 * @param id          日志主键 ID
 * @param userId      操作人用户 ID
 * @param username    操作人用户名
 * @param nickname    操作人昵称
 * @param actionType  操作类型编码（如 LOGIN、REPO_IMPORT、SETTINGS_UPDATE）
 * @param repoId      关联仓库 ID（无关联时为 null）
 * @param taskId      关联维护任务 ID（无关联时为 null）
 * @param issueNumber 关联 Issue 编号（无关联时为 null）
 * @param summary     人类可读的操作摘要文案
 * @param detailJson  扩展详情 JSON 字符串
 * @param createdAt   操作发生时间
 */
public record ActivityItemResult(
        /** 日志主键 ID */
        Long id,
        /** 操作人用户 ID */
        Long userId,
        /** 操作人用户名 */
        String username,
        /** 操作人昵称 */
        String nickname,
        /** 操作类型编码 */
        String actionType,
        /** 关联仓库 ID（无关联时为 null） */
        Long repoId,
        /** 关联维护任务 ID（无关联时为 null） */
        Long taskId,
        /** 关联 Issue 编号（无关联时为 null） */
        Integer issueNumber,
        /** 人类可读的操作摘要文案 */
        String summary,
        /** 扩展详情 JSON 字符串 */
        String detailJson,
        /** 操作发生时间 */
        LocalDateTime createdAt
) {
}
