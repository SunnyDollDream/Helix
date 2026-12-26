package com.sunnydoll.helix.pojo.model.result.task;

/**
 * 标准 Pull Request Markdown 交付文案与建议提交信息视图（供一键复制兜底交付或建 PR 复用）。
 *
 * @param taskId                 维护任务主键 ID
 * @param suggestedTitle         建议 Pull Request 标题
 * @param suggestedCommitMessage 建议 Conventional Commits 规范提交说明
 * @param taskBranch             隔离任务分支名称
 * @param baseBranch             目标基线分支名称
 * @param markdownBody           完整排版的标准 Pull Request Markdown 正文
 */
public record PrMarkdownResult(
        /** 维护任务主键 ID */
        Long taskId,
        /** 建议 Pull Request 标题 */
        String suggestedTitle,
        /** 建议 Conventional Commits 规范提交说明 */
        String suggestedCommitMessage,
        /** 隔离任务分支名称 */
        String taskBranch,
        /** 目标基线分支名称 */
        String baseBranch,
        /** 完整排版的标准 Pull Request Markdown 正文 */
        String markdownBody
) {
}
