package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.mapper.ActivityLogMapper;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.ActivityLog;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.activity.ActivityItemResult;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 团队操作动态审计服务实现类。
 */
@Service
@RequiredArgsConstructor
public class ActivityServiceImpl implements ActivityService {

    private final ActivityLogMapper activityLogMapper;
    private final SysUserMapper sysUserMapper;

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
}
