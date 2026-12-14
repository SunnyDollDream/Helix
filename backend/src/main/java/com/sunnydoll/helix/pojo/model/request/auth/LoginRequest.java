package com.sunnydoll.helix.pojo.model.request.auth;

import jakarta.validation.constraints.NotBlank;

/**
 * 登录请求体。
 *
 * @param username 登录用户名
 * @param password 明文登录密码
 */
public record LoginRequest(
        /** 登录用户名 */
        @NotBlank(message = "用户名不能为空") String username,
        /** 明文登录密码 */
        @NotBlank(message = "密码不能为空") String password
) {
}
