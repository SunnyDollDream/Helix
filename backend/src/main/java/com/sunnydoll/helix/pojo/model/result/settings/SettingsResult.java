package com.sunnydoll.helix.pojo.model.result.settings;

/**
 * 全局运行配置视图（敏感密钥仅返回脱敏掩码）。
 *
 * @param defaultModelPreset       默认模型预设（{@code PRO} 主力强模型 / {@code FLASH} 轻量快模型）
 * @param modelPro                 当前后端配置的主力强模型名称
 * @param modelFlash               当前后端配置的轻量快模型名称
 * @param embeddingModel           当前后端配置的向量嵌入模型名称
 * @param defaultMaxRepairRounds   单次修复任务最大自动迭代轮次
 * @param maxLlmCallsPerTask       单次任务 LLM 最大调用次数熔断阈值
 * @param riskFileThreshold        触发高风险人工复核的变更文件数阈值
 * @param riskCochangeConfidence   触发演化关联耦合预警的最小 Co-Change 置信度
 * @param defaultDailyTokenLimit   新成员默认每日 Token 消耗上限
 * @param gitHistoryScanLimit      索引构建时扫描的历史 Git Commit 数量上限
 * @param githubPatConfigured      是否已配置可用的 GitHub PAT（含环境变量回退）
 * @param githubPatMasked          脱敏后的 GitHub PAT 展示串（未配置时为空串）
 */
public record SettingsResult(
        /** 默认模型预设（PRO / FLASH） */
        String defaultModelPreset,
        /** 当前后端配置的主力强模型名称 */
        String modelPro,
        /** 当前后端配置的轻量快模型名称 */
        String modelFlash,
        /** 当前后端配置的向量嵌入模型名称 */
        String embeddingModel,
        /** 单次修复任务最大自动迭代轮次 */
        int defaultMaxRepairRounds,
        /** 单次任务 LLM 最大调用次数熔断阈值 */
        int maxLlmCallsPerTask,
        /** 触发高风险人工复核的变更文件数阈值 */
        int riskFileThreshold,
        /** 触发演化关联耦合预警的最小 Co-Change 置信度 */
        double riskCochangeConfidence,
        /** 新成员默认每日 Token 消耗上限 */
        long defaultDailyTokenLimit,
        /** 索引构建时扫描的历史 Git Commit 数量上限 */
        int gitHistoryScanLimit,
        /** 是否已配置可用的 GitHub PAT（含环境变量回退） */
        boolean githubPatConfigured,
        /** 脱敏后的 GitHub PAT 展示串 */
        String githubPatMasked
) {
}
