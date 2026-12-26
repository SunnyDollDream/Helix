package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 受限工具调用审计日志表实体（对应 {@code tool_invocation_log}）。
 */
@Data
@TableName("tool_invocation_log")
public class ToolInvocationLog {

    /** 工具审计记录主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联维护任务 ID */
    private Long taskId;

    /** 关联的 Agent 执行轨迹 ID（可选） */
    private Long traceId;

    /** 发起工具调用的 Agent 角色标识 */
    private String agentRole;

    /** 被调用的工具名称 */
    private String toolName;

    /** 传入工具的参数 JSON 文本 */
    private String argsJson;

    /** 裁剪后的工具返回值摘要 */
    private String resultSummary;

    /** 工具调用是否执行成功 */
    private Boolean success;

    /** 工具执行耗时（毫秒） */
    private Long latencyMs;

    /** 工具调用记录时间 */
    private LocalDateTime createdAt;
}
