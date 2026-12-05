package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.po.SysUser;

/**
 * 成员每日 Token 额度结算与超额校验服务接口。
 * 规则：单次任务仅在进入终态后结算消耗，超额后禁止发起新任务直至次日或管理员手动重置。
 */
public interface QuotaService {

    /**
     * 计算指定用户在当前生效窗口内的已结算 Token 总量。
     * 生效窗口起点取 {@code max(今日 00:00, quota_reset_at)}，仅统计已进入终态的任务。
     *
     * @param user 目标系统用户
     * @return 当前窗口内已结算 Token 总数
     */
    long getTodayUsedTokens(SysUser user);

    /**
     * 判断指定用户当前是否已达到或超过每日 Token 额度上限（ADMIN 或上限 &lt;= 0 恒返回 false）。
     *
     * @param user 目标系统用户
     * @return true 表示已超额，false 表示仍可发起新任务
     */
    boolean isQuotaExceeded(SysUser user);

    /**
     * 校验指定用户是否具备发起新任务的 Token 额度；若已超额则抛出 {@code ResultEnum.QUOTA_EXCEEDED (C0429)} 业务异常。
     *
     * @param user 拟发起新任务的用户
     */
    void assertQuotaAvailable(SysUser user);
}
