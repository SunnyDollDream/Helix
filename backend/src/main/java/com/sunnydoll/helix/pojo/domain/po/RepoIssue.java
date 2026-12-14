package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Git 仓库 Issue 缓存持久化实体（对应 {@code repo_issue} 表）。
 */
@Data
@TableName("repo_issue")
public class RepoIssue {

    /** 主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 仓库内唯一 Issue 编号（#number） */
    private Integer issueNumber;

    /** Issue 标题 */
    private String title;

    /** Issue 正文内容（Markdown） */
    private String body;

    /** Issue 状态（open / closed） */
    private String state;

    /** Issue 提交者登录名 */
    private String authorLogin;

    /** 标签名称数组 JSON */
    private String labelsJson;

    /** 前 N 条关键评论摘要数组 JSON */
    private String commentsJson;

    /** 评论总数 */
    private Integer commentCount;

    /** Issue 远端页面链接（离线靶场为 local:// 占位地址） */
    private String htmlUrl;

    /** Issue 在远端平台的最近更新时间 */
    private LocalDateTime issueUpdatedAt;

    /** 本系统最近一次同步入库的时间 */
    private LocalDateTime syncedAt;
}
