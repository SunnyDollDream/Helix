package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.mapper.ActivityLogMapper;
import com.sunnydoll.helix.mapper.MaintenanceTaskMapper;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.ActivityLog;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.activity.ActivityItemResult;
import com.sunnydoll.helix.pojo.model.result.activity.MemberUsageStatResult;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.QuotaService;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 团队操作动态审计与成员用量统计服务实现类。
 */
@Service
@RequiredArgsConstructor
public class ActivityServiceImpl implements ActivityService {

    private final ActivityLogMapper activityLogMapper;
    private final SysUserMapper sysUserMapper;
    private final MaintenanceTaskMapper maintenanceTaskMapper;
    private final QuotaService quotaService;

    /**
     * 持久化一条团队操作动态；扩展详情对象通过 {@link JsonUtils#toJsonSafe(Object)} 安全序列化为 JSON 存储。
     *
     * @param userId      操作者 ID
     * @param actionType  动作类型
     * @param repoId      关联仓库 ID（可为 null）
     * @param taskId      关联任务 ID（可为 null）
     * @param issueNumber 关联 Issue 编号（可为 null）
     * @param summary     操作摘要文案
     * @param detail      扩展详情对象（可为 null）
     */
    @Override
    public void record(Long userId,
                       String actionType,
                       Long repoId,
                       Long taskId,
                       Integer issueNumber,
                       String summary,
                       Object detail) {
        ActivityLog log = new ActivityLog();
        log.setUserId(userId);
        log.setActionType(actionType);
        log.setRepoId(repoId);
        log.setTaskId(taskId);
        log.setIssueNumber(issueNumber);
        log.setSummary(summary);
        log.setDetailJson(JsonUtils.toJsonSafe(detail));
        log.setCreatedAt(LocalDateTime.now());
        activityLogMapper.insert(log);
    }

    /**
     * 查询最近的团队动态，并一次性批量查询关联用户信息避免 N+1 查询。
     *
     * @param userId     成员筛选条件（可选）
     * @param repoId     仓库筛选条件（可选）
     * @param actionType 动作类型筛选条件（可选）
     * @param limit      返回条数上限（自动裁剪至 1~200）
     * @return 动态列表响应
     */
    @Override
    public CommonResult<List<ActivityItemResult>> listRecent(Long userId, Long repoId, String actionType, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        LambdaQueryWrapper<ActivityLog> wrapper = new LambdaQueryWrapper<ActivityLog>()
                .eq(userId != null, ActivityLog::getUserId, userId)
                .eq(repoId != null, ActivityLog::getRepoId, repoId)
                .eq(actionType != null && !actionType.isBlank(), ActivityLog::getActionType, actionType)
                .orderByDesc(ActivityLog::getId)
                .last("LIMIT " + safeLimit);

        List<ActivityLog> logs = activityLogMapper.selectList(wrapper);
        if (logs.isEmpty()) {
            return CommonResult.success(List.of());
        }

        // 去重后的操作人 ID 集合，用于一次性 IN 查询避免逐条回查用户表引发 N+1 问题
        Set<Long> userIds = logs.stream().map(ActivityLog::getUserId).collect(Collectors.toSet());
        // 操作人用户 ID -> 用户实体查表（用于拼装用户名与昵称）
        Map<Long, SysUser> userMap = sysUserMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));

        List<ActivityItemResult> result = logs.stream().map(item -> {
            SysUser actor = userMap.get(item.getUserId());
            return new ActivityItemResult(
                    item.getId(),
                    item.getUserId(),
                    actor != null ? actor.getUsername() : "unknown",
                    actor != null ? actor.getNickname() : "Unknown",
                    item.getActionType(),
                    item.getRepoId(),
                    item.getTaskId(),
                    item.getIssueNumber(),
                    item.getSummary(),
                    item.getDetailJson(),
                    item.getCreatedAt()
            );
        }).toList();
        return CommonResult.success(result);
    }

    /**
     * 汇总全部团队成员的今日已结算 Token、每日配额上限、历史累计 Token 及任务完成数。
     *
     * @return 按今日与历史累计 Token 降序排列的成员用量统计列表
     */
    @Override
    public CommonResult<List<MemberUsageStatResult>> listMemberUsageStats() {
        List<SysUser> users = sysUserMapper.selectList(
                new LambdaQueryWrapper<SysUser>().orderByAsc(SysUser::getId));
        if (users.isEmpty()) {
            return CommonResult.success(List.of());
        }

        // 一次性拉取任务表核心字段按发起人累加历史 Token 与任务数量，避免按用户循环查库
        List<MaintenanceTask> allTasks = maintenanceTaskMapper.selectList(
                new LambdaQueryWrapper<MaintenanceTask>()
                        .select(MaintenanceTask::getCreatedBy,
                                MaintenanceTask::getStatus,
                                MaintenanceTask::getTotalTokens));
        // 成员用户 ID -> 历史累计总 Token 累加表
        Map<Long, Long> totalTokensByUser = new HashMap<>();
        // 成员用户 ID -> 历史发起任务总数统计表
        Map<Long, Integer> totalTasksByUser = new HashMap<>();
        // 成员用户 ID -> 历史 COMPLETED 已完成任务数统计表
        Map<Long, Integer> completedTasksByUser = new HashMap<>();

        for (MaintenanceTask task : allTasks) {
            Long creatorId = task.getCreatedBy();
            if (creatorId == null) {
                continue;
            }
            long tokens = task.getTotalTokens() != null ? task.getTotalTokens() : 0L;
            totalTokensByUser.merge(creatorId, tokens, Long::sum);
            totalTasksByUser.merge(creatorId, 1, Integer::sum);
            if (TaskStatusEnum.COMPLETED.name().equals(task.getStatus())) {
                completedTasksByUser.merge(creatorId, 1, Integer::sum);
            }
        }

        List<MemberUsageStatResult> stats = users.stream()
                .map(user -> {
                    long todayUsed = quotaService.getTodayUsedTokens(user);
                    long limit = user.getDailyTokenLimit() != null ? user.getDailyTokenLimit() : 0L;
                    return new MemberUsageStatResult(
                            user.getId(),
                            user.getUsername(),
                            user.getNickname(),
                            user.getRole(),
                            todayUsed,
                            limit,
                            totalTokensByUser.getOrDefault(user.getId(), 0L),
                            totalTasksByUser.getOrDefault(user.getId(), 0),
                            completedTasksByUser.getOrDefault(user.getId(), 0)
                    );
                })
                .sorted(Comparator.comparingLong(MemberUsageStatResult::todayUsedTokens).reversed()
                        .thenComparing(Comparator.comparingLong(MemberUsageStatResult::totalUsedTokens).reversed())
                        .thenComparingLong(MemberUsageStatResult::userId))
                .toList();
        return CommonResult.success(stats);
    }
}
