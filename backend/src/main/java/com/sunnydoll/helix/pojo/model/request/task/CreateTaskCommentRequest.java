package com.sunnydoll.helix.pojo.model.request.task;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 发表任务协作评审留言请求体（{@code POST /api/tasks/{id}/comments}）。
 *
 * @param content 评审留言正文
 */
public record CreateTaskCommentRequest(
        /** 评审留言正文 */
        @NotBlank(message = "留言内容不能为空")
        @Size(max = 4000, message = "留言内容不能超过 4000 字符")
        String content
) {
}
