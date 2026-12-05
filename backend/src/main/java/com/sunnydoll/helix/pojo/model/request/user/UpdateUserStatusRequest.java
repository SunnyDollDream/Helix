package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(
        @NotNull(message = "状态不能为空") Boolean enabled
) {
}
