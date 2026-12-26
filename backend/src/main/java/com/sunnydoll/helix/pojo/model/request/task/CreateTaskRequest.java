package com.sunnydoll.helix.pojo.model.request.task;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 手动发起维护任务请求体（{@code POST /api/tasks}）。
 *
 * @param repoId          目标代码仓库 ID
 * @param title           任务标题（最长 255 字符）
 * @param taskType        任务类型（{@code DIAGNOSE_ONLY} / {@code TEST_GEN} / {@code AUTO_REPAIR}，留空默认 {@code AUTO_REPAIR}）
 * @param description     缺陷现象或维护需求详细描述
 * @param modelPreset     可选模型预设（{@code PRO} / {@code FLASH}，留空使用全局默认配置）
 * @param requireApproval 是否强制开启修改前人工确认
 * @param maxRepairRounds 可选最大自动修复轮次（留空使用全局默认配置）
 */
public record CreateTaskRequest(
        /** 目标代码仓库 ID */
        @NotNull(message = "仓库 ID 不能为空")
        Long repoId,
        /** 任务标题 */
        @NotBlank(message = "任务标题不能为空")
        @Size(max = 255, message = "任务标题不能超过 255 字符")
        String title,
        /** 任务类型（DIAGNOSE_ONLY / TEST_GEN / AUTO_REPAIR） */
        String taskType,
        /** 缺陷现象或维护需求详细描述 */
        @NotBlank(message = "任务描述不能为空")
        String description,
        /** 可选模型预设（PRO / FLASH） */
        String modelPreset,
        /** 是否强制开启修改前人工确认 */
        Boolean requireApproval,
        /** 可选最大自动修复轮次 */
        Integer maxRepairRounds
) {
}
