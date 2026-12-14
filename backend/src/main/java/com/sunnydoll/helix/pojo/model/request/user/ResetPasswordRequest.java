package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理员重置成员密码请求体。
 *
 * @param newPassword 重置后的新明文密码（6~64 位）
 */
public record ResetPasswordRequest(
        /** 重置后的新明文密码（6~64 位） */
        @NotBlank(message = "新密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度需在 6 到 64 位之间")
        String newPassword
) {
}
