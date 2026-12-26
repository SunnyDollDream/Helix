package com.sunnydoll.helix.pojo.model.request.task;

/**
 * 推送隔离任务分支并自动创建 Pull Request 的请求参数。
 *
 * @param draft              是否以 Draft PR 形式创建（默认 false）
 * @param allowConflictDraft 存在基线合并冲突时是否允许跳过合并、直接推送隔离分支并创建 Draft PR 交人工处理（为 true 时强制 draft=true）
 * @param title              可选自定义 Pull Request 标题（留空按任务与 Issue 自动生成）
 * @param commitMessage      可选自定义 Git 提交说明（留空按 Conventional Commits 规范自动生成）
 */
public record CreatePrRequest(
        /** 是否以 Draft PR 形式创建（默认 false） */
        Boolean draft,
        /** 存在基线冲突时是否允许跳过合并、直接推送分支并创建 Draft PR 交人工解决 */
        Boolean allowConflictDraft,
        /** 可选自定义 Pull Request 标题（留空自动生成） */
        String title,
        /** 可选自定义 Git 提交说明（留空按 Conventional Commits 自动生成） */
        String commitMessage
) {
}
