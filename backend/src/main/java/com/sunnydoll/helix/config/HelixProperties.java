package com.sunnydoll.helix.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Helix 平台统一外部化配置属性类（绑定前缀 {@code helix}）。
 */
@Data
@ConfigurationProperties(prefix = "helix")
public class HelixProperties {

    /** 认证、初始管理员与加解密配置 */
    private Auth auth = new Auth();
    /** 成员每日 Token 额度配置 */
    private Quota quota = new Quota();
    /** 大语言模型与向量模型路由配置 */
    private Llm llm = new Llm();
    /** 外部 Git 平台凭证配置 */
    private Git git = new Git();
    /** 本地仓库工作区、Prompt 模板与演示靶场路径配置 */
    private Workspace workspace = new Workspace();
    /** Docker 隔离验证沙箱运行参数配置 */
    private Sandbox sandbox = new Sandbox();

    /**
     * 认证与加密安全配置项。
     */
    @Data
    public static class Auth {
        /** 首次启动自动创建的默认管理员用户名 */
        private String initAdminUsername = "admin";
        /** 首次启动自动创建的默认管理员初始密码 */
        private String initAdminPassword = "admin123";
        /** 首次启动自动创建的默认管理员展示昵称 */
        private String initAdminNickname = "Administrator";
        /** JWT HS256 签名原始密钥（经 SHA-256 派生为 256 位密钥） */
        private String jwtSecret = "change-this-to-a-256-bit-random-secret-key-in-production-helix-2026";
        /** JWT 令牌默认有效时长（单位：小时） */
        private long jwtExpireHours = 72;
        /** 数据库敏感配置 AES-256-GCM 加密原始密钥 */
        private String settingsAesKey = "helix-aes-secret-key-32-bytes-01";
    }

    /**
     * 团队成员每日 Token 额度配置项。
     */
    @Data
    public static class Quota {
        /** 新建普通成员（MEMBER）未显式指定时的默认每日 Token 消耗上限 */
        private long defaultDailyTokenLimit = 200000L;
    }

    /**
     * 大模型与向量模型配置项。
     */
    @Data
    public static class Llm {
        /** 主力强模型名称（用于根因诊断、代码修复与冲突消解） */
        private String modelPro = "gemini-4-neon";
        /** 轻量快模型名称（用于检索改写、日志压缩与常规摘要） */
        private String modelFlash = "gemini-4-hydrogen";
        /** 代码块与历史提交向量化使用的嵌入模型名称 */
        private String embeddingModel = "gemini-embedding-2";
        /** 向量嵌入维度（需与 Qdrant Collection 向量维度保持一致） */
        private int embeddingDimensions = 768;
        /** 可选出站 HTTP 代理地址（留空表示直连） */
        private String httpProxy = "";
    }

    /**
     * Git 托管平台配置项。
     */
    @Data
    public static class Git {
        /** 环境变量级默认 GitHub PAT（数据库未配置时作为回退值） */
        private String githubPat = "";
    }

    /**
     * 本地工作区与外部资源目录配置项。
     */
    @Data
    public static class Workspace {
        /** 仓库镜像与任务独立工作区根目录 */
        private String workspacesDir = "./workspaces";
        /** 离线共享的 Maven 本地依赖缓存目录 */
        private String mavenCacheDir = "./maven-cache";
        /** 外置 Prompt 模板目录路径 */
        private String promptsDir = "../prompts";
        /** 内置演示靶场示例项目目录路径 */
        private String demoRepoDir = "../examples/demo-spring-boot-app";
        /** Benchmark 评测用例集目录路径 */
        private String benchmarksDir = "../benchmarks";
    }

    /**
     * Docker 隔离测试验证沙箱配置项。
     */
    @Data
    public static class Sandbox {
        /** 沙箱基础编译与测试镜像 */
        private String image = "maven:3.9-eclipse-temurin-21";
        /** 允许并发运行的沙箱容器最大数量 */
        private int maxConcurrent = 2;
        /** 单次 Maven 测试命令执行超时时间（单位：秒） */
        private int timeoutSeconds = 180;
        /** 单个沙箱容器内存上限（单位：MB） */
        private int memoryMb = 2048;
        /** 单个沙箱容器 CPU 核心数配额 */
        private int cpuCores = 2;
        /** 挂载模式（BIND 宿主机绑定 / VOLUME Docker 命名卷） */
        private String mountMode = "BIND";
        /** VOLUME 模式下任务工作区命名卷名称 */
        private String workspaceVolume = "helix_agent_workspaces";
        /** VOLUME 模式下 Maven 缓存命名卷名称 */
        private String mavenCacheVolume = "helix_maven_cache";
        /** BIND 模式下宿主机工作区绝对路径覆盖项 */
        private String hostWorkspaces = "";
        /** BIND 模式下宿主机 .m2 缓存目录绝对路径覆盖项 */
        private String hostM2 = "";
    }
}
