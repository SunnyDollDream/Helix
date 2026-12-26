package com.sunnydoll.helix.pojo.model.request.task;

/**
 * 基于仓库 Issue 一键发起维护任务请求体（{@code POST /api/repos/{id}/issues/{issueNumber}/run}）。
 *
 * @param taskType        任务类型（{@code AUTO_REPAIR} / {@code DIAGNOSE_ONLY} / {@code TEST_GEN}，留空默认 {@code AUTO_REPAIR}）
 * @param modelPreset     可选模型预设（{@code PRO} / {@code FLASH}）
 * @param requireApproval 是否强制开启修改前人工确认
 * @param forceDuplicate  当同 Issue 已有运行中任务时，是否忽略防撞车拦截强制新建
 */
public record RunIssueTaskRequest(
        /** 任务类型（AUTO_REPAIR / DIAGNOSE_ONLY / TEST_GEN） */
        String taskType,
        /** 可选模型预设（PRO / FLASH） */
        String modelPreset,
        /** 是否强制开启修改前人工确认 */
        Boolean requireApproval,
        /** 是否忽略同 Issue 防撞车拦截强制新建 */
        Boolean forceDuplicate
) {
}
