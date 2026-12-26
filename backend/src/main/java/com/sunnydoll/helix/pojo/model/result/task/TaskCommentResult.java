package com.sunnydoll.helix.pojo.model.result.task;

import java.time.LocalDateTime;

/**
 * 任务协作评审留言视图项。
 *
 * @param id        留言主键 ID
 * @param taskId    任务 ID
 * @param userId    留言人用户 ID
 * @param username  留言人用户名
 * @param nickname  留言人昵称
 * @param content   留言正文
 * @param createdAt 留言时间
 */
public record TaskCommentResult(
        /** 留言主键 ID */
        Long id,
        /** 任务 ID */
        Long taskId,
        /** 留言人用户 ID */
        Long userId,
        /** 留言人用户名 */
        String username,
        /** 留言人昵称 */
        String nickname,
        /** 留言正文 */
        String content,
        /** 留言时间 */
        LocalDateTime createdAt
) {
}
