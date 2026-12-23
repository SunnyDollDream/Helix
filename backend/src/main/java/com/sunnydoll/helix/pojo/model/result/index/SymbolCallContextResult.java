package com.sunnydoll.helix.pojo.model.result.index;

import java.util.List;

/**
 * AST 符号及其 1 跳上下游静态调用链上下文视图。
 *
 * @param symbolId        目标符号主键 ID
 * @param filePath        所在文件相对路径
 * @param className       所属类名
 * @param symbolType      符号类型（CLASS / INTERFACE / METHOD 等）
 * @param symbolName      符号名称
 * @param signature       符号签名
 * @param startLine       起始行号（1-based）
 * @param endLine         结束行号（1-based）
 * @param outgoingCalls   该符号直接调用或通过单实现派发调用的下游方法列表
 * @param incomingCallers 调用该符号的上游方法列表
 */
public record SymbolCallContextResult(
        /** 目标符号主键 ID */
        Long symbolId,
        /** 所在文件相对路径 */
        String filePath,
        /** 所属类名 */
        String className,
        /** 符号类型 */
        String symbolType,
        /** 符号名称 */
        String symbolName,
        /** 符号签名 */
        String signature,
        /** 起始行号（1-based） */
        int startLine,
        /** 结束行号（1-based） */
        int endLine,
        /** 该符号调用的下游方法列表 */
        List<CallRelationItem> outgoingCalls,
        /** 调用该符号的上游方法列表 */
        List<CallRelationItem> incomingCallers
) {

    /**
     * 单条上下游方法调用关系摘要。
     *
     * @param symbolId   对端方法符号主键 ID
     * @param filePath   对端方法所在文件相对路径
     * @param className  对端方法所属类名
     * @param symbolName 对端方法名
     * @param signature  对端方法签名
     * @param startLine  对端方法起始行号
     * @param edgeType   调用边类型（DIRECT_CALL / IMPL_DISPATCH）
     */
    public record CallRelationItem(
            /** 对端方法符号主键 ID */
            Long symbolId,
            /** 对端方法所在文件相对路径 */
            String filePath,
            /** 对端方法所属类名 */
            String className,
            /** 对端方法名 */
            String symbolName,
            /** 对端方法签名 */
            String signature,
            /** 对端方法起始行号 */
            int startLine,
            /** 调用边类型（DIRECT_CALL / IMPL_DISPATCH） */
            String edgeType
    ) {
    }
}
