package com.sunnydoll.helix.pojo.model.result.user;

import java.time.LocalDateTime;

public record UserSummaryResult(
        Long id,
        String username,
        String nickname,
        String role,
        boolean enabled,
        long todayUsedTokens,
        long dailyTokenLimit,
        boolean quotaExceeded,
        LocalDateTime quotaResetAt,
        LocalDateTime createdAt
) {
}
