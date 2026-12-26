package com.sunnydoll.helix.pojo.model.result.eval;

import com.sunnydoll.helix.pojo.domain.contract.EvalSummaryMetrics;

import java.time.LocalDateTime;

/**
 * 基准评测批次摘要视图（用于列表展示与多实验 ECharts 横向对比）。
 *
 * @param id                  评测批次主键 ID
 * @param name                评测批次名称
 * @param datasetPath         使用的数据集相对路径
 * @param experimentMode      实验模式枚举名
 * @param experimentModeLabel 实验模式中文展示标签
 * @param modelPreset         模型档位预设（PRO / FLASH）
 * @param status              批次执行状态（RUNNING / COMPLETED / FAILED）
 * @param totalCases          计划用例总数
 * @param completedCases      已完成用例数
 * @param summary             聚合定量评测指标摘要
 * @param triggeredBy         触发人管理员 ID
 * @param triggeredByNickname 触发人管理员昵称
 * @param startedAt           开始时间
 * @param finishedAt          结束时间
 */
public record EvalRunResult(
        /** 评测批次主键 ID */
        Long id,
        /** 评测批次名称 */
        String name,
        /** 使用的基准数据集相对路径 */
        String datasetPath,
        /** 实验模式枚举名 */
        String experimentMode,
        /** 实验模式中文展示标签 */
        String experimentModeLabel,
        /** 使用的模型档位预设 */
        String modelPreset,
        /** 批次执行状态（RUNNING / COMPLETED / FAILED） */
        String status,
        /** 计划评测用例总数 */
        int totalCases,
        /** 已完成评测用例数 */
        int completedCases,
        /** 聚合定量评测指标摘要 */
        EvalSummaryMetrics summary,
        /** 触发人管理员用户 ID */
        Long triggeredBy,
        /** 触发人管理员昵称 */
        String triggeredByNickname,
        /** 评测开始时间 */
        LocalDateTime startedAt,
        /** 评测结束时间 */
        LocalDateTime finishedAt
) {
}
