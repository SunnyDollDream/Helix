package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 团队操作动态审计持久化实体（对应 {@code activity_log} 表）。
 */
@Data
@TableName("activity_log")
public class ActivityLog {

    /** 主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 操作者用户 ID */
    private Long userId;

    /** 动作类型编码（如 IMPORT_REPO、CREATE_USER、RESET_USER_QUOTA 等） */
    private String actionType;

    /** 关联代码仓库 ID（无关联仓库时为 null） */
    private Long repoId;

    /** 关联维护任务 ID（无关联任务时为 null） */
    private Long taskId;

    /** 关联 Git Issue 编号（无关联 Issue 时为 null） */
    private Integer issueNumber;

    /** 面向团队动态时间线展示的中文操作摘要 */
    private String summary;

    /** 结构化操作详情 JSON */
    private String detailJson;

    /** 操作发生时间 */
    private LocalDateTime createdAt;
}
