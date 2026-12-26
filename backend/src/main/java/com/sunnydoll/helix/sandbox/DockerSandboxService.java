package com.sunnydoll.helix.sandbox;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.model.*;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.pojo.domain.contract.VerificationReport;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 基于 {@code docker-java} 的跨平台命名卷/宿主机绑定无网 Maven 沙箱验证服务实现类。
 * <p>严格执行：1) {@code networkMode = none} 与 {@code mvn -B -o} 离线隔离；2) 2GB 内存 / 2 核 CPU / 180 秒超时限制；
 * 3) {@link Semaphore} 控制并发沙箱上限；4) 仅通过参数数组执行预定义 Maven 命令并校验 {@code -Dtest=} 正则白名单；
 * 5) 实时逐行推送 {@code SANDBOX_LOG} SSE 事件并在任务取消时强制销毁活跃容器。</p>
 */
@Slf4j
@Service
public class DockerSandboxService implements SandboxExecutor {

    /** 定向单测参数 {@code -Dtest=} 允许字符的严格正则白名单（杜绝命令注入） */
    private static final Pattern SAFE_TEST_PATTERN = Pattern.compile("^[A-Za-z0-9_$.#*+,]+$");
    /** 保留于验证报告中的尾部沙箱日志最大字符数 */
    private static final int MAX_LOG_TAIL_CHARS = 8000;
    /** 每次 SSE 推送的单行日志最大长度 */
    private static final int MAX_SSE_LINE_CHARS = 500;

    private final HelixProperties properties;
    private final TaskEventBroadcaster eventBroadcaster;
    /** 限制同时运行的兄弟沙箱容器数量上限的并发信号量 */
    private final Semaphore concurrencySemaphore;
    /** 任务 ID -> 当前正在运行的沙箱容器 ID 映射（用于取消任务时强制回收容器） */
    private final ConcurrentHashMap<Long, String> activeContainers = new ConcurrentHashMap<>();
    /** 延迟初始化的 DockerClient 单例 */
    private volatile DockerClient dockerClient;

    /**
     * 注入全局配置与 SSE 事件广播器，并按配置初始化沙箱并发信号量。
     *
     * @param properties       Helix 全局配置属性
     * @param eventBroadcaster SSE 实时事件广播器
     */
    public DockerSandboxService(HelixProperties properties, TaskEventBroadcaster eventBroadcaster) {
        this.properties = properties;
        this.eventBroadcaster = eventBroadcaster;
        int maxConcurrent = Math.max(1, properties.getSandbox().getMaxConcurrent());
        this.concurrencySemaphore = new Semaphore(maxConcurrent, true);
    }

    /**
     * 执行分级无网 Maven 沙箱验证：编译快检 -> 可选定向单测 -> 全量回归，并解析 Surefire XML 报告。
     *
     * @param taskId            维护任务 ID
     * @param workspaceRelPath  工作区相对路径（如 {@code task-42}）
     * @param workspaceHostDir  可供后端解析 Surefire XML 的任务工作区路径
     * @param targetTestPattern 可选定向单元测试模式
     * @return 结构化编译与测试验证报告
     */
    @Override
    public VerificationReport runVerification(Long taskId,
                                              String workspaceRelPath,
                                              Path workspaceHostDir,
                                              String targetTestPattern) {
        long startNanos = System.nanoTime();
        StringBuilder fullLog = new StringBuilder();

        boolean acquired = false;
        try {
            concurrencySemaphore.acquire();
            acquired = true;

            DockerClient client = resolveDockerClient();

            // 阶段 1：离线编译快检 mvn -B -o test-compile
            CommandExecResult compileRes = runMavenInContainer(
                    client, taskId, workspaceRelPath, List.of("mvn", "-B", "-o", "test-compile"), fullLog);
            if (!compileRes.success()) {
                return new VerificationReport(
                        false, false, false, false,
                        0, 0, 0, 0,
                        List.of(),
                        tailString(fullLog.toString(), MAX_LOG_TAIL_CHARS),
                        elapsedMs(startNanos),
                        compileRes.infraError()
                );
            }

            // 阶段 2：若指定了合法白名单定向单测模式，先执行定向单测加速反馈
            String safePattern = sanitizeTestPattern(targetTestPattern);
            if (safePattern != null) {
                CommandExecResult targetedRes = runMavenInContainer(
                        client, taskId, workspaceRelPath,
                        List.of("mvn", "-B", "-o", "test", "-Dtest=" + safePattern),
                        fullLog);
                if (!targetedRes.success()) {
                    SurefireReportParser.ParsedSurefireSummary parsed = SurefireReportParser.parseWorkspace(workspaceHostDir);
                    return new VerificationReport(
                            true, false, false, false,
                            parsed.testsRun(), parsed.testsPassed(), parsed.testsFailed(), parsed.testsSkipped(),
                            parsed.failures(),
                            tailString(fullLog.toString(), MAX_LOG_TAIL_CHARS),
                            elapsedMs(startNanos),
                            targetedRes.infraError()
                    );
                }
            }

            // 阶段 3：定向单测通过（或未指定定向模式）后执行全量回归 mvn -B -o test
            CommandExecResult regressionRes = runMavenInContainer(
                    client, taskId, workspaceRelPath, List.of("mvn", "-B", "-o", "test"), fullLog);
            SurefireReportParser.ParsedSurefireSummary parsed = SurefireReportParser.parseWorkspace(workspaceHostDir);
            boolean passed = regressionRes.success() && parsed.testsFailed() == 0;
            return new VerificationReport(
                    true,
                    true,
                    passed,
                    passed,
                    parsed.testsRun(),
                    parsed.testsPassed(),
                    parsed.testsFailed(),
                    parsed.testsSkipped(),
                    parsed.failures(),
                    tailString(fullLog.toString(), MAX_LOG_TAIL_CHARS),
                    elapsedMs(startNanos),
                    regressionRes.infraError()
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new VerificationReport(
                    false, false, false, false, 0, 0, 0, 0, List.of(),
                    tailString(fullLog.toString(), MAX_LOG_TAIL_CHARS),
                    elapsedMs(startNanos),
                    "沙箱等待并发信号量被中断"
            );
        } catch (Exception ex) {
            log.error("任务 {} Docker 沙箱执行基础设施异常: {}", taskId, ex.getMessage());
            return new VerificationReport(
                    false, false, false, false, 0, 0, 0, 0, List.of(),
                    tailString(fullLog.toString(), MAX_LOG_TAIL_CHARS),
                    elapsedMs(startNanos),
                    "Docker 沙箱不可用或执行异常: " + ex.getMessage()
            );
        } finally {
            if (acquired) {
                concurrencySemaphore.release();
            }
        }
    }

    /**
     * 强制停止并清理指定任务当前运行中的沙箱容器。
     *
     * @param taskId 维护任务 ID
     */
    @Override
    public void killActiveSandbox(Long taskId) {
        if (taskId == null) {
            return;
        }
        String containerId = activeContainers.remove(taskId);
        if (containerId == null) {
            return;
        }
        try {
            DockerClient client = resolveDockerClient();
            client.killContainerCmd(containerId).exec();
            log.info("已强制终止任务 {} 的沙箱容器 {}", taskId, containerId);
        } catch (Exception ex) {
            log.warn("强制终止任务 {} 沙箱容器 {} 时忽略异常: {}", taskId, containerId, ex.getMessage());
        }
    }

    /**
     * 应用关闭时释放 DockerClient 连接资源。
     */
    @PreDestroy
    public void close() {
        if (dockerClient != null) {
            try {
                dockerClient.close();
            } catch (IOException ignored) {
                // 忽略关闭异常
            }
        }
    }

    /**
     * 校验定向单测类名模式是否严格符合正则白名单（包级可见便于单元测试）。
     *
     * @param rawPattern 原始测试类名模式
     * @return 通过白名单的合法模式，空白或非法时返回 null
     */
    static String sanitizeTestPattern(String rawPattern) {
        if (rawPattern == null || rawPattern.isBlank()) {
            return null;
        }
        String trimmed = rawPattern.trim();
        return SAFE_TEST_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    /**
     * 单次容器内 Maven 命令执行结果载体。
     *
     * @param success    退出码是否为 0
     * @param exitCode   容器进程退出码
     * @param infraError 超时或容器异常时的基础设施错误说明
     */
    private record CommandExecResult(
            /** 退出码是否为 0 */
            boolean success,
            /** 容器进程退出码 */
            int exitCode,
            /** 基础设施级错误说明（正常退出时为 null） */
            String infraError
    ) {
    }

    /**
     * 启动无网受限兄弟容器执行单条 Maven 参数数组命令，实时回调日志并保证退出后自动清理。
     *
     * @param client           Docker 客户端
     * @param taskId           任务 ID
     * @param workspaceRelPath 任务工作区相对路径
     * @param command          严格参数数组命令（禁止拼接 Shell）
     * @param logAccumulator   日志累加缓冲
     * @return 单次命令执行结果
     */
    private CommandExecResult runMavenInContainer(DockerClient client,
                                                  Long taskId,
                                                  String workspaceRelPath,
                                                  List<String> command,
                                                  StringBuilder logAccumulator) {
        HelixProperties.Sandbox cfg = properties.getSandbox();
        String workingDir = "/workspaces/" + workspaceRelPath.replace('\\', '/');
        HostConfig hostConfig = buildRestrictedHostConfig(cfg);

        emitSandboxLog(taskId, "$ " + String.join(" ", command));
        logAccumulator.append("$ ").append(String.join(" ", command)).append('\n');

        String containerId = null;
        try {
            CreateContainerResponse created = client.createContainerCmd(cfg.getImage())
                    .withCmd(command)
                    .withWorkingDir(workingDir)
                    .withHostConfig(hostConfig)
                    .exec();
            containerId = created.getId();
            activeContainers.put(taskId, containerId);

            client.startContainerCmd(containerId).exec();

            // 异步流式拉取容器 stdout/stderr 并推送 SANDBOX_LOG SSE
            ResultCallback.Adapter<Frame> logCallback = new ResultCallback.Adapter<>() {
                @Override
                public void onNext(Frame frame) {
                    if (frame != null && frame.getPayload() != null) {
                        String chunk = new String(frame.getPayload(), StandardCharsets.UTF_8);
                        logAccumulator.append(chunk);
                        for (String line : chunk.split("\\R")) {
                            if (!line.isBlank()) {
                                emitSandboxLog(taskId, line);
                            }
                        }
                    }
                }
            };
            client.logContainerCmd(containerId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withFollowStream(true)
                    .exec(logCallback);

            WaitContainerResultCallback waitCallback = new WaitContainerResultCallback();
            client.waitContainerCmd(containerId).exec(waitCallback);
            Integer exitCode = waitCallback.awaitStatusCode(Math.max(10, cfg.getTimeoutSeconds()), TimeUnit.SECONDS);
            int code = exitCode != null ? exitCode : -1;
            return new CommandExecResult(code == 0, code, null);
        } catch (Exception ex) {
            if (containerId != null) {
                try {
                    client.killContainerCmd(containerId).exec();
                } catch (Exception ignored) {
                    // 容器可能已退出并由 autoRemove 清理
                }
            }
            String err = "沙箱命令执行失败或超时: " + ex.getMessage();
            logAccumulator.append(err).append('\n');
            emitSandboxLog(taskId, err);
            return new CommandExecResult(false, -1, err);
        } finally {
            activeContainers.remove(taskId);
        }
    }

    /**
     * 构建严格隔离的 Docker {@link HostConfig}：禁用外网、限制内存/CPU、开启自动清理并按模式挂载命名卷或宿主机目录。
     *
     * @param cfg 沙箱配置属性
     * @return 受限容器 HostConfig
     */
    private HostConfig buildRestrictedHostConfig(HelixProperties.Sandbox cfg) {
        long memoryBytes = Math.max(512L, cfg.getMemoryMb()) * 1024L * 1024L;
        long nanoCpus = Math.max(1L, cfg.getCpuCores()) * 1_000_000_000L;

        List<Mount> mounts = new ArrayList<>();
        if ("VOLUME".equalsIgnoreCase(cfg.getMountMode())) {
            mounts.add(new Mount()
                    .withType(MountType.VOLUME)
                    .withSource(cfg.getWorkspaceVolume())
                    .withTarget("/workspaces"));
            mounts.add(new Mount()
                    .withType(MountType.VOLUME)
                    .withSource(cfg.getMavenCacheVolume())
                    .withTarget("/root/.m2"));
        } else {
            String hostWorkspaces = (cfg.getHostWorkspaces() != null && !cfg.getHostWorkspaces().isBlank())
                    ? cfg.getHostWorkspaces()
                    : Path.of(properties.getWorkspace().getWorkspacesDir()).toAbsolutePath().normalize().toString();
            String hostM2 = (cfg.getHostM2() != null && !cfg.getHostM2().isBlank())
                    ? cfg.getHostM2()
                    : Path.of(properties.getWorkspace().getMavenCacheDir()).toAbsolutePath().normalize().toString();
            mounts.add(new Mount()
                    .withType(MountType.BIND)
                    .withSource(hostWorkspaces)
                    .withTarget("/workspaces"));
            mounts.add(new Mount()
                    .withType(MountType.BIND)
                    .withSource(hostM2)
                    .withTarget("/root/.m2"));
        }

        return HostConfig.newHostConfig()
                .withNetworkMode("none")
                .withMemory(memoryBytes)
                .withNanoCPUs(nanoCpus)
                .withAutoRemove(true)
                .withMounts(mounts);
    }

    /**
     * 延迟初始化 {@link DockerClient}（避免在无 Docker 环境的单元测试启动阶段报错）。
     *
     * @return Docker 客户端实例
     */
    private DockerClient resolveDockerClient() {
        if (dockerClient != null) {
            return dockerClient;
        }
        synchronized (this) {
            if (dockerClient == null) {
                DockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
                ApacheDockerHttpClient httpClient = new ApacheDockerHttpClient.Builder()
                        .dockerHost(config.getDockerHost())
                        .sslConfig(config.getSSLConfig())
                        .maxConnections(20)
                        .connectionTimeout(Duration.ofSeconds(15))
                        .responseTimeout(Duration.ofSeconds(200))
                        .build();
                dockerClient = DockerClientImpl.getInstance(config, httpClient);
            }
        }
        return dockerClient;
    }

    /**
     * 推送单行裁剪后的 {@code SANDBOX_LOG} SSE 事件。
     *
     * @param taskId 任务 ID
     * @param line   单行日志文本
     */
    private void emitSandboxLog(Long taskId, String line) {
        if (taskId == null || line == null) {
            return;
        }
        String trimmed = line.length() <= MAX_SSE_LINE_CHARS ? line : line.substring(0, MAX_SSE_LINE_CHARS) + "...";
        eventBroadcaster.publish(taskId, "SANDBOX_LOG", Map.of(
                "taskId", taskId,
                "line", trimmed
        ));
    }

    /**
     * 截取日志尾部指定最大字符数（保留最关键的编译报错与测试总结）。
     *
     * @param text     完整日志
     * @param maxChars 最大字符数
     * @return 尾部日志文本
     */
    private String tailString(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text != null ? text : "";
        }
        return "...[head truncated]\n" + text.substring(text.length() - maxChars);
    }

    /**
     * 计算耗时毫秒数。
     *
     * @param startNanos 起始纳秒时间戳
     * @return 耗时毫秒数
     */
    private long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
