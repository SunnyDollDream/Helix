package com.sunnydoll.helix.pojo.model.result.index;

import java.util.List;

/**
 * Commit-as-Memory 历史相似缺陷修复提交范例视图。
 *
 * @param commitHash    历史修复提交 SHA-1 哈希
 * @param commitMessage 历史提交说明
 * @param changedFiles  该次修复涉及的变更文件相对路径列表
 * @param committedAt   提交时间 ISO 字符串
 * @param score         与当前查询的相似度或匹配得分
 * @param diffSummary   精简后的 Unified Diff 摘要
 */
public record SimilarFixCommitResult(
        /** 历史修复提交 SHA-1 哈希 */
        String commitHash,
        /** 历史提交说明 */
        String commitMessage,
        /** 该次修复涉及的变更文件相对路径列表 */
        List<String> changedFiles,
        /** 提交时间 ISO 字符串 */
        String committedAt,
        /** 与当前查询的相似度或匹配得分 */
        double score,
        /** 精简后的 Unified Diff 摘要 */
        String diffSummary
) {
}
