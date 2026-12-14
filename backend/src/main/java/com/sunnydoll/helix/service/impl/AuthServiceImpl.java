package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.request.auth.ChangePasswordRequest;
import com.sunnydoll.helix.pojo.model.request.auth.LoginRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.auth.CurrentUserResult;
import com.sunnydoll.helix.pojo.model.result.auth.LoginResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.AuthService;
import com.sunnydoll.helix.service.QuotaService;
import com.sunnydoll.helix.util.JwtUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 认证与个人账号服务实现类。
 */
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final QuotaService quotaService;

    /**
     * 校验凭据与账号启用状态后签发 JWT。
     *
     * @param request 登录请求参数
     * @return 登录令牌及用户当前额度视图
     */
    @Override
    public CommonResult<LoginResult> login(LoginRequest request) {
        SysUser user = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, request.username().trim()));
        // 统一返回模糊错误文案，避免暴露用户名是否存在
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new HelixBaseException(ResultEnum.TOKEN_WRONG, "用户名或密码错误");
        }
        // 已禁用账号禁止签发新令牌
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "该账号已被管理员禁用");
        }
        String token = JwtUtils.generateToken(user);
        return CommonResult.success(new LoginResult(token, toCurrentUserResult(user)));
    }

    /**
     * 加载当前用户详情并实时计算今日已结算 Token 与是否超额。
     *
     * @param userId 当前用户 ID
     * @return 当前用户响应体
     */
    @Override
    public CommonResult<CurrentUserResult> getCurrentUser(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new HelixBaseException(ResultEnum.TOKEN_WRONG, "用户不存在");
        }
        return CommonResult.success(toCurrentUserResult(user));
    }

    /**
     * 验证原密码匹配后，将新密码经 BCrypt 哈希持久化更新。
     *
     * @param userId  当前用户 ID
     * @param request 新旧密码参数
     * @return 操作结果
     */
    @Override
    public CommonResult<Void> changePassword(Long userId, ChangePasswordRequest request) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "用户不存在");
        }
        if (!passwordEncoder.matches(request.oldPassword(), user.getPasswordHash())) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "原密码不正确");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        return CommonResult.success();
    }

    /**
     * 将用户实体转换为当前用户视图，并附带今日实时已用 Token 额度与超额标志。
     *
     * @param user 用户持久化实体
     * @return 当前登录用户视图
     */
    private CurrentUserResult toCurrentUserResult(SysUser user) {
        long used = quotaService.getTodayUsedTokens(user);
        // 未配置上限时统一以 -1 表示不限额
        long limit = user.getDailyTokenLimit() != null ? user.getDailyTokenLimit() : -1L;
        boolean exceeded = quotaService.isQuotaExceeded(user);
        return new CurrentUserResult(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                Boolean.TRUE.equals(user.getEnabled()),
                used,
                limit,
                exceeded
        );
    }
}
