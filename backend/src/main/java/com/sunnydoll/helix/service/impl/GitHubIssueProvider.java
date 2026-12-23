package com.sunnydoll.helix.service.impl;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;
import com.sunnydoll.helix.pojo.model.result.issue.IssueCommentResult;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.GitPlatformIssueProvider;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * GitHub REST API v3 Issue 同步提供者（支持公开库免 Token 拉取与配置 PAT 高配额/私有库拉取）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GitHubIssueProvider implements GitPlatformIssueProvider {

    /** GitHub REST API v3 基础端点地址 */
    private static final String GITHUB_API_BASE = "https://api.github.com";
    /** 单条 Issue 同步时最多抓取的关键评论条数上限 */
    private static final int MAX_COMMENTS_PER_ISSUE = 5;

    private final SettingsService settingsService;
    private final ObjectMapper objectMapper;

    /**
     * 仅支持 {@code GITHUB} 平台类型。
     *
     * @param platformType 平台类型
     * @return 是否支持
     */
    @Override
    public boolean supports(String platformType) {
        return RepoPlatformEnum.GITHUB.name().equalsIgnoreCase(platformType);
    }

    /**
     * 调用 GitHub REST API 拉取仓库最近 50 条 Issue（自动过滤 Pull Request 条目），并按需抓取前 N 条关键评论。
     *
     * @param repository 仓库实体
     * @return Issue 列表
     */
    @Override
    public List<RepoIssue> fetchIssues(CodeRepository repository) {
        if (repository.getOwnerName() == null || repository.getRepoSlug() == null) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "GitHub 仓库缺少 owner/repo 信息");
        }
        RestClient client = buildClient();
        String uri = String.format("/repos/%s/%s/issues?state=all&per_page=50&sort=updated&direction=desc",
                repository.getOwnerName(), repository.getRepoSlug());
        try {
            String raw = client.get().uri(uri).retrieve().body(String.class);
            JsonNode array = objectMapper.readTree(raw);
            if (!array.isArray()) {
                return List.of();
            }
            LocalDateTime now = LocalDateTime.now();
            // 过滤掉 Pull Request 后的有效 Issue 实体结果列表
            List<RepoIssue> list = new ArrayList<>();
            for (JsonNode node : array) {
                // GitHub /issues 接口会包含 Pull Request，需过滤
                if (node.has("pull_request") && !node.path("pull_request").isNull()) {
                    continue;
                }
                int number = node.path("number").asInt();
                int commentCount = node.path("comments").asInt(0);
                List<String> labels = new ArrayList<>();
                JsonNode labelsNode = node.path("labels");
                if (labelsNode.isArray()) {
                    for (JsonNode label : labelsNode) {
                        String name = label.path("name").asString("");
                        if (!name.isBlank()) {
                            labels.add(name);
                        }
                    }
                }
                List<IssueCommentResult> comments = commentCount > 0
                        ? fetchTopComments(client, repository.getOwnerName(), repository.getRepoSlug(), number)
                        : List.of();

                RepoIssue issue = new RepoIssue();
                issue.setRepoId(repository.getId());
                issue.setIssueNumber(number);
                issue.setTitle(node.path("title").asString(""));
                issue.setBody(node.path("body").asString(""));
                issue.setState(node.path("state").asString("open"));
                issue.setAuthorLogin(node.path("user").path("login").asString(""));
                issue.setLabelsJson(JsonUtils.toJson(labels));
                issue.setCommentsJson(JsonUtils.toJson(comments));
                issue.setCommentCount(commentCount);
                issue.setHtmlUrl(node.path("html_url").asString(""));
                issue.setIssueUpdatedAt(parseIsoTime(node.path("updated_at").asString(null), now));
                issue.setSyncedAt(now);
                list.add(issue);
            }
            return list;
        } catch (RestClientResponseException ex) {
            // 403/429 通常为未认证每小时 60 次配额耗尽或私库无权限，提示管理员配置 PAT
            if (ex.getStatusCode().value() == 403 || ex.getStatusCode().value() == 429) {
                throw new HelixBaseException(ResultEnum.FAILURE,
                        "GitHub API 访问受限或触发速率限制，建议管理员在系统设置中配置 GitHub PAT");
            }
            throw new HelixBaseException(ResultEnum.FAILURE,
                    "同步 GitHub Issue 失败（HTTP " + ex.getStatusCode().value() + "）");
        } catch (Exception ex) {
            log.error("拉取 GitHub Issue 失败: repo={}/{}", repository.getOwnerName(), repository.getRepoSlug(), ex);
            throw new HelixBaseException(ResultEnum.FAILURE, "同步 GitHub Issue 失败: " + ex.getMessage());
        }
    }

    /**
     * 拉取指定 Issue 的前 {@value #MAX_COMMENTS_PER_ISSUE} 条评论，供后续 Agent 定位缺陷上下文使用。
     * <p>单条 Issue 评论拉取失败时仅打印告警并返回空列表，不中断整体同步流程。</p>
     *
     * @param client      已配置请求头的 GitHub REST 客户端
     * @param owner       仓库所有者名称
     * @param repo        仓库短名
     * @param issueNumber Issue 编号
     * @return 评论视图列表
     */
    private List<IssueCommentResult> fetchTopComments(RestClient client, String owner, String repo, int issueNumber) {
        try {
            String uri = String.format("/repos/%s/%s/issues/%d/comments?per_page=%d",
                    owner, repo, issueNumber, MAX_COMMENTS_PER_ISSUE);
            String raw = client.get().uri(uri).retrieve().body(String.class);
            JsonNode array = objectMapper.readTree(raw);
            if (!array.isArray()) {
                return List.of();
            }
            List<IssueCommentResult> comments = new ArrayList<>();
            for (JsonNode c : array) {
                comments.add(new IssueCommentResult(
                        c.path("user").path("login").asString(""),
                        c.path("body").asString("")
                ));
            }
            return comments;
        } catch (Exception ex) {
            log.warn("拉取 Issue #{} 评论失败，忽略继续: {}", issueNumber, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 构造访问 GitHub REST API v3 的 {@link RestClient}，若已配置 PAT 则自动附加 Bearer 鉴权头。
     *
     * @return 配置完成的 REST 客户端
     */
    private RestClient buildClient() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(GITHUB_API_BASE)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "Helix-Agent-Platform");
        String pat = settingsService.getEffectiveGithubPat();
        if (!pat.isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + pat);
        }
        return builder.build();
    }

    /**
     * 将 GitHub 返回的 ISO-8601 带时区时间字符串转换为本地时区 {@link LocalDateTime}。
     *
     * @param iso      ISO-8601 时间字符串（如 {@code 2026-01-01T10:00:00Z}）
     * @param fallback 为空或解析失败时的兜底时间
     * @return 转换后的本地时间
     */
    private LocalDateTime parseIsoTime(String iso, LocalDateTime fallback) {
        if (iso == null || iso.isBlank()) {
            return fallback;
        }
        try {
            return OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ex) {
            return fallback;
        }
    }
}
