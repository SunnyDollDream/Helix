package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Agent 调用全链路执行轨迹表实体（对应 {@code agent_execution_trace}，由 Spring AI CallAdvisor 采集）。
 */
@Data
@TableName("agent_execution_trace")
public class AgentExecutionTrace {

    /** 轨迹主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联维护任务 ID */
    private Long taskId;

    /** 任务发起人用户 ID（用于成员 Token 统计归因） */
    private Long userId;

    /** 任务内顺序步骤号 */
    private Integer stepOrder;

    /** 所属修改/修复轮次编号（分析/规划阶段为 0） */
    private Integer roundNo;

    /** Agent 角色标识（DIAGNOSIS / PLANNER / CODER_REPAIR / REVIEWER / QUERY_REWRITER / GLOSSARY_EXTRACTOR） */
    private String agentRole;

    /** 本次实际调用的模型名称 */
    private String modelName;

    /** 裁剪后的 Prompt 输入摘要 */
    private String promptSummary;

    /** 裁剪后的模型输出文本或结构化 JSON */
    private String outputJson;

    /** 本次调用消耗的 Prompt Token 数 */
    private Integer promptTokens;

    /** 本次调用消耗的 Completion Token 数 */
    private Integer completionTokens;

    /** 本次调用消耗的总 Token 数 */
    private Integer totalTokens;

    /** 本次调用端到端耗时（毫秒） */
    private Long latencyMs;

    /** 本次调用是否成功 */
    private Boolean success;

    /** 调用失败时的异常摘要信息 */
    private String errorMessage;

    /** 轨迹记录写入时间 */
    private LocalDateTime createdAt;
}
