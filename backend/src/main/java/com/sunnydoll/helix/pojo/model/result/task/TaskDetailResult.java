package com.sunnydoll.helix.pojo.model.result.task;

import com.sunnydoll.helix.pojo.domain.contract.CodeReviewReport;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.contract.FixPlan;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 维护任务完整详情视图（含诊断报告、修复方案、风险预警、审查结论、审批与用量信息）。
 *
 * @param id                    任务主键 ID
 * @param repoId                目标仓库 ID
 * @param repoName              目标仓库名称
 * @param parentTaskId          源任务 ID
 * @param title                 任务标题
 * @param taskType              任务类型
 * @param description           任务描述正文
 * @param issueNumber           关联 Issue 编号
 * @param issueUrl              关联 Issue 链接
 * @param baseBranch            基线分支
 * @param taskBranch            隔离任务分支
 * @param modelPreset           模型预设
 * @param requireApproval       是否强制开启审批
 * @param maxRepairRounds       最大修复轮次
 * @param currentRound          当前轮次
 * @param status                当前状态
 * @param riskLevel             风险等级
 * @param riskWarnings          风险门禁预警明细列表
 * @param diagnosis             诊断分析报告
 * @param fixPlan               修复与测试方案
 * @param review                独立代码审查报告
 * @param prUrl                 Pull Request 链接
 * @param prNumber              Pull Request 编号
 * @param errorMessage          异常或转人工原因说明
 * @param totalPromptTokens     累计 Prompt Token
 * @param totalCompletionTokens 累计 Completion Token
 * @param totalTokens           累计总 Token
 * @param llmCallCount          累计模型调用次数
 * @param durationMs            总耗时（毫秒）
 * @param createdBy             发起人 ID
 * @param createdByNickname     发起人昵称
 * @param approvedBy            审批人 ID
 * @param approvedByNickname    审批人昵称
 * @param approvalComment       审批或打回意见
 * @param approvedAt            审批时间
 * @param createdAt             创建时间
 * @param startedAt             开始执行时间
 * @param finishedAt            终态完成时间
 */
public record TaskDetailResult(
        /** 任务主键 ID */
        Long id,
        /** 目标仓库 ID */
        Long repoId,
        /** 目标仓库名称 */
        String repoName,
        /** 源任务 ID */
        Long parentTaskId,
        /** 任务标题 */
        String title,
        /** 任务类型 */
        String taskType,
        /** 任务描述正文 */
        String description,
        /** 关联 Issue 编号 */
        Integer issueNumber,
        /** 关联 Issue 链接 */
        String issueUrl,
        /** 基线分支 */
        String baseBranch,
        /** 隔离任务分支 */
        String taskBranch,
        /** 模型预设 */
        String modelPreset,
        /** 是否强制开启审批 */
        boolean requireApproval,
        /** 最大修复轮次 */
        int maxRepairRounds,
        /** 当前轮次 */
        int currentRound,
        /** 当前状态 */
        String status,
        /** 风险等级 */
        String riskLevel,
        /** 风险门禁预警明细列表 */
        List<String> riskWarnings,
        /** 诊断分析报告 */
        DiagnosisReport diagnosis,
        /** 修复与测试方案 */
        FixPlan fixPlan,
        /** 独立代码审查报告 */
        CodeReviewReport review,
        /** Pull Request 链接 */
        String prUrl,
        /** Pull Request 编号 */
        Integer prNumber,
        /** 异常或转人工原因说明 */
        String errorMessage,
        /** 累计 Prompt Token */
        long totalPromptTokens,
        /** 累计 Completion Token */
        long totalCompletionTokens,
        /** 累计总 Token */
        long totalTokens,
        /** 累计模型调用次数 */
        int llmCallCount,
        /** 总耗时（毫秒） */
        long durationMs,
        /** 发起人 ID */
        Long createdBy,
        /** 发起人昵称 */
        String createdByNickname,
        /** 审批人 ID */
        Long approvedBy,
        /** 审批人昵称 */
        String approvedByNickname,
        /** 审批或打回意见 */
        String approvalComment,
        /** 审批时间 */
        LocalDateTime approvedAt,
        /** 创建时间 */
        LocalDateTime createdAt,
        /** 开始执行时间 */
        LocalDateTime startedAt,
        /** 终态完成时间 */
        LocalDateTime finishedAt
) {
}
