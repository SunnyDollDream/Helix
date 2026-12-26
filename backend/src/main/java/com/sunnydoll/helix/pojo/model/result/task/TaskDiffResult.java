package com.sunnydoll.helix.pojo.model.result.task;

import java.util.List;

/**
 * 任务最新代码补丁 Diff 视图（供前端 Monaco Side-by-Side Diff 展示）。
 *
 * @param taskId       任务 ID
 * @param taskBranch   任务隔离分支名
 * @param changedFiles 变更文件相对路径列表
 * @param unifiedDiff  标准 Unified Git Diff 文本
 */
public record TaskDiffResult(
        /** 任务 ID */
        Long taskId,
        /** 任务隔离分支名 */
        String taskBranch,
        /** 变更文件相对路径列表 */
        List<String> changedFiles,
        /** 标准 Unified Git Diff 文本 */
        String unifiedDiff
) {
}
