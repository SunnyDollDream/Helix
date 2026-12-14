package com.sunnydoll.helix.util;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Git 仓库地址解析与校验静态工具类。
 */
public final class GitUrlUtils {

    /** 匹配 GitHub HTTPS 地址：group(1)=owner，group(2)=repo（惰性匹配以剥离可选 .git 后缀） */
    private static final Pattern GITHUB_HTTPS = Pattern.compile(
            "^https?://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?/?$");
    /** 匹配 GitHub SSH 地址（git@github.com:owner/repo.git）：group(1)=owner，group(2)=repo */
    private static final Pattern GITHUB_SSH = Pattern.compile(
            "^git@github\\.com:([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?$");

    private GitUrlUtils() {
    }

    /**
     * 解析的 GitHub 仓库 owner 与 repo 名称对。
     *
     * @param owner 仓库所属组织或用户名
     * @param repo  仓库短名（不含 {@code .git} 后缀）
     */
    public record RepoCoordinates(
            /** 仓库所属组织或用户名 */
            String owner,
            /** 仓库短名（不含 .git 后缀） */
            String repo
    ) {
    }

    /**
     * 从 GitHub HTTPS 或 SSH 地址中解析 owner 与 repo 名称。
     *
     * @param repoUrl GitHub 仓库地址
     * @return 解析得到的仓库坐标
     */
    public static RepoCoordinates parseGitHubUrl(String repoUrl) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "仓库地址不能为空");
        }
        String trimmed = repoUrl.trim();
        Matcher m1 = GITHUB_HTTPS.matcher(trimmed);
        if (m1.matches()) {
            return new RepoCoordinates(m1.group(1), m1.group(2));
        }
        Matcher m2 = GITHUB_SSH.matcher(trimmed);
        if (m2.matches()) {
            return new RepoCoordinates(m2.group(1), m2.group(2));
        }
        throw new HelixBaseException(ResultEnum.INVALID_PARAM, "无法解析 GitHub 仓库地址: " + repoUrl);
    }

    /**
     * 规范化 GitHub 克隆地址为标准 HTTPS URL。
     *
     * @param coordinates GitHub 仓库坐标
     * @return 标准 HTTPS 克隆地址
     */
    public static String toHttpsCloneUrl(RepoCoordinates coordinates) {
        return "https://github.com/" + coordinates.owner() + "/" + coordinates.repo() + ".git";
    }
}
