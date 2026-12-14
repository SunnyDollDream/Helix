package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueItemResult;

import java.util.List;

/**
 * 仓库 Issue 同步与防撞车状态查询服务接口。
 */
public interface IssueService {

    /**
     * 查询指定仓库缓存的 Issue 列表，并自动聚合每个 Issue 关联的运行中/最近任务防撞车徽章。
     *
     * @param repoId 仓库 ID
     * @param state  状态筛选（open / closed / all，默认 open）
     * @return 带协作防撞车徽章的 Issue 列表
     */
    CommonResult<List<IssueItemResult>> listIssues(Long repoId, String state);

    /**
     * 从对应 Git 托管平台（或本地靶场）同步刷新仓库 Issue 至 MySQL 缓存并返回最新列表。
     *
     * @param operatorId 触发同步的操作者 ID
     * @param repoId     仓库 ID
     * @return 同步后的全部 Issue 列表
     */
    CommonResult<List<IssueItemResult>> syncIssues(Long operatorId, Long repoId);

    /**
     * 内部方法：供仓库导入等场景直接执行 Issue 同步入库。
     *
     * @param repository 仓库实体
     * @return 同步入库的 Issue 条数
     */
    int syncIssuesInternal(CodeRepository repository);
}
