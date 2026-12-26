package com.sunnydoll.helix.pojo.model.resultEnum;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 维护任务确定性状态机状态枚举。
 */
@Getter
@RequiredArgsConstructor
public enum TaskStatusEnum {
    /** 任务已创建并切出独立隔离分支 */
    CREATED(false),
    /** 诊断分析 Agent 正在执行混合检索与根因定位 */
    ANALYZING(false),
    /** 方案规划 Agent 正在生成修改计划与风险评级 */
    PLANNING(false),
    /** 命中高风险门禁或强制审批，等待发起人或管理员确认 */
    WAITING_CONFIRMATION(false),
    /** 实现与修复 Agent 正在修改源码并编写/补充单元测试 */
    IMPLEMENTING(false),
    /** Docker 无网沙箱正在执行编译、定向单测与回归测试 */
    TESTING(false),
    /** 沙箱验证失败后结合堆栈与 Diff 执行自动修复迭代 */
    REPAIRING(false),
    /** 代码审查 Agent 正在以独立上下文审查最终 Diff 与测试结果 */
    REVIEWING(false),
    /** 自动修复超限、沙箱环境异常或高风险转交人工处理（终态） */
    NEED_HUMAN_REVIEW(true),
    /** 任务完成并产出经验证补丁与审查报告（终态） */
    COMPLETED(true),
    /** 系统异常导致任务终止（终态） */
    FAILED(true),
    /** 任务被用户主动取消（终态） */
    CANCELLED(true);

    /** 是否为任务终态（进入终态后触发 Token 结算并关闭活跃 SSE 流） */
    private final boolean terminal;
}
