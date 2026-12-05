package com.sunnydoll.helix.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "helix")
public class HelixProperties {

    private Auth auth = new Auth();
    private Quota quota = new Quota();
    private Llm llm = new Llm();
    private Git git = new Git();
    private Workspace workspace = new Workspace();
    private Sandbox sandbox = new Sandbox();

    @Data
    public static class Auth {
        private String initAdminUsername = "admin";
        private String initAdminPassword = "admin123";
        private String initAdminNickname = "Administrator";
        private String jwtSecret = "change-this-to-a-256-bit-random-secret-key-in-production-helix-2026";
        private long jwtExpireHours = 72;
        private String settingsAesKey = "helix-aes-secret-key-32-bytes-01";
    }

    @Data
    public static class Quota {
        private long defaultDailyTokenLimit = 200000L;
    }

    @Data
    public static class Llm {
        private String modelPro = "gemini-4-neon";
        private String modelFlash = "gemini-4-hydrogen";
        private String embeddingModel = "gemini-embedding-2";
        private int embeddingDimensions = 768;
        private String httpProxy = "";
    }

    @Data
    public static class Git {
        private String githubPat = "";
    }

    @Data
    public static class Workspace {
        private String workspacesDir = "./workspaces";
        private String mavenCacheDir = "./maven-cache";
        private String promptsDir = "../prompts";
        private String demoRepoDir = "../examples/demo-spring-boot-app";
        private String benchmarksDir = "../benchmarks";
    }

    @Data
    public static class Sandbox {
        private String image = "maven:3.9-eclipse-temurin-21";
        private int maxConcurrent = 2;
        private int timeoutSeconds = 180;
        private int memoryMb = 2048;
        private int cpuCores = 2;
        private String mountMode = "BIND";
        private String workspaceVolume = "helix_agent_workspaces";
        private String mavenCacheVolume = "helix_maven_cache";
        private String hostWorkspaces = "";
        private String hostM2 = "";
    }
}
