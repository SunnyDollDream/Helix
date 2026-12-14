package com.sunnydoll.helix.pojo.model.result.repo;

import java.time.LocalDateTime;

/**
 * 代码仓库摘要信息视图。
 *
 * @param id                仓库主键 ID
 * @param name              仓库展示名称
 * @param platformType      托管平台类型（{@code LOCAL_DEMO} / {@code GITHUB} / {@code GITEE} / {@code GITLAB}）
 * @param repoUrl           仓库 Clone 地址或内置靶场标识
 * @param ownerName         托管平台组织/所有者名称
 * @param repoSlug          托管平台仓库短名
 * @param defaultBranch     默认基线分支名
 * @param lastCommitHash    本地镜像当前 HEAD Commit SHA
 * @param jdkVersion        从 pom.xml 自动探测到的目标 JDK 版本
 * @param buildTool         构建工具标识（当前固定 {@code MAVEN}）
 * @param indexStatus       双螺旋索引状态（{@code PENDING} / {@code INDEXING} / {@code READY} / {@code FAILED}）
 * @param indexError        最近一次索引失败原因（正常时为 null）
 * @param fileCount         仓库内识别到的源码与配置文件数量
 * @param symbolCount       AST 解析出的符号节点总数
 * @param indexedAt         最近一次索引完成时间
 * @param createdBy         导入人用户 ID
 * @param createdByNickname 导入人展示昵称
 * @param createdAt         仓库导入时间
 */
public record RepoSummaryResult(
        /** 仓库主键 ID */
        Long id,
        /** 仓库展示名称 */
        String name,
        /** 托管平台类型（LOCAL_DEMO / GITHUB / GITEE / GITLAB） */
        String platformType,
        /** 仓库 Clone 地址或内置靶场标识 */
        String repoUrl,
        /** 托管平台组织/所有者名称 */
        String ownerName,
        /** 托管平台仓库短名 */
        String repoSlug,
        /** 默认基线分支名 */
        String defaultBranch,
        /** 本地镜像当前 HEAD Commit SHA */
        String lastCommitHash,
        /** 自动探测到的目标 JDK 版本 */
        String jdkVersion,
        /** 构建工具标识（MAVEN） */
        String buildTool,
        /** 双螺旋索引状态 */
        String indexStatus,
        /** 最近一次索引失败原因 */
        String indexError,
        /** 仓库内源码与配置文件数量 */
        int fileCount,
        /** AST 解析出的符号节点总数 */
        int symbolCount,
        /** 最近一次索引完成时间 */
        LocalDateTime indexedAt,
        /** 导入人用户 ID */
        Long createdBy,
        /** 导入人展示昵称 */
        String createdByNickname,
        /** 仓库导入时间 */
        LocalDateTime createdAt
) {
}
