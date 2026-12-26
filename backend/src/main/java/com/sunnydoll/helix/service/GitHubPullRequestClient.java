package com.sunnydoll.helix.service;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GitHub REST API v3 Pull Request 创建客户端（支持自动创建正式 PR 与 Draft PR，并提供测试桩覆盖点以便离线集成验证）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GitHubPullRequestClient {

    /** GitHub REST API v3 基础端点地址 */
    private static final String GITHUB_API_BASE = "https://api.github.com";

    private final ObjectMapper objectMapper;

    /** 单元测试或离线仿真场景可注入的 PR 创建拦截处理器（生产环境为 null） */
    private volatile PullRequestOverrideHandler overrideHandler;

    /**
     * 已创建的 Pull Request 核心返回元数据。
     *
     * @param prNumber Pull Request 编号
     * @param prUrl    Pull Request 网页访问地址
     */
    public record CreatedPullRequest(
            /** Pull Request 编号 */
            int prNumber,
            /** Pull Request 网页访问地址 */
            String prUrl
    ) {
    }

    /**
     * 离线集成测试用于拦截并校验 GitHub PR 创建请求载荷的回调接口。
     */
    @FunctionalInterface
    public interface PullRequestOverrideHandler {

        /**
         * 处理模拟 Pull Request 创建请求并返回结果。
         *
         * @param repo       目标代码仓库实体
         * @param pat        GitHub PAT 凭证
         * @param title      PR 标题
         * @param headBranch 源任务分支名
         * @param baseBranch 目标基线分支名
         * @param body       PR Markdown 正文
         * @param draft      是否为 Draft PR
         * @return 模拟创建完成的 PR 元数据
         */
        CreatedPullRequest create(CodeRepository repo,
                                  String pat,
                                  String title,
                                  String headBranch,
                                  String baseBranch,
                                  String body,
                                  boolean draft);
    }

    /**
     * 注入测试用 Pull Request 创建替代处理器（传 null 恢复真实 GitHub API 调用）。
     *
     * @param handler 测试处理器
     */
    public void setOverrideHandlerForTest(PullRequestOverrideHandler handler) {
        this.overrideHandler = handler;
    }

    /**
     * 调用 GitHub {@code POST /repos/{owner}/{repo}/pulls} 接口创建正式或草稿 Pull Request。
     *
     * @param repo       代码仓库实体（需包含 ownerName 与 repoSlug）
     * @param pat        具备写权限的 GitHub Personal Access Token
     * @param title      Pull Request 标题
     * @param headBranch 已推送的源隔离分支名称
     * @param baseBranch 合并目标基线分支名称
     * @param body       标准 Markdown 正文说明
     * @param draft      是否创建为 Draft PR
     * @return 创建成功的 PR 编号与链接
     */
    public CreatedPullRequest createPullRequest(CodeRepository repo,
                                                String pat,
                                                String title,
                                                String headBranch,
                                                String baseBranch,
                                                String body,
                                                boolean draft) {
        if (repo.getOwnerName() == null || repo.getOwnerName().isBlank()
                || repo.getRepoSlug() == null || repo.getRepoSlug().isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "仓库缺少有效的 owner/repo 标识，无法创建 Pull Request");
        }
        if (pat == null || pat.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "未配置 GitHub PAT，无法调用远端建 PR 接口");
        }
        PullRequestOverrideHandler custom = this.overrideHandler;
        if (custom != null) {
            return custom.create(repo, pat, title, headBranch, baseBranch, body, draft);
        }

        RestClient client = RestClient.builder()
                .baseUrl(GITHUB_API_BASE)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "Helix-Agent-Platform")
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + pat)
                .build();

        // GitHub 创建 Pull Request 请求载荷（字段名 -> 值）
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("head", headBranch);
        payload.put("base", baseBranch);
        payload.put("body", body);
        payload.put("draft", draft);

        String uri = String.format("/repos/%s/%s/pulls", repo.getOwnerName(), repo.getRepoSlug());
        try {
            String raw = client.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(raw);
            int number = root.path("number").asInt(0);
            String htmlUrl = root.path("html_url").asString("");
            if (number <= 0 || htmlUrl.isBlank()) {
                throw new HelixBaseException(ResultEnum.FAILURE, "GitHub API 未返回有效的 PR 编号或链接");
            }
            return new CreatedPullRequest(number, htmlUrl);
        } catch (RestClientResponseException ex) {
            log.warn("创建 GitHub PR 失败: repo={}/{}, status={}, body={}",
                    repo.getOwnerName(), repo.getRepoSlug(), ex.getStatusCode().value(), ex.getResponseBodyAsString());
            if (ex.getStatusCode().value() == 401 || ex.getStatusCode().value() == 403) {
                throw new HelixBaseException(ResultEnum.FAILURE,
                        "GitHub PAT 认证失败或缺少 Pull Requests 写权限（HTTP " + ex.getStatusCode().value() + "）");
            }
            if (ex.getStatusCode().value() == 422) {
                throw new HelixBaseException(ResultEnum.CONFLICT,
                        "GitHub 拒绝创建 PR（可能已存在同名分支的 PR 或无代码差异）：" + ex.getResponseBodyAsString());
            }
            throw new HelixBaseException(ResultEnum.FAILURE,
                    "创建 GitHub PR 失败（HTTP " + ex.getStatusCode().value() + "）");
        } catch (HelixBaseException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("调用 GitHub 创建 PR 接口异常: repo={}/{}", repo.getOwnerName(), repo.getRepoSlug(), ex);
            throw new HelixBaseException(ResultEnum.FAILURE, "创建 GitHub PR 失败: " + ex.getMessage());
        }
    }
}
