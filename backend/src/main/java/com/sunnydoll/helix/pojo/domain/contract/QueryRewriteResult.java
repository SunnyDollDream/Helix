package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 基于快速模型的 Code-HyDE 查询改写与仓库术语扩展结果契约。
 *
 * @param originalQuery              用户或 Issue 原始自然语言查询（始终保留作为多查询 RRF 保底基准路）
 * @param matchedGlossaryIdentifiers 仓库自学习关键词映射表确定性命中的全部候选标识符
 * @param matchedGlossaryHints       命中的仓库词簇可读提示（如 {@code "围栏,栅栏 -> Fence,Distance"}），用于日志与改写 Prompt 提示
 * @param codeSemanticQuery          改写后的中英双语代码语义检索描述（送入 R2）
 * @param candidateIdentifiers       词表命中标识符与模型推断标识符的去重并集（送入 R1）
 * @param defectHypotheses           2~3 条代码级缺陷模式假设（送入 R2 / git_fix_history / DiagnosisAgent 排查清单）
 * @param hypotheticalCodeSnippet    5~15 行假想 Java 代码片段（Code-HyDE，送入 R2 执行同模态代码向量检索）
 * @param rewriteApplied             是否实际成功调用了快速模型完成改写（离线/关闭开关/降级时为 false）
 */
public record QueryRewriteResult(
        /** 用户或 Issue 原始自然语言查询（始终保留作为保底基准路） */
        String originalQuery,
        /** 仓库自学习关键词映射表确定性命中的全部候选标识符 */
        List<String> matchedGlossaryIdentifiers,
        /** 命中的仓库词簇可读提示列表 */
        List<String> matchedGlossaryHints,
        /** 改写后的中英双语代码语义检索描述 */
        String codeSemanticQuery,
        /** 词表标识符与模型推断标识符的去重并集 */
        List<String> candidateIdentifiers,
        /** 2~3 条代码级缺陷模式假设 */
        List<String> defectHypotheses,
        /** 5~15 行假想 Java 代码片段（Code-HyDE） */
        String hypotheticalCodeSnippet,
        /** 是否实际完成快速模型查询改写 */
        boolean rewriteApplied
) {
}
