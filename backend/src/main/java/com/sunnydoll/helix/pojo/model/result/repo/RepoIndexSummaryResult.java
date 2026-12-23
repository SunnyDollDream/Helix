package com.sunnydoll.helix.pojo.model.result.repo;

import com.sunnydoll.helix.pojo.domain.contract.RepoProfile;

import java.time.LocalDateTime;

/**
 * 仓库双螺旋代码索引与演进挖掘执行汇总视图。
 *
 * @param repoId               仓库主键 ID
 * @param indexStatus          索引最终状态（READY / FAILED）
 * @param lastCommitHash       本次索引对应的基线 HEAD Commit SHA-1
 * @param fileCount            仓库内识别的有效源码与配置文件总数
 * @param symbolCount          JavaParser 提取的 AST 符号节点总数
 * @param callEdgeCount        静态调用图边总数（含接口单实现派发边）
 * @param coreChunkCount       筛选出的核心业务代码切片数量
 * @param cochangePairCount    挖掘出的有向文件共变记录总数
 * @param evolutionFileCount   统计到演进热度的文件总数
 * @param fixHistoryChunkCount 提取的历史 Bugfix 提交经验条目数
 * @param vectorIndexed        本次是否已成功写入远端 Qdrant 向量库（离线降级时为 false）
 * @param repoProfile          仓库静态结构与演进画像摘要
 * @param indexedAt            索引完成时间
 */
public record RepoIndexSummaryResult(
        /** 仓库主键 ID */
        Long repoId,
        /** 索引最终状态（READY / FAILED） */
        String indexStatus,
        /** 本次索引对应的基线 HEAD Commit SHA-1 */
        String lastCommitHash,
        /** 仓库内识别的有效源码与配置文件总数 */
        int fileCount,
        /** JavaParser 提取的 AST 符号节点总数 */
        int symbolCount,
        /** 静态调用图边总数（含接口单实现派发边） */
        int callEdgeCount,
        /** 筛选出的核心业务代码切片数量 */
        int coreChunkCount,
        /** 挖掘出的有向文件共变记录总数 */
        int cochangePairCount,
        /** 统计到演进热度的文件总数 */
        int evolutionFileCount,
        /** 提取的历史 Bugfix 提交经验条目数 */
        int fixHistoryChunkCount,
        /** 本次是否已成功写入远端 Qdrant 向量库（离线降级时为 false） */
        boolean vectorIndexed,
        /** 仓库静态结构与演进画像摘要 */
        RepoProfile repoProfile,
        /** 索引完成时间 */
        LocalDateTime indexedAt
) {
}
