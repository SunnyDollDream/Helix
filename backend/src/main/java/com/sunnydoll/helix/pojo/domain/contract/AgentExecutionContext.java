package com.sunnydoll.helix.pojo.domain.contract;

import lombok.Data;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单次维护任务执行期间在编排器、Agent、Advisor 与查询改写之间传递的共享运行时上下文。
 */
@Data
public class AgentExecutionContext {

    /** 当前维护任务 ID */
    private final Long taskId;

    /** 目标代码仓库 ID */
    private final Long repoId;

    /** 任务发起人用户 ID（用于 Trace 与成员 Token 消耗归因） */
    private final Long userId;

    /** 模型预设档位（PRO / FLASH） */
    private final String modelPreset;

    /** 单任务允许的最大 LLM 调用总次数硬熔断上限 */
    private final int maxLlmCalls;

    /** 任务取消标志位（用户取消任务时置为 true 以即时中止后续模型调用） */
    private final AtomicBoolean cancelFlag;

    /** 任务内单调递增的步骤序号生成器（写入 agent_execution_trace.step_order） */
    private final AtomicInteger stepCounter = new AtomicInteger(0);

    /** 任务内累计实际发起的 LLM 调用次数计数器 */
    private final AtomicInteger llmCallCounter = new AtomicInteger(0);

    /** 当前执行中的 Agent 角色标识（如 DIAGNOSIS / PLANNER / CODER_REPAIR / REVIEWER / QUERY_REWRITER） */
    private volatile String currentRole = "SYSTEM";

    /** 当前所处的实施/修复迭代轮次（分析与规划阶段为 0） */
    private volatile int currentRound = 0;

    /**
     * 获取下一个顺序步骤编号（从 1 开始递增）。
     *
     * @return 新的步骤编号
     */
    public int nextStepOrder() {
        return stepCounter.incrementAndGet();
    }

    /**
     * 递增并返回当前任务累计 LLM 调用次数。
     *
     * @return 递增后的调用次数
     */
    public int incrementLlmCalls() {
        return llmCallCounter.incrementAndGet();
    }

    /**
     * 检查当前任务是否已被用户取消。
     *
     * @return true 表示任务已取消
     */
    public boolean isCancelled() {
        return cancelFlag != null && cancelFlag.get();
    }
}
