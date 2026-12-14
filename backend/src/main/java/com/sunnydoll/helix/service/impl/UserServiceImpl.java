package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.request.user.CreateUserRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.user.UserSummaryResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.RoleEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.QuotaService;
import com.sunnydoll.helix.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 协作者账号与每日 Token 额度管理服务实现类。
 */
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final QuotaService quotaService;
    private final ActivityService activityService;
    private final HelixProperties properties;

    /**
     * 按 ID 升序查询全部成员并附带实时当日 Token 消耗状态。
     *
     * @return 成员摘要列表
     */
    @Override
    public CommonResult<List<UserSummaryResult>> listAll() {
        List<SysUser> users = sysUserMapper.selectList(
                new LambdaQueryWrapper<SysUser>().orderByAsc(SysUser::getId));
        return CommonResult.success(users.stream().map(this::toSummary).toList());
    }

    /**
     * 校验用户名唯一性后创建新成员；未指定额度时，ADMIN 默认不限（-1），MEMBER 继承全局默认每日上限。
     *
     * @param operatorId 管理员 ID
     * @param request    新建成员参数
     * @return 新建成员摘要
     */
    @Override
    public CommonResult<UserSummaryResult> createUser(Long operatorId, CreateUserRequest request) {
        String username = request.username().trim();
        Long existing = sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (existing != null && existing > 0) {
            throw new HelixBaseException(ResultEnum.CONFLICT, "用户名已存在: " + username);
        }

        RoleEnum role = parseRole(request.role());
        long limit;
        if (request.dailyTokenLimit() != null) {
            limit = request.dailyTokenLimit();
        } else {
            // 未显式指定额度时，管理员默认不限（-1），普通成员继承系统配置的默认每日上限
            limit = role == RoleEnum.ADMIN ? -1L : properties.getQuota().getDefaultDailyTokenLimit();
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setNickname(request.nickname().trim());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(role.name());
        user.setEnabled(true);
        user.setDailyTokenLimit(limit);
        user.setCreatedBy(operatorId);
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.insert(user);

        activityService.record(operatorId, "CREATE_USER", null, null, null,
                "创建协作者账号 " + user.getNickname() + " (" + user.getUsername() + ")",
                Map.of("targetUserId", user.getId(), "role", user.getRole(), "dailyTokenLimit", limit));
        return CommonResult.success(toSummary(user));
    }

    /**
     * 切换成员账号启禁用状态并写入操作动态；拒绝管理员禁用自身账号。
     *
     * @param operatorId   管理员 ID
     * @param targetUserId 目标用户 ID
     * @param enabled      启禁用标志
     * @return 更新后的成员摘要
     */
    @Override
    public CommonResult<UserSummaryResult> updateStatus(Long operatorId, Long targetUserId, boolean enabled) {
        if (operatorId.equals(targetUserId) && !enabled) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "管理员不能禁用自己的账号");
        }
        SysUser user = requireUser(targetUserId);
        user.setEnabled(enabled);
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        activityService.record(operatorId, "UPDATE_USER_STATUS", null, null, null,
                (enabled ? "启用" : "禁用") + "账号 " + user.getNickname(),
                Map.of("targetUserId", user.getId(), "enabled", enabled));
        return CommonResult.success(toSummary(user));
    }

    /**
     * 管理员强制重置指定成员密码并记录团队审计动态。
     *
     * @param operatorId   管理员 ID
     * @param targetUserId 目标用户 ID
     * @param newPassword  新明文密码
     * @return 操作结果
     */
    @Override
    public CommonResult<Void> resetPassword(Long operatorId, Long targetUserId, String newPassword) {
        SysUser user = requireUser(targetUserId);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        activityService.record(operatorId, "RESET_USER_PASSWORD", null, null, null,
                "重置账号密码：" + user.getNickname(),
                Map.of("targetUserId", user.getId()));
        return CommonResult.success();
    }

    /**
     * 更新成员每日 Token 额度上限（允许 -1 表示不限或非负整数）并记录团队审计动态。
     *
     * @param operatorId      管理员 ID
     * @param targetUserId    目标用户 ID
     * @param dailyTokenLimit 新上限值
     * @return 更新后的成员摘要
     */
    @Override
    public CommonResult<UserSummaryResult> updateQuota(Long operatorId, Long targetUserId, long dailyTokenLimit) {
        if (dailyTokenLimit < -1) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "每日 Token 上限必须为 -1（不限）或非负整数");
        }
        SysUser user = requireUser(targetUserId);
        user.setDailyTokenLimit(dailyTokenLimit);
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        activityService.record(operatorId, "UPDATE_USER_QUOTA", null, null, null,
                "调整 " + user.getNickname() + " 每日 Token 上限为 " + (dailyTokenLimit <= 0 ? "不限" : dailyTokenLimit),
                Map.of("targetUserId", user.getId(), "dailyTokenLimit", dailyTokenLimit));
        return CommonResult.success(toSummary(user));
    }

    /**
     * 将成员 {@code quota_reset_at} 推进至当前时刻，使统计窗口从此刻重新累计，立即恢复其发起新任务能力。
     *
     * @param operatorId   管理员 ID
     * @param targetUserId 目标用户 ID
     * @return 重置后的成员摘要
     */
    @Override
    public CommonResult<UserSummaryResult> resetTodayQuota(Long operatorId, Long targetUserId) {
        SysUser user = requireUser(targetUserId);
        LocalDateTime now = LocalDateTime.now();
        user.setQuotaResetAt(now);
        user.setUpdatedAt(now);
        sysUserMapper.updateById(user);

        activityService.record(operatorId, "RESET_USER_QUOTA", null, null, null,
                "重置 " + user.getNickname() + " 的今日 Token 额度",
                Map.of("targetUserId", user.getId(), "quotaResetAt", now.toString()));
        return CommonResult.success(toSummary(user));
    }

    /**
     * 按主键加载用户实体，不存在时统一抛出 NOT_FOUND 业务异常。
     *
     * @param userId 目标用户 ID
     * @return 用户持久化实体
     */
    private SysUser requireUser(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "用户不存在: " + userId);
        }
        return user;
    }

    /**
     * 解析角色字符串为 {@link RoleEnum}，留空时默认回退为 {@code MEMBER}。
     *
     * @param raw 原始角色字符串
     * @return 角色枚举
     */
    private RoleEnum parseRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return RoleEnum.MEMBER;
        }
        try {
            return RoleEnum.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "无效角色类型: " + raw);
        }
    }

    /**
     * 将用户实体组装为成员管理列表摘要视图，并附加实时额度统计结果。
     *
     * @param user 用户持久化实体
     * @return 成员摘要视图
     */
    private UserSummaryResult toSummary(SysUser user) {
        long used = quotaService.getTodayUsedTokens(user);
        long limit = user.getDailyTokenLimit() != null ? user.getDailyTokenLimit() : -1L;
        return new UserSummaryResult(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                Boolean.TRUE.equals(user.getEnabled()),
                used,
                limit,
                quotaService.isQuotaExceeded(user),
                user.getQuotaResetAt(),
                user.getCreatedAt()
        );
    }
}
