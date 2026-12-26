package com.sunnydoll.helix.tool;

import com.sunnydoll.helix.mapper.ToolInvocationLogMapper;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.storage.GitRepoStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Arrays;

/**
 * 按任务与 Agent 角色最小权限装配受限 {@link ToolCallback} 集合的工厂类。
 * <p>严格遵循 Spring AI 2.0 规范，通过 {@link ToolCallbacks#from(Object...)} 显式生成工具回调，
 * 并统一套用 {@link AuditedToolCallback} 装饰器落库审计与推送 SSE 事件。</p>
 */
@Component
@RequiredArgsConstructor
public class TaskToolFactory {

    private final CodeRetrievalService codeRetrievalService;
    private final GitRepoStorage gitRepoStorage;
    private final ToolInvocationLogMapper toolLogMapper;
    private final TaskEventBroadcaster eventBroadcaster;

    /**
     * 为诊断分析 Agent（{@code DIAGNOSIS}）装配严格只读的代码、四维混合检索与 Git 演进溯源工具集。
     *
     * @param execContext       当前任务执行上下文
     * @param workspaceRoot     任务隔离工作区根目录
     * @param retrievalChannels 混合检索通道开关（可传 null 使用默认全开）
     * @return 已套用审计装饰器的只读工具回调数组
     */
    public ToolCallback[] buildDiagnosisTools(AgentExecutionContext execContext,
                                              Path workspaceRoot,
                                              RetrievalChannels retrievalChannels) {
        TaskWorkspaceTools.ReadOnlyWorkspaceTools readTools = new TaskWorkspaceTools.ReadOnlyWorkspaceTools(
                execContext.getRepoId(), workspaceRoot, codeRetrievalService, execContext, retrievalChannels);
        return wrapWithAudit(ToolCallbacks.from(readTools), execContext, "DIAGNOSIS");
    }

    /**
     * 为实现与修复 Agent（{@code CODER_REPAIR}）装配只读检索工具与受限写文件/Git Diff 工具集。
     *
     * @param execContext       当前任务执行上下文
     * @param workspaceRoot     任务隔离工作区根目录
     * @param retrievalChannels 混合检索通道开关（可传 null 使用默认全开）
     * @return 已套用审计装饰器的读写工具回调数组
     */
    public ToolCallback[] buildCoderRepairTools(AgentExecutionContext execContext,
                                                Path workspaceRoot,
                                                RetrievalChannels retrievalChannels) {
        TaskWorkspaceTools.ReadOnlyWorkspaceTools readTools = new TaskWorkspaceTools.ReadOnlyWorkspaceTools(
                execContext.getRepoId(), workspaceRoot, codeRetrievalService, execContext, retrievalChannels);
        TaskWorkspaceTools.CoderWriteWorkspaceTools writeTools = new TaskWorkspaceTools.CoderWriteWorkspaceTools(
                execContext.getTaskId(), workspaceRoot, gitRepoStorage, eventBroadcaster);
        return wrapWithAudit(ToolCallbacks.from(readTools, writeTools), execContext, "CODER_REPAIR");
    }

    /**
     * 为 {@code BASELINE_LLM} 基线对比实验装配最小文件工具集（仅含基础文件读/搜/写与 Diff，不含任何 AST/向量/Git 演进检索工具）。
     *
     * @param execContext   当前任务执行上下文
     * @param workspaceRoot 任务隔离工作区根目录
     * @return 已套用审计装饰器的最小文件工具回调数组
     */
    public ToolCallback[] buildMinimalFileOnlyTools(AgentExecutionContext execContext, Path workspaceRoot) {
        TaskWorkspaceTools.MinimalFileReadTools minimalRead = new TaskWorkspaceTools.MinimalFileReadTools(workspaceRoot);
        TaskWorkspaceTools.CoderWriteWorkspaceTools writeTools = new TaskWorkspaceTools.CoderWriteWorkspaceTools(
                execContext.getTaskId(), workspaceRoot, gitRepoStorage, eventBroadcaster);
        return wrapWithAudit(ToolCallbacks.from(minimalRead, writeTools), execContext, "BASELINE_CODER");
    }

    /**
     * 为原生工具回调数组统一包裹 {@link AuditedToolCallback} 审计与 SSE 推送装饰器。
     *
     * @param rawCallbacks 原生 Spring AI 工具回调数组
     * @param execContext  任务执行上下文
     * @param agentRole    当前 Agent 角色标识
     * @return 审计装饰后的工具回调数组
     */
    private ToolCallback[] wrapWithAudit(ToolCallback[] rawCallbacks,
                                         AgentExecutionContext execContext,
                                         String agentRole) {
        return Arrays.stream(rawCallbacks)
                .map(cb -> (ToolCallback) new AuditedToolCallback(cb, execContext, agentRole, toolLogMapper, eventBroadcaster))
                .toArray(ToolCallback[]::new);
    }
}
