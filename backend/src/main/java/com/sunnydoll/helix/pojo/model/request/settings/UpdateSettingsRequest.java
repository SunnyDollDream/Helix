package com.sunnydoll.helix.pojo.model.request.settings;

/**
 * 更新全局运行配置请求体（仅传入非空字段才会覆盖保存）。
 *
 * @param defaultModelPreset       默认模型预设（{@code PRO} 主力强模型 / {@code FLASH} 轻量快模型）
 * @param defaultMaxRepairRounds   单次修复任务最大自动迭代轮次
 * @param maxLlmCallsPerTask       单次任务 LLM 最大调用次数上限（熔断阈值）
 * @param riskFileThreshold        触发高风险人工复核的变更文件数阈值
 * @param riskCochangeConfidence   触发演化关联耦合预警的最小 Co-Change 置信度
 * @param defaultDailyTokenLimit   新成员默认每日 Token 消耗上限
 * @param gitHistoryScanLimit      索引构建时扫描的历史 Git Commit 数量上限
 * @param githubPat                可选 GitHub Personal Access Token（空串表示清空，null 表示保持不变）
 */
public record UpdateSettingsRequest(
        /** 默认模型预设（PRO / FLASH） */
        String defaultModelPreset,
        /** 单次修复任务最大自动迭代轮次 */
        Integer defaultMaxRepairRounds,
        /** 单次任务 LLM 最大调用次数上限（熔断阈值） */
        Integer maxLlmCallsPerTask,
        /** 触发高风险人工复核的变更文件数阈值 */
        Integer riskFileThreshold,
        /** 触发演化关联耦合预警的最小 Co-Change 置信度 */
        Double riskCochangeConfidence,
        /** 新成员默认每日 Token 消耗上限 */
        Long defaultDailyTokenLimit,
        /** 索引构建时扫描的历史 Git Commit 数量上限 */
        Integer gitHistoryScanLimit,
        /** 可选 GitHub Personal Access Token（空串表示清空，null 表示保持不变） */
        String githubPat
) {
}
