package com.sunnydoll.helix.pojo.domain.contract;

/**
 * 单次基准评测批次的聚合定量指标摘要（用于 ECharts 对比图表及 CSV/Markdown 论文表格导出）。
 *
 * @param totalCases         计划评测总用例数
 * @param completedCases     已完成评测用例数
 * @param fileHitTop5Count   Top-5 文件命中用例数
 * @param fileHitTop5Rate    Top-5 文件命中率（0.0 ~ 1.0）
 * @param compilePassCount   沙箱编译通过用例数
 * @param compilePassRate    沙箱编译通过率（0.0 ~ 1.0）
 * @param testPassCount      沙箱单测全通过用例数
 * @param testPassRate       沙箱单测通过率（0.0 ~ 1.0）
 * @param taskCompleteCount  任务最终达到 COMPLETED 完成态的用例数
 * @param taskCompletionRate 端到端任务完成率（0.0 ~ 1.0）
 * @param avgRepairRounds    平均额外修复轮次
 * @param avgTokens          单用例平均 Token 消耗
 * @param totalTokens        本批次累计总 Token 消耗
 * @param avgDurationMs      单用例平均端到端耗时（毫秒）
 * @param totalDurationMs    本批次累计总执行耗时（毫秒）
 */
public record EvalSummaryMetrics(
        /** 计划评测总用例数 */
        int totalCases,
        /** 已完成评测用例数 */
        int completedCases,
        /** Top-5 缺陷文件命中用例数 */
        int fileHitTop5Count,
        /** Top-5 缺陷文件命中率（0.0 ~ 1.0） */
        double fileHitTop5Rate,
        /** 沙箱编译通过用例数 */
        int compilePassCount,
        /** 沙箱编译通过率（0.0 ~ 1.0） */
        double compilePassRate,
        /** 沙箱单元测试全通过用例数 */
        int testPassCount,
        /** 沙箱单元测试通过率（0.0 ~ 1.0） */
        double testPassRate,
        /** 端到端任务完成（COMPLETED）用例数 */
        int taskCompleteCount,
        /** 端到端任务完成率（0.0 ~ 1.0） */
        double taskCompletionRate,
        /** 单用例平均额外自动修复轮次 */
        double avgRepairRounds,
        /** 单用例平均 Token 消耗 */
        double avgTokens,
        /** 批次累计总 Token 消耗 */
        long totalTokens,
        /** 单用例平均端到端耗时（毫秒） */
        double avgDurationMs,
        /** 批次累计总执行耗时（毫秒） */
        long totalDurationMs
) {
}
