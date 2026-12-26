package com.sunnydoll.helix.pojo.model.result.eval;

import java.util.List;

/**
 * 单条基准评测用例执行结果视图。
 *
 * @param id               用例结果主键 ID
 * @param caseId           基准用例编号（如 {@code BENCH-001}）
 * @param taskId           关联维护任务 ID（支持跳转查看 Trace 回放）
 * @param fileHitTop5      Top-5 文件是否命中真实缺陷文件
 * @param compilePassed    编译是否通过
 * @param testsPassed      单元测试是否全部通过
 * @param taskCompleted    是否达到 COMPLETED 终态
 * @param repairRounds     额外自动修复轮次
 * @param totalTokens      本用例累计消耗 Token
 * @param durationMs       本用例端到端耗时（毫秒）
 * @param top5Files        检索或诊断命中的 Top-5 候选文件列表
 * @param changedFiles     实际变更文件列表
 * @param errorMessage     失败或异常时的简要说明（正常为 null）
 */
public record EvalCaseItemResult(
        /** 用例结果主键 ID */
        Long id,
        /** 基准用例编号 */
        String caseId,
        /** 关联维护任务 ID（用于点击回放 Trace） */
        Long taskId,
        /** Top-5 缺陷文件是否命中 */
        boolean fileHitTop5,
        /** 编译校验是否通过 */
        boolean compilePassed,
        /** 单元测试是否全部通过 */
        boolean testsPassed,
        /** 是否达到 COMPLETED 完成态 */
        boolean taskCompleted,
        /** 额外自动修复轮次 */
        int repairRounds,
        /** 本用例累计总 Token 消耗 */
        long totalTokens,
        /** 本用例端到端执行耗时（毫秒） */
        long durationMs,
        /** 检索或诊断命中的 Top-5 候选文件列表 */
        List<String> top5Files,
        /** 本用例实际修改的文件路径列表 */
        List<String> changedFiles,
        /** 异常或未完成原因说明（正常为 null） */
        String errorMessage
) {
}
