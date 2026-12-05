package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.auth.ChangePasswordRequest;
import com.sunnydoll.helix.pojo.model.request.auth.LoginRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.auth.CurrentUserResult;
import com.sunnydoll.helix.pojo.model.result.auth.LoginResult;

/**
 * 认证与个人账号服务接口（系统关闭公开注册，仅提供登录与个人密码修改）。
 */
public interface AuthService {

    /**
     * 校验用户名密码及启用状态，签发 JWT 访问令牌并返回当前用户信息。
     *
     * @param request 登录请求参数
     * @return 包含 JWT 令牌与当前用户快照的统一响应
     */
    CommonResult<LoginResult> login(LoginRequest request);

    /**
     * 查询当前登录用户的基本信息及当日 Token 额度使用情况。
     *
     * @param userId 当前登录用户 ID
     * @return 当前用户详情与额度状态
     */
    CommonResult<CurrentUserResult> getCurrentUser(Long userId);

    /**
     * 校验原密码后更新当前用户的登录密码。
     *
     * @param userId  当前登录用户 ID
     * @param request 新旧密码请求参数
     * @return 空数据的成功响应
     */
    CommonResult<Void> changePassword(Long userId, ChangePasswordRequest request);
}
