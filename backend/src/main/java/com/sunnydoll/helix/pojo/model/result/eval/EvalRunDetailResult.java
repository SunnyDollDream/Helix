package com.sunnydoll.helix.pojo.model.result.eval;

import java.util.List;

/**
 * 基准评测批次完整详情视图（包含批次汇总指标与逐用例指标明细列表）。
 *
 * @param run   评测批次摘要与聚合指标
 * @param cases 逐条用例执行指标明细列表
 */
public record EvalRunDetailResult(
        /** 评测批次摘要与聚合指标 */
        EvalRunResult run,
        /** 逐条评测用例指标明细列表 */
        List<EvalCaseItemResult> cases
) {
}
