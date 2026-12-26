package com.sunnydoll.helix.pojo.model.result.task;

import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;

import java.util.List;

/**
 * 推送前基线合并预检与自动回归重验（Merge-and-Reverify）响应视图。
 *
 * @param taskId             维护任务主键 ID
 * @param status             预检结果状态（{@code CLEAN} / {@code MERGED_AND_VERIFIED} / {@code MERGED_TEST_FAILED}）
 * @param baseAdvanced       远端基线分支是否相对当前任务分支产生了新提交
 * @param latestBaseCommit   远端基线分支最新提交 SHA-1 哈希
 * @param mergedCommit       当前任务分支（含自动合入基线后）最新 HEAD 提交 SHA-1 哈希
 * @param reverified         是否触发了合入后的 Docker 沙箱全量回归重验
 * @param reverifyPassed     沙箱全量回归重验是否通过（未触发重验时为 false）
 * @param verificationReport 沙箱全量回归重验详细报告（未触发重验时为 null）
 * @param conflictFiles      冲突文件路径列表（无冲突时为空列表）
 * @param message            面向用户的中文结果提示说明
 */
public record MergeCheckResult(
        /** 维护任务主键 ID */
        Long taskId,
        /** 预检结果状态（CLEAN / MERGED_AND_VERIFIED / MERGED_TEST_FAILED） */
        String status,
        /** 远端基线分支是否相对任务分支产生了新提交 */
        boolean baseAdvanced,
        /** 远端基线分支最新提交 SHA-1 哈希 */
        String latestBaseCommit,
        /** 任务分支当前最新 HEAD 提交 SHA-1 哈希 */
        String mergedCommit,
        /** 是否执行了合入最新基线后的沙箱全量回归重验 */
        boolean reverified,
        /** 沙箱全量回归重验是否通过 */
        boolean reverifyPassed,
        /** 沙箱全量回归重验详细报告（未触发时为 null） */
        VerificationReport verificationReport,
        /** 冲突文件路径列表（无冲突时为空列表） */
        List<String> conflictFiles,
        /** 面向用户的中文预检结论提示 */
        String message
) {
}
