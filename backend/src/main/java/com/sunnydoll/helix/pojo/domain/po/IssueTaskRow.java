package com.sunnydoll.helix.pojo.domain.po;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Issue 关联维护任务的联表查询投影对象（用于组装 Issue 卡片的协作者防撞车徽章）。
 */
@Data
public class IssueTaskRow {

    /** 关联的仓库 Issue 编号 */
    private Integer issueNumber;

    /** 维护任务主键 ID */
    private Long taskId;

    /** 维护任务当前状态枚举值 */
    private String status;

    /** 任务发起人用户 ID */
    private Long ownerUserId;

    /** 任务发起人昵称 */
    private String ownerNickname;

    /** 若已推送建 PR，则记录对应 Pull Request 链接 */
    private String prUrl;

    /** 任务最近更新时间 */
    private LocalDateTime updatedAt;
}
