package com.sunnydoll.helix.pojo.model.result.auth;

/**
 * 当前登录用户身份与今日配额信息视图。
 *
 * @param id              用户主键 ID
 * @param username        登录用户名
 * @param nickname        展示昵称
 * @param role            用户角色（{@code ADMIN} / {@code MEMBER}）
 * @param enabled         账号是否启用
 * @param todayUsedTokens 今日有效统计窗口内已消耗 Token 总量
 * @param dailyTokenLimit 每日 Token 额度上限
 * @param quotaExceeded   当前是否已达到或超出每日配额上限
 */
public record CurrentUserResult(
        /** 用户主键 ID */
        Long id,
        /** 登录用户名 */
        String username,
        /** 展示昵称 */
        String nickname,
        /** 用户角色（ADMIN / MEMBER） */
        String role,
        /** 账号是否启用 */
        boolean enabled,
        /** 今日有效统计窗口内已消耗 Token 总量 */
        long todayUsedTokens,
        /** 每日 Token 额度上限 */
        long dailyTokenLimit,
        /** 当前是否已达到或超出每日配额上限 */
        boolean quotaExceeded
) {
}
