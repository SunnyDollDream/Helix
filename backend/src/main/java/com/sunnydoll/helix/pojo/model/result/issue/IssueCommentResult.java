package com.sunnydoll.helix.pojo.model.result.issue;

/**
 * Issue 评论视图项。
 *
 * @param author 评论作者账号名
 * @param body   评论正文内容
 */
public record IssueCommentResult(
        /** 评论作者账号名 */
        String author,
        /** 评论正文内容 */
        String body
) {
}
