package com.sunnydoll.helix.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.mapper.TaskEventLogMapper;
import com.sunnydoll.helix.pojo.domain.po.TaskEventLog;
import com.sunnydoll.helix.util.JsonUtils;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * 任务级 SSE 实时事件持久化与多订阅者广播中心（支持断线增量重放与 20 秒心跳防代理断开）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskEventBroadcaster {

    /** 单个 SSE 连接超时时间（60 分钟，匹配 Nginx proxy_read_timeout） */
    private static final long SSE_TIMEOUT_MS = 60L * 60L * 1000L;
    /** 心跳保活发送间隔（秒） */
    private static final long HEARTBEAT_INTERVAL_SECONDS = 20L;

    private final TaskEventLogMapper taskEventLogMapper;

    /** 任务 ID -> 当前在线订阅该任务的 SseEmitter 线程安全集合 */
    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> emittersByTask = new ConcurrentHashMap<>();

    /** 后台守护心跳定时调度器，每 20 秒向所有活跃 SSE 连接发送注释心跳 */
    private final ScheduledExecutorService heartbeatScheduler = createHeartbeatScheduler();

    /**
     * 持久化一条任务事件至 {@code task_event_log} 并向该任务的全部在线 SSE 订阅者实时广播。
     *
     * @param taskId    维护任务 ID
     * @param eventType SSE 事件名称（如 {@code STATE_CHANGED}、{@code TOOL_CALLED}、{@code SANDBOX_LOG}）
     * @param payload   事件数据载荷对象
     * @return 已落库的事件日志实体
     */
    public TaskEventLog publish(Long taskId, String eventType, Object payload) {
        String payloadJson = JsonUtils.toJsonSafe(payload != null ? payload : Map.of());
        TaskEventLog entity = new TaskEventLog();
        entity.setTaskId(taskId);
        entity.setEventType(eventType);
        entity.setPayloadJson(payloadJson);
        entity.setCreatedAt(LocalDateTime.now());
        taskEventLogMapper.insert(entity);

        CopyOnWriteArrayList<SseEmitter> subscribers = emittersByTask.get(taskId);
        if (subscribers != null && !subscribers.isEmpty()) {
            for (SseEmitter emitter : subscribers) {
                sendEventQuietly(taskId, emitter, entity);
            }
        }
        return entity;
    }

    /**
     * 建立任务 SSE 订阅流：先按 {@code afterEventId} 增量补发历史事件；若任务已终态则补发后立即关闭，否则注册长连接。
     *
     * @param taskId       维护任务 ID
     * @param afterEventId 客户端已接收的最后事件 ID（用于断线重连增量补发）
     * @param terminal     当前任务是否已处于终态
     * @return 已初始化的 {@link SseEmitter}
     */
    public SseEmitter subscribe(Long taskId, long afterEventId, boolean terminal) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        // 1. 查询并按自增 ID 升序补发历史持久化事件
        List<TaskEventLog> missedEvents = taskEventLogMapper.selectList(
                new LambdaQueryWrapper<TaskEventLog>()
                        .eq(TaskEventLog::getTaskId, taskId)
                        .gt(TaskEventLog::getId, Math.max(0L, afterEventId))
                        .orderByAsc(TaskEventLog::getId));
        for (TaskEventLog event : missedEvents) {
            if (!sendEventQuietly(taskId, emitter, event)) {
                return emitter;
            }
        }

        // 2. 终态任务历史补发完成后直接优雅关闭流，避免浏览器挂起空连接
        if (terminal) {
            emitter.complete();
            return emitter;
        }

        // 3. 活跃任务注册进广播表，并在断开/超时/异常时可靠摘除
        CopyOnWriteArrayList<SseEmitter> list = emittersByTask.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable cleanup = () -> removeEmitter(taskId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());
        return emitter;
    }

    /**
     * 当任务进入终态时，关闭并清理该任务下的全部活跃 SSE 订阅连接。
     *
     * @param taskId 维护任务 ID
     */
    public void completeTaskStream(Long taskId) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByTask.remove(taskId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 忽略已断开客户端的关闭异常
            }
        }
    }

    /**
     * 容器关闭时优雅停止心跳调度线程。
     */
    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
    }

    /**
     * 向单个订阅者发送格式化 SSE 事件；发送失败时立即摘除失效连接。
     *
     * @param taskId  维护任务 ID
     * @param emitter 目标 SSE 发射器
     * @param event   待发送的事件记录
     * @return 发送成功返回 true，连接已断开返回 false
     */
    private boolean sendEventQuietly(Long taskId, SseEmitter emitter, TaskEventLog event) {
        try {
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(event.getId()))
                    .name(event.getEventType())
                    .data(event.getPayloadJson()));
            return true;
        } catch (IOException | IllegalStateException ex) {
            removeEmitter(taskId, emitter);
            return false;
        }
    }

    /**
     * 从广播表中摘除指定订阅者，并在集合为空时清理任务键防内存泄漏。
     *
     * @param taskId  维护任务 ID
     * @param emitter 待移除的 SSE 发射器
     */
    private void removeEmitter(Long taskId, SseEmitter emitter) {
        emittersByTask.computeIfPresent(taskId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }

    /**
     * 创建并启动后台 SSE 心跳定时调度器，每 20 秒发送一次保活注释帧。
     *
     * @return 定时调度线程池
     */
    private ScheduledExecutorService createHeartbeatScheduler() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "helix-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleAtFixedRate(this::sendHeartbeats,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
        return scheduler;
    }

    /**
     * 向所有活跃 SSE 订阅者发送轻量心跳注释，防止反向代理空闲断流。
     */
    private void sendHeartbeats() {
        for (Map.Entry<Long, CopyOnWriteArrayList<SseEmitter>> entry : emittersByTask.entrySet()) {
            Long taskId = entry.getKey();
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } catch (Exception ex) {
                    removeEmitter(taskId, emitter);
                }
            }
        }
    }
}
