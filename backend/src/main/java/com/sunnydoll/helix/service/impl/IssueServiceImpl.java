package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.CodeRepositoryMapper;
import com.sunnydoll.helix.mapper.RepoIssueMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.IssueTaskRow;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueCommentResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueItemResult;
import com.sunnydoll.helix.pojo.model.result.issue.IssueTaskBadgeResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.GitPlatformIssueProvider;
import com.sunnydoll.helix.service.IssueService;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 仓库 Issue 同步与防撞车状态查询实现类。
 */
@Service
@RequiredArgsConstructor
public class IssueServiceImpl implements IssueService {

    /** 维护任务终态状态集合（用于区分仍在进行中的防撞车活跃任务） */
    private static final Set<String> TERMINAL_TASK_STATUSES = Set.of(
            "COMPLETED", "NEED_HUMAN_REVIEW", "FAILED", "CANCELLED"
    );

    private final CodeRepositoryMapper codeRepositoryMapper;
    private final RepoIssueMapper repoIssueMapper;
    private final List<GitPlatformIssueProvider> issueProviders;
    private final ActivityService activityService;

    /**
     * 按状态筛选查询仓库 Issue，并关联 {@code maintenance_task} 拼装运行中与最近任务的协作徽章。
     *
     * @param repoId 仓库 ID
     * @param state  open / closed / all
     * @return Issue 列表响应
     */
    @Override
    public CommonResult<List<IssueItemResult>> listIssues(Long repoId, String state) {
        requireRepo(repoId);
        return CommonResult.success(queryIssueItems(repoId, state));
    }

    /**
     * 调用平台策略拉取并 Upsert 缓存 Issue，记录团队动态后返回最新 Issue 列表。
     *
     * @param operatorId 触发同步用户 ID
     * @param repoId     仓库 ID
     * @return 同步后的 Issue 列表响应
     */
    @Override
    public CommonResult<List<IssueItemResult>> syncIssues(Long operatorId, Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        int count = syncIssuesInternal(repo);
        activityService.record(operatorId, "SYNC_ISSUES", repoId, null, null,
                "同步仓库 " + repo.getName() + " 的 Issue（共 " + count + " 条）",
                Map.of("syncedCount", count));
        return CommonResult.success(queryIssueItems(repoId, "all"));
    }

    /**
     * 依据仓库平台类型路由至对应 {@link GitPlatformIssueProvider} 并以 {@code (repo_id, issue_number)} 幂等更新入库。
     *
     * @param repository 仓库实体
     * @return 同步条数
     */
    @Override
    public int syncIssuesInternal(CodeRepository repository) {
        GitPlatformIssueProvider provider = issueProviders.stream()
                .filter(p -> p.supports(repository.getPlatformType()))
                .findFirst()
                .orElse(null);
        if (provider == null) {
            return 0;
        }
        List<RepoIssue> fetched = provider.fetchIssues(repository);
        for (RepoIssue item : fetched) {
            RepoIssue existing = repoIssueMapper.selectOne(new LambdaQueryWrapper<RepoIssue>()
                    .eq(RepoIssue::getRepoId, repository.getId())
                    .eq(RepoIssue::getIssueNumber, item.getIssueNumber()));
            if (existing == null) {
                repoIssueMapper.insert(item);
            } else {
                item.setId(existing.getId());
                repoIssueMapper.updateById(item);
            }
        }
        return fetched.size();
    }

    /**
     * 查询指定仓库的 Issue 缓存记录，并批量聚合每个 Issue 的“当前活跃任务”与“最近任务”防撞车徽章。
     *
     * @param repoId 仓库 ID
     * @param state  状态筛选（open / closed / all，留空默认 open）
     * @return 附带协同状态徽章的 Issue 视图列表
     */
    private List<IssueItemResult> queryIssueItems(Long repoId, String state) {
        String normalizedState = (state == null || state.isBlank()) ? "open" : state.trim().toLowerCase();
        LambdaQueryWrapper<RepoIssue> wrapper = new LambdaQueryWrapper<RepoIssue>()
                .eq(RepoIssue::getRepoId, repoId)
                .eq(!"all".equals(normalizedState), RepoIssue::getState, normalizedState)
                .orderByDesc(RepoIssue::getIssueNumber);
        List<RepoIssue> issues = repoIssueMapper.selectList(wrapper);
        if (issues.isEmpty()) {
            return List.of();
        }

        // SQL 结果已按 maintenance_task.id DESC 排序，因此每个 issueNumber 首次出现即对应最新任务
        List<IssueTaskRow> taskRows = repoIssueMapper.listIssueTasks(repoId);
        // issueNumber -> 当前仍在运行中的非终态任务徽章（用于防撞车高亮提示）
        Map<Integer, IssueTaskBadgeResult> activeMap = new HashMap<>();
        // issueNumber -> 最近一条关联维护任务徽章（含已完成/失败任务）
        Map<Integer, IssueTaskBadgeResult> latestMap = new HashMap<>();
        for (IssueTaskRow row : taskRows) {
            IssueTaskBadgeResult badge = new IssueTaskBadgeResult(
                    row.getTaskId(),
                    row.getStatus(),
                    row.getOwnerUserId(),
                    row.getOwnerNickname(),
                    row.getPrUrl(),
                    row.getUpdatedAt()
            );
            // putIfAbsent 保证仅保留该 Issue 最新创建的一条关联任务
            latestMap.putIfAbsent(row.getIssueNumber(), badge);
            // 仅非终态任务写入 activeMap，用于在前端高亮提示“已有同事正在修复此 Issue”
            if (!TERMINAL_TASK_STATUSES.contains(row.getStatus())) {
                activeMap.putIfAbsent(row.getIssueNumber(), badge);
            }
        }

        return issues.stream().map(issue -> new IssueItemResult(
                issue.getId(),
                issue.getRepoId(),
                issue.getIssueNumber(),
                issue.getTitle(),
                issue.getBody(),
                issue.getState(),
                issue.getAuthorLogin(),
                parseLabels(issue.getLabelsJson()),
                parseComments(issue.getCommentsJson()),
                issue.getCommentCount() != null ? issue.getCommentCount() : 0,
                issue.getHtmlUrl(),
                issue.getIssueUpdatedAt(),
                issue.getSyncedAt(),
                activeMap.get(issue.getIssueNumber()),
                latestMap.get(issue.getIssueNumber())
        )).toList();
    }

    /**
     * 按主键加载仓库实体，不存在时抛出 NOT_FOUND 业务异常。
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
     * 将数据库中保存的 Issue 标签 JSON 字符串反序列化为字符串列表，异常时降级为空列表。
     *
     * @param json 标签数组 JSON 字符串
     * @return 标签列表
     */
    private List<String> parseLabels(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = JsonUtils.fromJson(json, new TypeReference<>() {
            });
            return list != null ? list : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }

    /**
     * 将数据库中保存的 Issue 评论 JSON 字符串反序列化为评论视图列表，异常时降级为空列表。
     *
     * @param json 评论数组 JSON 字符串
     * @return 评论视图列表
     */
    private List<IssueCommentResult> parseComments(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<IssueCommentResult> list = JsonUtils.fromJson(json, new TypeReference<>() {
            });
            return list != null ? list : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }
}
