package com.sunnydoll.helix.pojo.domain.contract;

import com.sunnydoll.helix.pojo.model.resultEnum.RiskLevelEnum;

import java.util.List;

/**
 * 演进感知动态风险门禁（RiskGateEvaluator）输出的风险评定结果契约。
 *
 * @param riskLevel       综合评定的最终风险等级（LOW / MEDIUM / HIGH）
 * @param requireApproval 是否必须挂起进入 {@code WAITING_CONFIRMATION} 等待人工审批
 * @param warnings        触发风险门禁的具体静态规则与 Git 演进（热点/共变遗漏）依据列表
 */
public record RiskEvaluationResult(
        /** 综合评定的最终风险等级（LOW / MEDIUM / HIGH） */
        RiskLevelEnum riskLevel,
        /** 是否必须挂起等待人工审批 */
        boolean requireApproval,
        /** 触发风险门禁的具体静态与演进预警依据列表 */
        List<String> warnings
) {
}
