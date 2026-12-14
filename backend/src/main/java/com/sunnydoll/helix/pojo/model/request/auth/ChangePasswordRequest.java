package com.sunnydoll.helix.pojo.model.request.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 当前用户自助修改密码请求体。
 *
 * @param oldPassword 原登录密码
 * @param newPassword 新登录密码（6~64 位）
 */
public record ChangePasswordRequest(
        /** 原登录密码 */
        @NotBlank(message = "原密码不能为空") String oldPassword,
        /** 新登录密码（6~64 位） */
        @NotBlank(message = "新密码不能为空") @Size(min = 6, max = 64, message = "新密码长度需在 6 到 64 位之间") String newPassword
) {
}
