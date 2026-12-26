package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 独立代码审查 Agent（ReviewerAgent）输出的代码质量与风险审查报告契约。
 *
 * @param overallRating            综合审查评级（APPROVE / APPROVE_WITH_NOTES / REQUEST_CHANGES）
 * @param recommendMerge           是否推荐创建并合并 Pull Request
 * @param summary                  审查总体结论摘要
 * @param potentialSideEffects     潜在副作用或接口/状态码兼容性提示列表
 * @param cochangeOmissionWarnings Git 历史共变文件遗漏核查警告列表
 * @param testCoverageAssessment   新增与修改单元测试覆盖度评估说明
 */
public record CodeReviewReport(
        /** 综合审查评级（APPROVE / APPROVE_WITH_NOTES / REQUEST_CHANGES） */
        String overallRating,
        /** 是否推荐创建并合并 Pull Request */
        boolean recommendMerge,
        /** 审查总体结论摘要 */
        String summary,
        /** 潜在副作用或接口兼容性提示列表 */
        List<String> potentialSideEffects,
        /** Git 历史共变文件遗漏核查警告列表 */
        List<String> cochangeOmissionWarnings,
        /** 单元测试覆盖度评估说明 */
        String testCoverageAssessment
) {
}
