package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;

import java.util.List;

/**
 * Git 托管平台 Issue 拉取策略接口（首期支持 GitHub 与本地靶场，预留 Gitee/GitLab 扩展点）。
 */
public interface GitPlatformIssueProvider {

    /**
     * 判断当前提供者是否支持指定仓库的平台类型。
     *
     * @param platformType 仓库平台枚举字符串
     * @return true 表示支持
     */
    boolean supports(String platformType);

    /**
     * 拉取目标仓库的 Issue 列表（含关键评论摘要）。
     *
     * @param repository 目标仓库实体
     * @return 规范化后的 {@link RepoIssue} 列表（尚未写入主键 ID）
     */
    List<RepoIssue> fetchIssues(CodeRepository repository);
}
