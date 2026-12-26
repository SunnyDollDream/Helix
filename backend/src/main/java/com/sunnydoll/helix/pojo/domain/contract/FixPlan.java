package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 方案规划 Agent（PlannerAgent）输出的可执行修复与测试计划契约。
 *
 * @param summary               修复方案整体摘要
 * @param steps                 按顺序执行的分步修改计划
 * @param plannedTestCases      计划新增或补充的单元测试用例说明列表
 * @param targetFiles           拟修改或新增的目标文件相对路径列表
 * @param llmSuggestedRiskLevel 模型自评风险等级（LOW / MEDIUM / HIGH）
 * @param riskReason            风险评级依据及共变文件评估说明
 */
public record FixPlan(
        /** 修复方案整体摘要 */
        String summary,
        /** 按顺序执行的分步修改计划 */
        List<PlanStep> steps,
        /** 计划新增或补充的单元测试用例说明列表 */
        List<String> plannedTestCases,
        /** 拟修改或新增的目标文件相对路径列表 */
        List<String> targetFiles,
        /** 模型自评风险等级（LOW / MEDIUM / HIGH） */
        String llmSuggestedRiskLevel,
        /** 风险评级依据及共变文件评估说明 */
        String riskReason
) {

    /**
     * 单个文件级的分步修改指令。
     *
     * @param order       执行顺序号（从 1 开始）
     * @param targetFile  目标文件相对路径
     * @param action      操作类型（MODIFY / CREATE / ADD_TEST）
     * @param description 具体修改意图与边界说明
     */
    public record PlanStep(
            /** 执行顺序号（从 1 开始） */
            int order,
            /** 目标文件相对路径 */
            String targetFile,
            /** 操作类型（MODIFY / CREATE / ADD_TEST） */
            String action,
            /** 具体修改意图与边界说明 */
            String description
    ) {
    }
}
