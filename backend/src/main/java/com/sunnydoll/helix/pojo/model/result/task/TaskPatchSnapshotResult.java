package com.sunnydoll.helix.pojo.model.result.task;

import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 单轮修改/修复补丁与沙箱验证快照视图。
 *
 * @param id            快照 ID
 * @param taskId        任务 ID
 * @param roundNo       轮次编号
 * @param changedFiles  本轮变更文件列表
 * @param diffContent   本轮 Unified Diff
 * @param compilePassed 编译是否通过
 * @param testsRun      运行用例总数
 * @param testsPassed   通过用例数
 * @param testsFailed   失败用例数
 * @param testReport    完整结构化验证报告
 * @param createdAt     快照时间
 */
public record TaskPatchSnapshotResult(
        /** 快照 ID */
        Long id,
        /** 任务 ID */
        Long taskId,
        /** 轮次编号 */
        int roundNo,
        /** 本轮变更文件列表 */
        List<String> changedFiles,
        /** 本轮 Unified Diff */
        String diffContent,
        /** 编译是否通过 */
        boolean compilePassed,
        /** 运行用例总数 */
        int testsRun,
        /** 通过用例数 */
        int testsPassed,
        /** 失败用例数 */
        int testsFailed,
        /** 完整结构化验证报告 */
        VerificationReport testReport,
        /** 快照时间 */
        LocalDateTime createdAt
) {
}
