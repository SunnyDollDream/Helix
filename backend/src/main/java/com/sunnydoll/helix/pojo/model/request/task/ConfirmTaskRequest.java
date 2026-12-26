package com.sunnydoll.helix.pojo.model.request.task;

import jakarta.validation.constraints.NotBlank;

/**
 * 高风险任务人工审批或打回重规划请求体（{@code POST /api/tasks/{id}/confirm}）。
 *
 * @param action  审批动作（{@code APPROVE} 批准继续实施，{@code REJECT} 打回附意见重规划）
 * @param comment 审批说明或打回修改意见
 */
public record ConfirmTaskRequest(
        /** 审批动作（APPROVE / REJECT） */
        @NotBlank(message = "审批动作不能为空（APPROVE 或 REJECT）")
        String action,
        /** 审批说明或打回修改意见 */
        String comment
) {
}
