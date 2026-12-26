package com.sunnydoll.helix.pojo.domain.contract;

import java.util.List;

/**
 * 实现与修复 Agent（CoderRepairAgent）输出的单轮代码实施/修复摘要契约。
 *
 * @param summary             本轮代码改动或失败修复的简明说明
 * @param changedFiles        实际修改或新增的文件相对路径列表
 * @param addedOrUpdatedTests 新增或更新的测试类全限定名或简单类名列表
 * @param targetTestPattern   供沙箱执行定向单测的 Surefire {@code -Dtest=} 白名单模式
 * @param needHumanReview     Agent 是否判定当前存在不可自动恢复障碍需转人工
 * @param humanReviewReason   请求转人工时的具体原因说明
 */
public record ImplementationSummary(
        /** 本轮代码改动或失败修复的简明说明 */
        String summary,
        /** 实际修改或新增的文件相对路径列表 */
        List<String> changedFiles,
        /** 新增或更新的测试类名称列表 */
        List<String> addedOrUpdatedTests,
        /** 定向单测模式（如 OrderServiceTest） */
        String targetTestPattern,
        /** 是否请求转交人工介入（允许模型省略时默认为 false） */
        Boolean needHumanReview,
        /** 请求转人工时的具体原因说明 */
        String humanReviewReason
) {
    /**
     * 安全判断 Agent 是否请求转交人工介入。
     *
     * @return true 表示请求人工介入
     */
    public boolean isNeedHumanReview() {
        return Boolean.TRUE.equals(needHumanReview);
    }
}
