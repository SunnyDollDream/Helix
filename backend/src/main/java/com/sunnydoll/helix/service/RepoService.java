package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.repo.ImportRepoRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoSummaryResult;

import java.util.List;

/**
 * 代码仓库接入、文件树浏览与只读源码查看服务接口。
 */
public interface RepoService {

    /**
     * 查询全部已导入仓库摘要列表（附带导入者昵称）。
     *
     * @return 仓库列表响应
     */
    CommonResult<List<RepoSummaryResult>> listRepos();

    /**
     * 查询单个仓库的详细摘要信息。
     *
     * @param repoId 仓库 ID
     * @return 仓库摘要响应
     */
    CommonResult<RepoSummaryResult> getRepo(Long repoId);

    /**
     * 管理员导入 Java Maven 代码仓库（支持 GitHub 远端克隆或一键导入内置演示靶场），校验 pom.xml 并自动同步 Issue。
     *
     * @param operatorId 管理员 ID
     * @param request    导入参数
     * @return 导入后的仓库摘要
     */
    CommonResult<RepoSummaryResult> importRepo(Long operatorId, ImportRepoRequest request);

    /**
     * 管理员删除指定仓库及其缓存 Issue、本地镜像目录，并记录团队操作动态。
     *
     * @param operatorId 管理员 ID
     * @param repoId     仓库 ID
     * @return 空数据成功响应
     */
    CommonResult<Void> deleteRepo(Long operatorId, Long repoId);

    /**
     * 在仓库读锁保护下扫描并返回过滤无效目录（.git、target 等）后的项目文件树。
     *
     * @param repoId 仓库 ID
     * @return 根目录子节点列表
     */
    CommonResult<List<FileTreeNodeResult>> getFileTree(Long repoId);

    /**
     * 在仓库读锁与路径安全护栏保护下读取仓库内指定文件的只读内容。
     *
     * @param repoId       仓库 ID
     * @param relativePath 相对路径
     * @return 文件内容与总行数
     */
    CommonResult<FileContentResult> readFile(Long repoId, String relativePath);
}
