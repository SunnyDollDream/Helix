package com.sunnydoll.helix.pojo.model.result.task;

import java.time.LocalDateTime;

/**
 * Agent 执行轨迹回放视图项。
 *
 * @param id               轨迹 ID
 * @param taskId           任务 ID
 * @param stepOrder        顺序步骤号
 * @param roundNo          所属修复轮次
 * @param agentRole        Agent 角色标识
 * @param modelName        模型名称
 * @param promptSummary    裁剪后的输入摘要
 * @param outputJson       裁剪后的模型输出
 * @param promptTokens     Prompt Token 消耗
 * @param completionTokens Completion Token 消耗
 * @param totalTokens      总 Token 消耗
 * @param latencyMs        调用耗时（毫秒）
 * @param success          是否成功
 * @param errorMessage     失败异常摘要
 * @param createdAt        记录时间
 */
public record TaskTraceResult(
        /** 轨迹 ID */
        Long id,
        /** 任务 ID */
        Long taskId,
        /** 顺序步骤号 */
        int stepOrder,
        /** 所属修复轮次 */
        int roundNo,
        /** Agent 角色标识 */
        String agentRole,
        /** 模型名称 */
        String modelName,
        /** 裁剪后的输入摘要 */
        String promptSummary,
        /** 裁剪后的模型输出 */
        String outputJson,
        /** Prompt Token 消耗 */
        int promptTokens,
        /** Completion Token 消耗 */
        int completionTokens,
        /** 总 Token 消耗 */
        int totalTokens,
        /** 调用耗时（毫秒） */
        long latencyMs,
        /** 是否成功 */
        boolean success,
        /** 失败异常摘要 */
        String errorMessage,
        /** 记录时间 */
        LocalDateTime createdAt
) {
}
