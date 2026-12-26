package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 任务级协作评审留言表实体（对应 {@code task_comment}）。
 */
@Data
@TableName("task_comment")
public class TaskComment {

    /** 留言主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联维护任务 ID */
    private Long taskId;

    /** 发表留言的团队成员用户 ID */
    private Long userId;

    /** 留言正文内容 */
    private String content;

    /** 留言发表时间 */
    private LocalDateTime createdAt;
}
