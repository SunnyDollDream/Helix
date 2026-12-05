package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9._-]{3,32}$", message = "用户名需为 3~32 位字母、数字或 ._ -")
        String username,

        @NotBlank(message = "昵称不能为空")
        @Size(max = 64, message = "昵称不能超过 64 位")
        String nickname,

        @NotBlank(message = "初始密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度需在 6 到 64 位之间")
        String password,

        String role,

        Long dailyTokenLimit
) {
}
