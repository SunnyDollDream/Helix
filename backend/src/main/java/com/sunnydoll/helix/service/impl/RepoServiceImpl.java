package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.CodeRepositoryMapper;
import com.sunnydoll.helix.mapper.RepoIssueMapper;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.request.repo.ImportRepoRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoSummaryResult;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoIndexStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.IssueService;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.service.RepoIndexService;
import com.sunnydoll.helix.service.RepoService;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.util.GitUrlUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 代码仓库业务编排服务实现类（纯业务逻辑，底层 Git 与磁盘读写及分段并发锁统一委托给 {@link GitRepoStorage}）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RepoServiceImpl implements RepoService {

    private final CodeRepositoryMapper codeRepositoryMapper;
    private final RepoIssueMapper repoIssueMapper;
    private final SysUserMapper sysUserMapper;
    private final GitRepoStorage gitRepoStorage;
    private final SettingsService settingsService;
    private final IssueService issueService;
    private final KeywordGlossaryService keywordGlossaryService;
    private final RepoIndexService repoIndexService;
    private final ActivityService activityService;

    /**
     * 按 ID 倒序查询全部仓库并批量关联创建者昵称。
     *
     * @return 仓库列表响应
     */
    @Override
    public CommonResult<List<RepoSummaryResult>> listRepos() {
        List<CodeRepository> repos = codeRepositoryMapper.selectList(
                new LambdaQueryWrapper<CodeRepository>().orderByDesc(CodeRepository::getId));
        if (repos.isEmpty()) {
            return CommonResult.success(List.of());
        }
        // 去重后的仓库导入人 ID 集合，用于一次性批量查询避免 N+1
        Set<Long> creatorIds = repos.stream().map(CodeRepository::getCreatedBy).collect(Collectors.toSet());
        // 用户 ID -> 用户实体查表（用于拼装导入人昵称）
        Map<Long, SysUser> userMap = sysUserMapper.selectByIds(creatorIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        List<RepoSummaryResult> result = repos.stream()
                .map(repo -> toSummary(repo, userMap.get(repo.getCreatedBy())))
                .toList();
        return CommonResult.success(result);
    }

    /**
     * 查询单个仓库摘要信息，不存在时抛出 NOT_FOUND 异常。
     *
     * @param repoId 仓库 ID
     * @return 仓库摘要响应
     */
    @Override
    public CommonResult<RepoSummaryResult> getRepo(Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        SysUser creator = sysUserMapper.selectById(repo.getCreatedBy());
        return CommonResult.success(toSummary(repo, creator));
    }

    /**
     * 管理员导入仓库：解析平台与地址，委托 {@link GitRepoStorage} 初始化本地镜像，落库元数据并自动触发 Issue 同步。
     *
     * @param operatorId 管理员 ID
     * @param request    导入参数
     * @return 导入后的仓库摘要
     */
    @Override
    public CommonResult<RepoSummaryResult> importRepo(Long operatorId, ImportRepoRequest request) {
        RepoPlatformEnum platform = resolvePlatform(request);
        String branch = (request.branch() != null && !request.branch().isBlank()) ? request.branch().trim() : "main";
        String owner;
        String slug;
        String normalizedUrl = request.repoUrl().trim();
        String repoName;

        if (platform == RepoPlatformEnum.LOCAL_DEMO) {
            owner = "helix-demo";
            slug = "demo-spring-boot-app";
            normalizedUrl = "LOCAL_DEMO";
            repoName = (request.name() != null && !request.name().isBlank()) ? request.name().trim() : slug;
        } else if (platform == RepoPlatformEnum.GITHUB) {
            GitUrlUtils.RepoCoordinates coords = GitUrlUtils.parseGitHubUrl(normalizedUrl);
            owner = coords.owner();
            slug = coords.repo();
            normalizedUrl = GitUrlUtils.toHttpsCloneUrl(coords);
            repoName = (request.name() != null && !request.name().isBlank())
                    ? request.name().trim() : (owner + "/" + slug);
        } else {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "暂不支持的仓库平台类型: " + platform);
        }

        LocalDateTime now = LocalDateTime.now();
        CodeRepository repo = new CodeRepository();
        repo.setName(repoName);
        repo.setPlatformType(platform.name());
        repo.setRepoUrl(normalizedUrl);
        repo.setOwnerName(owner);
        repo.setRepoSlug(slug);
        repo.setDefaultBranch(branch);
        repo.setLocalBasePath("");
        repo.setBuildTool("MAVEN");
        repo.setIndexStatus(RepoIndexStatusEnum.PENDING.name());
        repo.setFileCount(0);
        repo.setSymbolCount(0);
        repo.setCreatedBy(operatorId);
        repo.setCreatedAt(now);
        repo.setUpdatedAt(now);
        // 先预插入主表记录获取自增 repoId，用于生成隔离的物理镜像目录名（repo-{id}）与分段锁键
        codeRepositoryMapper.insert(repo);

        try {
            GitRepoStorage.RepoMirrorMetadata metadata = (platform == RepoPlatformEnum.LOCAL_DEMO)
                    ? gitRepoStorage.initLocalDemoMirror(repo.getId(), branch)
                    : gitRepoStorage.cloneRemoteMirror(repo.getId(), normalizedUrl, branch, settingsService.getEffectiveGithubPat());

            repo.setLocalBasePath(metadata.localBasePath());
            repo.setLastCommitHash(metadata.headCommitHash());
            repo.setJdkVersion(metadata.jdkVersion());
            repo.setFileCount(metadata.fileCount());
            repo.setUpdatedAt(LocalDateTime.now());
            codeRepositoryMapper.updateById(repo);
        } catch (RuntimeException ex) {
            // 物理镜像初始化或远端克隆失败时补偿删除主表记录，避免残留无效仓库条目
            codeRepositoryMapper.deleteById(repo.getId());
            throw ex;
        }

        // Issue 同步属于外部网络或辅助步骤，失败仅记录告警不阻断仓库导入成功
        int syncedIssues = 0;
        try {
            syncedIssues = issueService.syncIssuesInternal(repo);
        } catch (Exception ex) {
            log.warn("导入仓库 {} 后自动同步 Issue 失败（可稍后手动重试）: {}", repo.getName(), ex.getMessage());
        }

        // 导入完成后自动执行一次双螺旋代码索引；索引异常由 RepoIndexService 标记为 FAILED，不回滚已导入仓库
        try {
            repoIndexService.indexRepositoryInternal(repo);
        } catch (Exception ex) {
            log.warn("导入仓库 {} 后自动构建代码索引失败（可稍后手动重索引）: {}", repo.getName(), ex.getMessage());
        }

        activityService.record(operatorId, "IMPORT_REPO", repo.getId(), null, null,
                "导入代码仓库 " + repo.getName() + "（同步 " + syncedIssues + " 条 Issue，提取 "
                        + (repo.getSymbolCount() != null ? repo.getSymbolCount() : 0) + " 个符号）",
                Map.of("platformType", repo.getPlatformType(), "branch", repo.getDefaultBranch(),
                        "fileCount", repo.getFileCount(), "symbolCount", repo.getSymbolCount() != null ? repo.getSymbolCount() : 0));

        SysUser creator = sysUserMapper.selectById(operatorId);
        return CommonResult.success(toSummary(repo, creator));
    }

    /**
     * 管理员删除仓库：清理关联缓存 Issue、仓库主表及物理镜像目录，并记录团队动态。
     *
     * @param operatorId 管理员 ID
     * @param repoId     仓库 ID
     * @return 空数据成功响应
     */
    @Override
    public CommonResult<Void> deleteRepo(Long operatorId, Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        if (repo.getLocalBasePath() != null && !repo.getLocalBasePath().isBlank()) {
            gitRepoStorage.deleteMirror(repoId, Path.of(repo.getLocalBasePath()));
        }
        // 同步级联清理 AST 符号、调用图、Git 演进、自学习关键词词表与 Qdrant 向量索引数据，避免孤儿记录残留
        repoIndexService.deleteRepoIndexData(repoId);
        keywordGlossaryService.deleteByRepoId(repoId);
        repoIssueMapper.delete(new LambdaQueryWrapper<RepoIssue>().eq(RepoIssue::getRepoId, repoId));
        codeRepositoryMapper.deleteById(repoId);

        activityService.record(operatorId, "DELETE_REPO", repoId, null, null,
                "删除代码仓库 " + repo.getName(), Map.of("repoName", repo.getName()));
        return CommonResult.success();
    }

    /**
     * 委托 {@link GitRepoStorage#listFileTree(Long, Path)} 读取过滤后的仓库目录树。
     *
     * @param repoId 仓库 ID
     * @return 文件树节点列表
     */
    @Override
    public CommonResult<List<FileTreeNodeResult>> getFileTree(Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        return CommonResult.success(gitRepoStorage.listFileTree(repoId, Path.of(repo.getLocalBasePath())));
    }

    /**
     * 委托 {@link GitRepoStorage#readFile(Long, Path, String)} 安全读取仓库内只读源码文件。
     *
     * @param repoId       仓库 ID
     * @param relativePath 相对路径
     * @return 文件内容与总行数
     */
    @Override
    public CommonResult<FileContentResult> readFile(Long repoId, String relativePath) {
        CodeRepository repo = requireRepo(repoId);
        return CommonResult.success(gitRepoStorage.readFile(repoId, Path.of(repo.getLocalBasePath()), relativePath));
    }

    /**
     * 根据导入请求中的仓库地址与可选平台参数推断仓库托管平台类型。
     *
     * @param request 导入请求参数
     * @return 解析后的平台类型枚举
     */
    private RepoPlatformEnum resolvePlatform(ImportRepoRequest request) {
        // LOCAL_DEMO 为内置演示靶场专用哨兵地址，优先级最高
        if ("LOCAL_DEMO".equalsIgnoreCase(request.repoUrl().trim())) {
            return RepoPlatformEnum.LOCAL_DEMO;
        }
        if (request.platformType() == null || request.platformType().isBlank()) {
            return RepoPlatformEnum.GITHUB;
        }
        try {
            return RepoPlatformEnum.valueOf(request.platformType().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "无效平台类型: " + request.platformType());
        }
    }

    /**
     * 按主键加载仓库实体，不存在时统一抛出 NOT_FOUND 业务异常。
     *
     * @param repoId 仓库 ID
     * @return 仓库持久化实体
     */
    private CodeRepository requireRepo(Long repoId) {
        CodeRepository repo = codeRepositoryMapper.selectById(repoId);
        if (repo == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "仓库不存在: " + repoId);
        }
        return repo;
    }

    /**
     * 将仓库实体与创建人实体转换为前端展示用的仓库摘要视图。
     *
     * @param repo    仓库持久化实体
     * @param creator 导入人用户实体（可能为 null）
     * @return 仓库摘要视图
     */
    private RepoSummaryResult toSummary(CodeRepository repo, SysUser creator) {
        return new RepoSummaryResult(
                repo.getId(),
                repo.getName(),
                repo.getPlatformType(),
                repo.getRepoUrl(),
                repo.getOwnerName(),
                repo.getRepoSlug(),
                repo.getDefaultBranch(),
                repo.getLastCommitHash(),
                repo.getJdkVersion(),
                repo.getBuildTool(),
                repo.getIndexStatus(),
                repo.getIndexError(),
                repo.getFileCount() != null ? repo.getFileCount() : 0,
                repo.getSymbolCount() != null ? repo.getSymbolCount() : 0,
                repo.getIndexedAt(),
                repo.getCreatedBy(),
                creator != null ? creator.getNickname() : "Unknown",
                repo.getCreatedAt()
        );
    }
}
