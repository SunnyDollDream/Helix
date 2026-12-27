package com.sunnydoll.helix.pojo.model.result.activity;

/**
 * 团队成员今日与历史累计 Token 用量统计视图（供工作台动态抽屉及成员筛选器使用）。
 *
 * @param userId             成员用户主键 ID
 * @param username           登录用户名
 * @param nickname           展示昵称
 * @param role               用户角色（{@code ADMIN} / {@code MEMBER}）
 * @param todayUsedTokens    今日有效统计窗口内已消耗 Token 总量
 * @param dailyTokenLimit    每日 Token 额度上限（小于等于 0 或管理员视为不限）
 * @param totalUsedTokens    历史累计已结算总 Token 消耗
 * @param totalTaskCount     历史发起维护任务总数
 * @param completedTaskCount 历史达到 COMPLETED 完成态的任务总数
 */
public record MemberUsageStatResult(
        /** 成员用户主键 ID */
        Long userId,
        /** 登录用户名 */
        String username,
        /** 展示昵称 */
        String nickname,
        /** 用户角色（ADMIN / MEMBER） */
        String role,
        /** 今日有效统计窗口内已消耗 Token 总量 */
        long todayUsedTokens,
        /** 每日 Token 额度上限 */
        long dailyTokenLimit,
        /** 历史累计已结算总 Token 消耗 */
        long totalUsedTokens,
        /** 历史发起维护任务总数 */
        int totalTaskCount,
        /** 历史已完成维护任务数 */
        int completedTaskCount
) {
}
