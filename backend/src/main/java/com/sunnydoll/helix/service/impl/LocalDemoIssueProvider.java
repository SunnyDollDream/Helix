package com.sunnydoll.helix.service.impl;

import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.service.GitPlatformIssueProvider;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地内置演示靶场 Issue 提供者：读取仓库根目录下的 {@code .demo-issues.json} 文件。
 */
@Slf4j
@Component
public class LocalDemoIssueProvider implements GitPlatformIssueProvider {

    /** 内置演示靶场根目录下的离线 Issue 清单文件名 */
    private static final String DEMO_ISSUES_FILE = ".demo-issues.json";
    /** 解析本地演示 JSON 文件使用的 Jackson 3 映射器 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 仅支持 {@code LOCAL_DEMO} 平台类型。
     *
     * @param platformType 平台类型
     * @return 是否支持
     */
    @Override
    public boolean supports(String platformType) {
        return RepoPlatformEnum.LOCAL_DEMO.name().equalsIgnoreCase(platformType);
    }

    /**
     * 解析本地靶场目录下的 {@code .demo-issues.json} 构造离线 Issue 列表。
     *
     * @param repository 仓库实体
     * @return 解析得到的 Issue 列表
     */
    @Override
    public List<RepoIssue> fetchIssues(CodeRepository repository) {
        Path jsonPath = Path.of(repository.getLocalBasePath()).resolve(DEMO_ISSUES_FILE);
        if (!Files.exists(jsonPath)) {
            log.warn("未在本地靶场目录找到 {}: {}", DEMO_ISSUES_FILE, jsonPath);
            return List.of();
        }
        try {
            String raw = Files.readString(jsonPath, StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(raw);
            if (!root.isArray()) {
                return List.of();
            }
            LocalDateTime now = LocalDateTime.now();
            // 从本地演示清单解析出的离线 Issue 实体列表
            List<RepoIssue> result = new ArrayList<>();
            for (JsonNode node : root) {
                // 逐条解析内置演示 JSON 中的 Issue 定义，缺失字段使用安全默认值兜底
                RepoIssue issue = new RepoIssue();
                issue.setRepoId(repository.getId());
                issue.setIssueNumber(node.path("issueNumber").asInt());
                issue.setTitle(node.path("title").asString(""));
                issue.setBody(node.path("body").asString(""));
                issue.setState(node.path("state").asString("open"));
                issue.setAuthorLogin(node.path("authorLogin").asString("demo"));
                JsonNode labelsNode = node.path("labels");
                issue.setLabelsJson(labelsNode.isArray() ? JsonUtils.toJson(labelsNode) : "[]");
                JsonNode commentsNode = node.path("comments");
                issue.setCommentsJson(commentsNode.isArray() ? JsonUtils.toJson(commentsNode) : "[]");
                issue.setCommentCount(commentsNode.isArray() ? commentsNode.size() : 0);
                issue.setHtmlUrl(node.path("htmlUrl").asString(""));
                issue.setIssueUpdatedAt(now);
                issue.setSyncedAt(now);
                result.add(issue);
            }
            return result;
        } catch (Exception ex) {
            log.error("解析本地靶场 Issue 文件失败: {}", jsonPath, ex);
            return List.of();
        }
    }
}
