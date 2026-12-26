package com.sunnydoll.helix.pojo.model.result.task;

import java.time.LocalDateTime;

/**
 * 受限工具调用审计日志视图项。
 *
 * @param id            记录主键 ID
 * @param taskId        任务 ID
 * @param agentRole     发起调用的 Agent 角色
 * @param toolName      工具名称
 * @param argsJson      工具入参 JSON
 * @param resultSummary 工具输出摘要
 * @param success       是否执行成功
 * @param latencyMs     执行耗时（毫秒）
 * @param createdAt     调用时间
 */
public record TaskToolLogResult(
        /** 记录主键 ID */
        Long id,
        /** 任务 ID */
        Long taskId,
        /** 发起调用的 Agent 角色 */
        String agentRole,
        /** 工具名称 */
        String toolName,
        /** 工具入参 JSON */
        String argsJson,
        /** 工具输出摘要 */
        String resultSummary,
        /** 是否执行成功 */
        boolean success,
        /** 执行耗时（毫秒） */
        long latencyMs,
        /** 调用时间 */
        LocalDateTime createdAt
) {
}
