package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.contract.RepoProfile;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoIndexSummaryResult;

/**
 * 仓库双螺旋代码索引与 Git 演进挖掘服务接口。
 */
public interface RepoIndexService {

    /**
     * 管理员手动触发仓库全量重建索引（远端仓库先拉取最新基线再重建 AST、演进知识与 Qdrant 向量索引），并记录团队动态。
     *
     * @param operatorId 管理员 ID
     * @param repoId     目标仓库 ID
     * @return 索引执行汇总结果
     */
    CommonResult<RepoIndexSummaryResult> reindexRepo(Long operatorId, Long repoId);

    /**
     * 内部核心索引流程：对指定仓库执行 pom 画像解析、JavaParser AST 符号与调用图提取、JGit 演进挖掘及 Qdrant 双集合向量化。
     *
     * @param repository 仓库持久化实体
     * @return 索引执行汇总结果
     */
    RepoIndexSummaryResult indexRepositoryInternal(CodeRepository repository);

    /**
     * 查询指定仓库已生成的静态结构与演进画像摘要（{@link RepoProfile}）。
     *
     * @param repoId 仓库 ID
     * @return 仓库画像响应
     */
    CommonResult<RepoProfile> getRepoProfile(Long repoId);

    /**
     * 级联清理指定仓库在 MySQL 索引表与 Qdrant 向量集合中的全部派生索引数据。
     *
     * @param repoId 仓库 ID
     */
    void deleteRepoIndexData(Long repoId);
}
