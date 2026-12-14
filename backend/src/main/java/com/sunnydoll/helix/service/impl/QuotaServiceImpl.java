package com.sunnydoll.helix.service.impl;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.QuotaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 成员每日 Token 额度结算与校验实现类。
 */
@Service
@RequiredArgsConstructor
public class QuotaServiceImpl implements QuotaService {

    private final SysUserMapper sysUserMapper;

    /**
     * 汇总用户在 {@code max(今日 00:00, quota_reset_at)} 之后已终态任务的 Token 消耗总量。
     *
     * @param user 目标用户实体
     * @return 当日有效窗口内已结算 Token 数
     */
    @Override
    public long getTodayUsedTokens(SysUser user) {
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime windowStart = todayStart;
        // 统计起点取 max(今日 00:00, quota_reset_at)：管理员当日手工清零后仅累计清零之后结算的任务
        if (user.getQuotaResetAt() != null && user.getQuotaResetAt().isAfter(todayStart)) {
            windowStart = user.getQuotaResetAt();
        }
        // 仅汇总已进入终态的任务 Token（运行中任务不中途打断，在完结后统一结算）
        return sysUserMapper.sumSettledTokensSince(user.getId(), windowStart);
    }

    /**
     * 判断用户当日已结算 Token 是否达到上限；ADMIN 或上限配置为非正数时不限制。
     *
     * @param user 目标用户实体
     * @return true 表示已超额
     */
    @Override
    public boolean isQuotaExceeded(SysUser user) {
        if (user.isAdmin() || user.getDailyTokenLimit() == null || user.getDailyTokenLimit() <= 0) {
            return false;
        }
        return getTodayUsedTokens(user) >= user.getDailyTokenLimit();
    }

    /**
     * 发起新任务前的额度准入断言；超额时抛出 {@code ResultEnum.QUOTA_EXCEEDED} 异常并携带用量明细。
     *
     * @param user 拟发起任务的用户实体
     */
    @Override
    public void assertQuotaAvailable(SysUser user) {
        if (user.isAdmin() || user.getDailyTokenLimit() == null || user.getDailyTokenLimit() <= 0) {
            return;
        }
        long used = getTodayUsedTokens(user);
        long limit = user.getDailyTokenLimit();
        if (used >= limit) {
            throw new HelixBaseException(
                    ResultEnum.QUOTA_EXCEEDED,
                    String.format("今日 Token 额度已用完（%d / %d），请联系管理员重置额度", used, limit),
                    Map.of("usedTokens", used, "dailyTokenLimit", limit)
            );
        }
    }
}
