package com.sunnydoll.helix.pojo.model.result.auth;

public record LoginResult(
        String token,
        CurrentUserResult user
) {
}
