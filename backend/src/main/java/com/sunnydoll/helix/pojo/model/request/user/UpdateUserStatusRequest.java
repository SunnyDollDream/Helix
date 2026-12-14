package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotNull;

/**
 * 管理员启用或禁用成员账号请求体。
 *
 * @param enabled 账号启用状态（{@code true} 启用，{@code false} 禁用）
 */
public record UpdateUserStatusRequest(
        /** 账号启用状态（true 启用，false 禁用） */
        @NotNull(message = "状态不能为空") Boolean enabled
) {
}
