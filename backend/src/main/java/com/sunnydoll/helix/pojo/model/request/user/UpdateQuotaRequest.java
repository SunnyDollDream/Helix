package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotNull;

/**
 * 管理员调整成员每日 Token 上限请求体。
 *
 * @param dailyTokenLimit 新的每日 Token 消耗上限（需大于 0）
 */
public record UpdateQuotaRequest(
        /** 新的每日 Token 消耗上限（需大于 0） */
        @NotNull(message = "每日 Token 上限不能为空") Long dailyTokenLimit
) {
}
