package com.sunnydoll.helix.sandbox;

import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;

import java.nio.file.Path;

/**
 * 受限沙箱验证执行器接口（默认由 {@link DockerSandboxService} 基于 Docker 无网容器实现，测试环境支持桩替换）。
 */
public interface SandboxExecutor {

    /**
     * 在受限无网沙箱中对指定任务工作区执行分级 Maven 验证：
     * 1) {@code mvn -B -o test-compile} 编译快检；
     * 2) 可选定向单元测试 {@code mvn -B -o test -Dtest=<whitelistPattern>}；
     * 3) 定向通过后的全量回归测试 {@code mvn -B -o test}。
     *
     * @param taskId            维护任务 ID（用于日志 SSE 推送与容器取消回收）
     * @param workspaceRelPath  工作区相对路径（如 {@code task-42}）
     * @param workspaceHostDir  宿主机或后端容器内可读取 Surefire XML 报告的工作区路径
     * @param targetTestPattern 可选定向单测白名单模式（为 null 或空白时直接执行全量回归）
     * @return 结构化编译与测试验证报告
     */
    VerificationReport runVerification(Long taskId,
                                       String workspaceRelPath,
                                       Path workspaceHostDir,
                                       String targetTestPattern);

    /**
     * 强制停止并销毁指定任务当前正在运行中的 Docker 沙箱容器（用户取消任务或超时回收时调用）。
     *
     * @param taskId 维护任务 ID
     */
    void killActiveSandbox(Long taskId);
}
