package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 持久化 SSE 实时事件日志表实体（对应 {@code task_event_log}）。
 */
@Data
@TableName("task_event_log")
public class TaskEventLog {

    /** 事件日志自增主键 ID（用作 SSE Event ID 实现断线增量重放） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联维护任务 ID */
    private Long taskId;

    /** SSE 事件类型（STATE_CHANGED / AGENT_STARTED / AGENT_COMPLETED / TOOL_CALLED / TOOL_RESULT / SANDBOX_LOG / DIFF_UPDATED / HUMAN_CONFIRM_REQUIRED） */
    private String eventType;

    /** 事件 JSON 载荷 */
    private String payloadJson;

    /** 事件写入时间戳 */
    private LocalDateTime createdAt;
}
