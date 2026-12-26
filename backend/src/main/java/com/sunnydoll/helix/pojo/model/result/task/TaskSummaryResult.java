package com.sunnydoll.helix.pojo.model.result.task;

import java.time.LocalDateTime;

/**
 * 维护任务列表摘要视图。
 *
 * @param id                  任务主键 ID
 * @param repoId              目标仓库 ID
 * @param repoName            目标仓库展示名称
 * @param parentTaskId        源任务 ID（无关联时为 null）
 * @param title               任务标题
 * @param taskType            任务类型
 * @param issueNumber         关联 Issue 编号
 * @param status              当前状态机状态
 * @param riskLevel           风险等级（LOW / MEDIUM / HIGH）
 * @param modelPreset         模型预设档位
 * @param currentRound        当前已执行修复轮次
 * @param maxRepairRounds     最大允许修复轮次
 * @param totalTokens         已结算或累计 Token 总量
 * @param durationMs          执行总耗时（毫秒）
 * @param prUrl               关联 Pull Request 链接
 * @param createdBy           发起人用户 ID
 * @param createdByNickname   发起人展示昵称
 * @param createdAt           任务创建时间
 * @param finishedAt          任务终态时间
 */
public record TaskSummaryResult(
        /** 任务主键 ID */
        Long id,
        /** 目标仓库 ID */
        Long repoId,
        /** 目标仓库展示名称 */
        String repoName,
        /** 源任务 ID */
        Long parentTaskId,
        /** 任务标题 */
        String title,
        /** 任务类型 */
        String taskType,
        /** 关联 Issue 编号 */
        Integer issueNumber,
        /** 当前状态机状态 */
        String status,
        /** 风险等级（LOW / MEDIUM / HIGH） */
        String riskLevel,
        /** 模型预设档位 */
        String modelPreset,
        /** 当前已执行修复轮次 */
        int currentRound,
        /** 最大允许修复轮次 */
        int maxRepairRounds,
        /** 累计消耗 Token 总量 */
        long totalTokens,
        /** 执行总耗时（毫秒） */
        long durationMs,
        /** 关联 Pull Request 链接 */
        String prUrl,
        /** 发起人用户 ID */
        Long createdBy,
        /** 发起人展示昵称 */
        String createdByNickname,
        /** 任务创建时间 */
        LocalDateTime createdAt,
        /** 任务终态时间 */
        LocalDateTime finishedAt
) {
}
