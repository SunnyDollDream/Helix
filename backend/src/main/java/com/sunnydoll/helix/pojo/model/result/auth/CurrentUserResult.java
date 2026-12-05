package com.sunnydoll.helix.pojo.model.result.auth;

public record CurrentUserResult(
        Long id,
        String username,
        String nickname,
        String role,
        boolean enabled,
        long todayUsedTokens,
        long dailyTokenLimit,
        boolean quotaExceeded
) {
}
