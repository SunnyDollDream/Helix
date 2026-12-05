package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.user.CreateUserRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.user.UserSummaryResult;

import java.util.List;

/**
 * 管理员专用的协作者账号与每日 Token 额度管理服务接口。
 */
public interface UserService {

    /**
     * 查询全部团队成员列表及各自当日已结算 Token 用量。
     *
     * @return 成员摘要列表
     */
    CommonResult<List<UserSummaryResult>> listAll();

    /**
     * 由管理员新建协作者或管理员账号，并记录团队操作动态。
     *
     * @param operatorId 执行创建的管理员 ID
     * @param request    新账号信息（含角色与可选每日 Token 上限）
     * @return 新建账号的摘要信息
     */
    CommonResult<UserSummaryResult> createUser(Long operatorId, CreateUserRequest request);

    /**
     * 启用或禁用指定成员账号（禁止管理员禁用自身账号）。
     *
     * @param operatorId   操作管理员 ID
     * @param targetUserId 目标用户 ID
     * @param enabled      true 为启用，false 为禁用
     * @return 更新后的成员摘要
     */
    CommonResult<UserSummaryResult> updateStatus(Long operatorId, Long targetUserId, boolean enabled);

    /**
     * 管理员重置指定成员的登录密码。
     *
     * @param operatorId   操作管理员 ID
     * @param targetUserId 目标用户 ID
     * @param newPassword  明文新密码（落库前使用 BCrypt 加密）
     * @return 空数据的成功响应
     */
    CommonResult<Void> resetPassword(Long operatorId, Long targetUserId, String newPassword);

    /**
     * 调整指定成员的每日 Token 额度上限（-1 表示不限）。
     *
     * @param operatorId      操作管理员 ID
     * @param targetUserId    目标用户 ID
     * @param dailyTokenLimit 新的每日 Token 上限
     * @return 更新后的成员摘要
     */
    CommonResult<UserSummaryResult> updateQuota(Long operatorId, Long targetUserId, long dailyTokenLimit);

    /**
     * 手动重置指定成员今日已用 Token 额度（将统计窗口起点更新为当前时间）。
     *
     * @param operatorId   操作管理员 ID
     * @param targetUserId 目标用户 ID
     * @return 重置后的成员摘要（今日已用 Token 归零）
     */
    CommonResult<UserSummaryResult> resetTodayQuota(Long operatorId, Long targetUserId);
}
