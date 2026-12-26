package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 维护任务主表实体（对应 {@code maintenance_task}）。
 */
@Data
@TableName("maintenance_task")
public class MaintenanceTask {

    /** 维护任务主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 目标代码仓库 ID */
    private Long repoId;

    /** 源任务 ID（如 CONFLICT_RESOLVE 关联原修复任务，普通任务为 null） */
    private Long parentTaskId;

    /** 任务标题 */
    private String title;

    /** 任务类型（DIAGNOSE_ONLY / TEST_GEN / AUTO_REPAIR / CONFLICT_RESOLVE） */
    private String taskType;

    /** 维护需求或缺陷详细描述 */
    private String description;

    /** 关联的仓库 Issue 编号（手动任务为 null） */
    private Integer issueNumber;

    /** 关联的仓库 Issue 页面链接 */
    private String issueUrl;

    /** 切出隔离分支所基于的基线分支名 */
    private String baseBranch;

    /** 任务专属隔离 Git 分支名 */
    private String taskBranch;

    /** 任务工作区相对于共享工作目录的路径（如 task-42） */
    private String workspaceRelPath;

    /** 使用的模型档位预设（PRO / FLASH） */
    private String modelPreset;

    /** 用户发起时是否强制开启修改前人工确认 */
    private Boolean requireApproval;

    /** 允许的最大自动修复迭代轮次上限 */
    private Integer maxRepairRounds;

    /** 当前已执行的实施/修复轮次计数 */
    private Integer currentRound;

    /** 当前确定性任务状态机状态 */
    private String status;

    /** 演进感知风险门禁评定等级（LOW / MEDIUM / HIGH） */
    private String riskLevel;

    /** 触发风险门禁的具体静态与演进预警清单 JSON */
    private String riskWarningsJson;

    /** 诊断分析 Agent 输出的 DiagnosisReport JSON 快照 */
    private String diagnosisJson;

    /** 方案规划 Agent 输出的 FixPlan JSON 快照 */
    private String fixPlanJson;

    /** 代码审查 Agent 输出的 CodeReviewReport JSON 快照 */
    private String reviewJson;

    /** 最终产出并经验证的 Unified Git Diff */
    private String finalDiff;

    /** 推送分支后创建的 Pull Request 链接 */
    private String prUrl;

    /** 创建的 Pull Request 编号 */
    private Integer prNumber;

    /** 异常终止或转交人工时的原因说明 */
    private String errorMessage;

    /** 任务累计消耗的 Prompt Token 数 */
    private Long totalPromptTokens;

    /** 任务累计消耗的 Completion Token 数 */
    private Long totalCompletionTokens;

    /** 任务累计消耗的总 Token 数（终态结算依据） */
    private Long totalTokens;

    /** 任务累计实际发起的 LLM 调用总次数 */
    private Integer llmCallCount;

    /** 任务端到端执行耗时（毫秒） */
    private Long durationMs;

    /** 任务发起人用户 ID */
    private Long createdBy;

    /** 高风险审批操作人用户 ID */
    private Long approvedBy;

    /** 审批或打回时填写的意见说明 */
    private String approvalComment;

    /** 审批动作完成时间 */
    private LocalDateTime approvedAt;

    /** 任务创建时间 */
    private LocalDateTime createdAt;

    /** 状态机实际开始执行时间 */
    private LocalDateTime startedAt;

    /** 任务进入终态并完成 Token 结算的时间 */
    private LocalDateTime finishedAt;

    /** 记录最近更新时间 */
    private LocalDateTime updatedAt;
}
