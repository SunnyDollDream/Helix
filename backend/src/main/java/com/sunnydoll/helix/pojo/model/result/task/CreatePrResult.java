package com.sunnydoll.helix.pojo.model.result.task;

/**
 * 一键推送隔离分支并自动创建 Pull Request 的响应视图。
 *
 * @param taskId     维护任务主键 ID
 * @param taskBranch 已推送的隔离任务分支名称
 * @param baseBranch PR 合并目标基线分支名称
 * @param commitHash 本次推送的最终提交 SHA-1 哈希
 * @param prUrl      创建的 Pull Request 网页访问地址
 * @param prNumber   创建的 Pull Request 编号
 * @param draft      是否为 Draft PR
 */
public record CreatePrResult(
        /** 维护任务主键 ID */
        Long taskId,
        /** 已推送的隔离任务分支名称 */
        String taskBranch,
        /** PR 合并目标基线分支名称 */
        String baseBranch,
        /** 本次推送的最终提交 SHA-1 哈希 */
        String commitHash,
        /** 创建的 Pull Request 网页访问地址 */
        String prUrl,
        /** 创建的 Pull Request 编号 */
        Integer prNumber,
        /** 是否为 Draft PR */
        boolean draft
) {
}
