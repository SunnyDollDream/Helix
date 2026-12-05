package com.sunnydoll.helix.pojo.model.request.user;

import jakarta.validation.constraints.NotNull;

public record UpdateQuotaRequest(
        @NotNull(message = "每日 Token 上限不能为空") Long dailyTokenLimit
) {
}
