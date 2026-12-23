package com.sunnydoll.helix.pojo.model.result.index;

import java.time.LocalDateTime;

/**
 * Git Blame 代码行区间归属与历史引入提交上下文视图。
 *
 * @param startLine     归属同一提交的连续代码起始行号（1-based）
 * @param endLine       归属同一提交的连续代码结束行号（1-based）
 * @param commitHash    引入该段代码的 Commit SHA-1 哈希
 * @param author        提交作者名称
 * @param committedAt   提交时间
 * @param commitMessage 提交说明摘要
 * @param codePreview   该行区间对应的源码片段预览
 */
public record GitBlameLineResult(
        /** 连续代码段起始行号（1-based） */
        int startLine,
        /** 连续代码段结束行号（1-based） */
        int endLine,
        /** 引入该段代码的 Commit SHA-1 哈希 */
        String commitHash,
        /** 提交作者名称 */
        String author,
        /** 提交时间 */
        LocalDateTime committedAt,
        /** 提交说明摘要 */
        String commitMessage,
        /** 该行区间对应的源码片段预览 */
        String codePreview
) {
}
