package com.sunnydoll.helix.pojo.model.result.auth;

/**
 * 登录成功返回视图。
 *
 * @param token 签发的 JWT Bearer Token
 * @param user  当前登录用户的身份与今日配额快照
 */
public record LoginResult(
        /** 签发的 JWT Bearer Token */
        String token,
        /** 当前登录用户的身份与今日配额快照 */
        CurrentUserResult user
) {
}
