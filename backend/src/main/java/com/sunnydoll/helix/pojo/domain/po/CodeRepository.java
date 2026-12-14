package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 已导入 Java 代码仓库持久化实体（对应 {@code code_repository} 表）。
 */
@Data
@TableName("code_repository")
public class CodeRepository {

    /** 主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 仓库展示名称 */
    private String name;

    /** 托管平台类型（GITHUB / LOCAL_DEMO / GITLAB / GITEE） */
    private String platformType;

    /** 规范化后的仓库地址（内置靶场固定为 LOCAL_DEMO） */
    private String repoUrl;

    /** 远端仓库所属组织/用户名 */
    private String ownerName;

    /** 远端仓库短名称（slug） */
    private String repoSlug;

    /** 基线默认分支名（如 main） */
    private String defaultBranch;

    /** 服务端本地基础镜像仓库绝对路径 */
    private String localBasePath;

    /** 当前基线 HEAD 提交的完整 Commit Hash */
    private String lastCommitHash;

    /** 从 pom.xml 探测到的目标 JDK 版本 */
    private String jdkVersion;

    /** 项目构建工具（当前固定为 MAVEN） */
    private String buildTool;

    /** 仓库静态画像摘要 JSON（RepoProfile） */
    private String repoProfileJson;

    /** 代码与演进索引状态（PENDING / INDEXING / READY / FAILED） */
    private String indexStatus;

    /** 最近一次索引失败的错误信息 */
    private String indexError;

    /** 过滤无效目录后的源码文件总数 */
    private Integer fileCount;

    /** JavaParser 提取的 AST 符号节点总数 */
    private Integer symbolCount;

    /** 最近一次完成索引的时间 */
    private LocalDateTime indexedAt;

    /** 导入该仓库的管理员 ID */
    private Long createdBy;

    /** 导入时间 */
    private LocalDateTime createdAt;

    /** 最近更新时间 */
    private LocalDateTime updatedAt;
}
