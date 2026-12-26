package com.sunnydoll.helix.pojo.model.request.task;

/**
 * 基于合并冲突一键发起 AI 智能冲突消解子任务（{@code CONFLICT_RESOLVE}）的请求参数。
 *
 * @param modelPreset 可选模型预设覆盖（{@code PRO} / {@code FLASH}，留空沿用源任务模型预设）
 */
public record ResolveConflictRequest(
        /** 可选模型预设覆盖（PRO / FLASH，留空沿用源任务模型预设） */
        String modelPreset
) {
}
