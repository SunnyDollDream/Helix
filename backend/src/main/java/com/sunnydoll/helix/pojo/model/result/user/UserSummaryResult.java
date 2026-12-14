package com.sunnydoll.helix.pojo.model.result.user;

import java.time.LocalDateTime;

/**
 * 团队成员管理列表与详情视图。
 *
 * @param id              用户主键 ID
 * @param username        登录用户名
 * @param nickname        展示昵称
 * @param role            用户角色（{@code ADMIN} / {@code MEMBER}）
 * @param enabled         账号是否启用
 * @param todayUsedTokens 今日有效统计窗口内已消耗 Token 总量
 * @param dailyTokenLimit 每日 Token 额度上限
 * @param quotaExceeded   当前是否已达到或超出每日配额上限
 * @param quotaResetAt    管理员最近一次手工清零今日已用额度的基线时间（未清零过则为 null）
 * @param createdAt       账号创建时间
 */
public record UserSummaryResult(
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
        boolean quotaExceeded,
        /** 管理员最近一次手工清零今日已用额度的基线时间 */
        LocalDateTime quotaResetAt,
        /** 账号创建时间 */
        LocalDateTime createdAt
) {
}
