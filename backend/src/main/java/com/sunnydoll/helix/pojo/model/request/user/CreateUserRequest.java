package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理员创建团队成员请求体。
 *
 * @param username        登录用户名（3~32 位字母、数字或 . _ -）
 * @param nickname        展示昵称（最长 64 字符）
 * @param password        初始明文密码（6~64 位）
 * @param role            用户角色（{@code ADMIN} / {@code MEMBER}，留空默认 {@code MEMBER}）
 * @param dailyTokenLimit 每日 Token 额度上限（留空或非法时回退系统默认配额）
 */
public record CreateUserRequest(
        /** 登录用户名（3~32 位字母、数字或 . _ -） */
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9._-]{3,32}$", message = "用户名需为 3~32 位字母、数字或 ._ -")
        String username,

        /** 展示昵称（最长 64 字符） */
        @NotBlank(message = "昵称不能为空")
        @Size(max = 64, message = "昵称不能超过 64 位")
        String nickname,

        /** 初始明文密码（6~64 位） */
        @NotBlank(message = "初始密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度需在 6 到 64 位之间")
        String password,

        /** 用户角色（ADMIN / MEMBER，留空默认 MEMBER） */
        String role,

        /** 每日 Token 额度上限（留空时回退系统默认配额） */
        Long dailyTokenLimit
) {
}
