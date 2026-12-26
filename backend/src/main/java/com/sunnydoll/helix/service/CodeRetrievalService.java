package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.index.*;

import java.util.List;

/**
 * 代码库多维智能检索与 Git 演进上下文查询服务接口（同时服务 REST 工作台与后续 Agent 工具层）。
 */
public interface CodeRetrievalService {

    /**
     * 执行四维多查询 RRF（Reciprocal Rank Fusion）混合检索，支持按 {@link RetrievalChannels} 灵活开关任一通道与前置改写。
     *
     * @param repoId   仓库 ID
     * @param query    缺陷描述、符号名或自然语言问句
     * @param topK     返回结果上限（自动裁剪至 1~20）
     * @param channels 四路通道与改写开关配置
     * @return 按 RRF 综合得分降序排列的候选代码列表
     */
    List<HybridSearchHitResult> hybridSearch(Long repoId, String query, int topK, RetrievalChannels channels);

    /**
     * 带任务执行上下文的四维多查询 RRF 混合检索（使 Code-HyDE 查询改写的 Token 消耗可归因至当前任务与发起人）。
     *
     * @param repoId      仓库 ID
     * @param query       缺陷描述、符号名或自然语言问句
     * @param topK        返回结果上限（自动裁剪至 1~20）
     * @param channels    四路通道与改写开关配置
     * @param execContext 可选任务执行上下文（独立检索时传 null）
     * @return 按 RRF 综合得分降序排列的候选代码列表
     */
    List<HybridSearchHitResult> hybridSearch(Long repoId,
                                             String query,
                                             int topK,
                                             RetrievalChannels channels,
                                             AgentExecutionContext execContext);

    /**
     * REST 接口包装：以默认全通道模式执行四维 RRF 混合检索。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回结果上限
     * @return 统一响应封装的混合检索命中列表
     */
    CommonResult<List<HybridSearchHitResult>> hybridSearchApi(Long repoId, String query, int topK);

    /**
     * 检索匹配的 AST 符号节点，并加载其 1 跳上下游静态调用链（含接口单实现派发边）。
     *
     * @param repoId      仓库 ID
     * @param symbolQuery 类名或方法名关键字
     * @param limit       返回符号数量上限
     * @return 附带上下游调用关系的符号列表
     */
    List<SymbolCallContextResult> findSymbolAndCalls(Long repoId, String symbolQuery, int limit);

    /**
     * REST 接口包装：查询匹配符号及其 1 跳上下游调用链。
     *
     * @param repoId      仓库 ID
     * @param symbolQuery 类名或方法名关键字
     * @param limit       返回上限
     * @return 统一响应封装的符号调用上下文列表
     */
    CommonResult<List<SymbolCallContextResult>> findSymbolAndCallsApi(Long repoId, String symbolQuery, int limit);

    /**
     * 查询指定文件在 Git 提交历史中的高频共变关联文件及目标文件演进热度。
     *
     * @param repoId   仓库 ID
     * @param filePath 源查询文件相对路径
     * @param topK     返回关联文件上限
     * @return 按条件置信度降序排列的共变关联列表
     */
    List<GitCochangeItemResult> getGitCochange(Long repoId, String filePath, int topK);

    /**
     * REST 接口包装：查询指定文件的 Git 共变关联列表。
     *
     * @param repoId   仓库 ID
     * @param filePath 源文件路径
     * @param topK     返回上限
     * @return 统一响应封装的共变列表
     */
    CommonResult<List<GitCochangeItemResult>> getGitCochangeApi(Long repoId, String filePath, int topK);

    /**
     * 查询指定文件行区间的 {@code git blame} 引入提交溯源上下文。
     *
     * @param repoId    仓库 ID
     * @param filePath  文件相对路径
     * @param startLine 起始行号（1-based）
     * @param endLine   结束行号（1-based）
     * @return 按行区间合并后的 Blame 归属段落列表
     */
    List<GitBlameLineResult> getGitBlameContext(Long repoId, String filePath, int startLine, int endLine);

    /**
     * REST 接口包装：查询指定文件行区间的 Git Blame 溯源上下文。
     *
     * @param repoId    仓库 ID
     * @param filePath  文件相对路径
     * @param startLine 起始行号
     * @param endLine   结束行号
     * @return 统一响应封装的 Blame 上下文列表
     */
    CommonResult<List<GitBlameLineResult>> getGitBlameContextApi(Long repoId, String filePath, int startLine, int endLine);

    /**
     * 基于 Commit-as-Memory 检索本仓库历史上最相似的 Bugfix 修复提交及精简 Diff 范例。
     *
     * @param repoId 仓库 ID
     * @param query  当前缺陷或修复意图描述
     * @param topK   返回范例上限
     * @return 相似历史修复提交列表
     */
    List<SimilarFixCommitResult> searchSimilarFixCommits(Long repoId, String query, int topK);

    /**
     * REST 接口包装：检索本仓库历史相似 Bugfix 修复范例。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回上限
     * @return 统一响应封装的历史修复范例列表
     */
    CommonResult<List<SimilarFixCommitResult>> searchSimilarFixCommitsApi(Long repoId, String query, int topK);
}
