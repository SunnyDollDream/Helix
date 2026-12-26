package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 开源基准评测数据集单条测试用例强类型定义（反序列化自 {@code benchmarks/*.json}）。
 *
 * @param caseId             用例唯一编号（如 {@code BENCH-001}）
 * @param category           缺陷/任务类别（如 {@code BOUNDARY_ARITHMETIC} / {@code COLLOQUIAL_SEMANTIC}）
 * @param difficulty         难度等级（{@code EASY} / {@code MEDIUM} / {@code HARD}）
 * @param taskType           任务类型（{@code AUTO_REPAIR} / {@code TEST_GEN}）
 * @param issueNumber        可选关联演示靶场 Issue 编号
 * @param title              评测任务标题
 * @param description        详细故障现象与期望行为描述
 * @param groundTruthFiles   标准答案缺陷文件路径列表（用于计算 Top-5 文件命中率）
 * @param groundTruthSymbols 标准答案关键类名/方法名列表
 * @param verificationTests  建议重点验证的单元测试类名列表
 */
public record BenchmarkCase(
        /** 用例唯一编号（如 BENCH-001） */
        String caseId,
        /** 缺陷或维护任务分类标签 */
        String category,
        /** 用例难度等级（EASY / MEDIUM / HARD） */
        String difficulty,
        /** 维护任务类型（AUTO_REPAIR / TEST_GEN） */
        String taskType,
        /** 可选关联 Issue 编号 */
        Integer issueNumber,
        /** 评测任务标题 */
        String title,
        /** 详细故障描述与期望行为 */
        String description,
        /** 标准答案真实缺陷文件路径列表（用于计算 Top-5 命中率） */
        List<String> groundTruthFiles,
        /** 标准答案关键符号名列表 */
        List<String> groundTruthSymbols,
        /** 建议回归验证的单元测试类名列表 */
        List<String> verificationTests
) {
}
