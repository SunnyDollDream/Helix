package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.activity.ActivityItemResult;
import com.sunnydoll.helix.pojo.model.result.activity.MemberUsageStatResult;

import java.util.List;

/**
 * 团队操作动态审计服务接口，用于追溯各成员对仓库、任务、审批与额度的关键操作。
 */
public interface ActivityService {

    /**
     * 记录一条团队操作动态至 {@code activity_log} 表。
     *
     * @param userId      操作者用户 ID
     * @param actionType  动作类型编码（如 CREATE_USER、RESET_USER_QUOTA、ISSUE_ONE_CLICK_FIX 等）
     * @param repoId      关联仓库 ID（可选）
     * @param taskId      关联任务 ID（可选）
     * @param issueNumber 关联 Issue 编号（可选）
     * @param summary     面向前端展示的操作摘要文案
     * @param detail      结构化补充信息对象（将序列化为 JSON 存储，可选）
     */
    void record(Long userId,
                String actionType,
                Long repoId,
                Long taskId,
                Integer issueNumber,
                String summary,
                Object detail);

    /**
     * 按可选筛选条件倒序查询最近的团队操作动态列表，并批量补齐操作者昵称信息。
     *
     * @param userId     按成员筛选（可选）
     * @param repoId     按仓库筛选（可选）
     * @param actionType 按动作类型筛选（可选）
     * @param limit      最大返回条数（自动限制在 1~200 之间）
     * @return 团队操作动态列表
     */
    CommonResult<List<ActivityItemResult>> listRecent(Long userId, Long repoId, String actionType, int limit);

    /**
     * 汇总全部团队成员的今日有效窗口 Token 用量与历史累计 Token/任务统计（面向全员开放查看）。
     *
     * @return 按累计 Token 降序排列的成员用量统计列表
     */
    CommonResult<List<MemberUsageStatResult>> listMemberUsageStats();
}
