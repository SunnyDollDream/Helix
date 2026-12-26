package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 诊断分析 Agent（DiagnosisAgent）输出的结构化缺陷诊断报告契约。
 *
 * @param rootCauses       清晰归因的根因列表
 * @param evidences        精确到文件与行号范围的源码证据列表
 * @param suspectCommits   通过 git blame 回溯到的疑似引入缺陷提交列表
 * @param impactedFiles    受缺陷或修复影响的源码文件路径列表
 * @param relatedTestFiles 与根因相关的已有单元测试文件路径列表
 * @param confidence       诊断置信度（0.0 ~ 1.0）
 */
public record DiagnosisReport(
        /** 清晰归因的根因列表 */
        List<String> rootCauses,
        /** 精确到文件与行号范围的源码证据列表 */
        List<CodeEvidence> evidences,
        /** 通过 git blame 回溯到的疑似引入缺陷提交列表 */
        List<SuspectCommit> suspectCommits,
        /** 受缺陷或修复影响的源码文件路径列表 */
        List<String> impactedFiles,
        /** 与根因相关的已有单元测试文件路径列表 */
        List<String> relatedTestFiles,
        /** 诊断置信度（0.0 ~ 1.0） */
        double confidence
) {

    /**
     * 单条源码缺陷证据条目。
     *
     * @param filePath  代码文件相对路径
     * @param startLine 证据起始行号（1-based）
     * @param endLine   证据结束行号（1-based）
     * @param snippet   关键问题代码片段
     * @param reason    该代码片段导致缺陷的具体说明
     */
    public record CodeEvidence(
            /** 代码文件相对路径 */
            String filePath,
            /** 证据起始行号（1-based） */
            int startLine,
            /** 证据结束行号（1-based） */
            int endLine,
            /** 关键问题代码片段 */
            String snippet,
            /** 该代码片段导致缺陷的具体说明 */
            String reason
    ) {
    }

    /**
     * 通过 Git Blame 溯源定位的疑似引入提交。
     *
     * @param commitHash 提交 SHA 哈希（短哈希或完整哈希）
     * @param author     提交作者名称
     * @param message    提交说明摘要
     * @param relevance  与当前缺陷的逻辑关联分析
     */
    public record SuspectCommit(
            /** 提交 SHA 哈希 */
            String commitHash,
            /** 提交作者名称 */
            String author,
            /** 提交说明摘要 */
            String message,
            /** 与当前缺陷的逻辑关联分析 */
            String relevance
    ) {
    }
}
