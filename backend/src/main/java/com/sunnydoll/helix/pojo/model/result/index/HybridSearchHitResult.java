package com.sunnydoll.helix.pojo.model.result.index;

import java.util.List;

/**
 * 四维 RRF 混合检索单条命中结果视图。
 *
 * @param symbolId        命中的 AST 符号主键 ID（非 Java 文件级命中时可能为 null）
 * @param filePath        命中文件的仓库内相对路径
 * @param className       所属类名（非 Java 文件时为文件名）
 * @param symbolName      符号名称（方法名、类名或文件名）
 * @param symbolType      符号类型（METHOD / CLASS / INTERFACE / ENUM / RECORD / FILE）
 * @param signature       符号签名
 * @param startLine       代码片段起始行号（1-based）
 * @param endLine         代码片段结束行号（1-based）
 * @param rrfScore        四维 RRF 融合综合得分
 * @param matchedChannels 命中该候选的检索通道标识列表（如 R1_SYMBOL_KEYWORD、R2_VECTOR、R3_CALL_GRAPH、R4_GIT_COCHANGE）
 * @param snippet         精简源码片段预览（按最大字符数裁剪）
 */
public record HybridSearchHitResult(
        /** 命中的 AST 符号主键 ID（非 Java 文件级命中时可能为 null） */
        Long symbolId,
        /** 命中文件的仓库内相对路径 */
        String filePath,
        /** 所属类名（非 Java 文件时为文件名） */
        String className,
        /** 符号名称 */
        String symbolName,
        /** 符号类型 */
        String symbolType,
        /** 符号签名 */
        String signature,
        /** 代码片段起始行号（1-based） */
        int startLine,
        /** 代码片段结束行号（1-based） */
        int endLine,
        /** 四维 RRF 融合综合得分 */
        double rrfScore,
        /** 命中该候选的检索通道标识列表 */
        List<String> matchedChannels,
        /** 精简源码片段预览 */
        String snippet
) {
}
