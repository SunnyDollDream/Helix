package com.sunnydoll.helix.util;

import com.sunnydoll.helix.config.HelixProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 外置 Prompt Markdown 模板加载静态工具类（从 {@code prompts/} 目录按需读取并缓存，支持本地开发与容器挂载多路径自动探测）。
 */
@Slf4j
@Component
public class PromptTemplateLoader {

    /** 配置的外置 Prompt 目录路径（由 Spring 构造器注入同步） */
    private static volatile String configuredPromptsDir = "../prompts";

    /** Prompt 文件名 -> UTF-8 模板原文的轻量内存缓存 */
    private static final ConcurrentHashMap<String, String> TEMPLATE_CACHE = new ConcurrentHashMap<>();

    /**
     * 通过 Spring 注入全局配置，同步外置 Prompt 目录路径。
     *
     * @param properties Helix 平台配置属性
     */
    @Autowired
    public PromptTemplateLoader(HelixProperties properties) {
        if (properties != null && properties.getWorkspace() != null
                && properties.getWorkspace().getPromptsDir() != null
                && !properties.getWorkspace().getPromptsDir().isBlank()) {
            configuredPromptsDir = properties.getWorkspace().getPromptsDir();
            TEMPLATE_CACHE.clear();
        }
    }

    /**
     * 按文件名加载外置 Prompt 模板内容；若磁盘文件不存在则回退至调用方提供的兜底文本。
     *
     * @param fileName        模板文件名（如 {@code diagnosis-agent.md}）
     * @param fallbackContent 文件缺失时的安全兜底 Prompt
     * @return Prompt 模板文本
     */
    public static String load(String fileName, String fallbackContent) {
        return TEMPLATE_CACHE.computeIfAbsent(fileName, name -> readFromDisk(name, fallbackContent));
    }

    /**
     * 清空模板缓存（适用于运行时热更新外置 Prompt 或单元测试隔离）。
     */
    public static void clearCache() {
        TEMPLATE_CACHE.clear();
    }

    /**
     * 依次探测配置目录、{@code ../prompts}、{@code ./prompts} 与容器默认挂载路径 {@code /app/prompts} 读取目标模板文件。
     *
     * @param fileName        模板文件名
     * @param fallbackContent 未命中时的兜底文本
     * @return 读取到的模板文本或兜底文本
     */
    private static String readFromDisk(String fileName, String fallbackContent) {
        List<Path> candidateDirs = List.of(
                Path.of(configuredPromptsDir),
                Path.of("../prompts"),
                Path.of("./prompts"),
                Path.of("/app/prompts")
        );
        for (Path dir : candidateDirs) {
            Path file = dir.resolve(fileName).toAbsolutePath().normalize();
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readString(file, StandardCharsets.UTF_8);
                } catch (IOException ex) {
                    log.warn("读取外置 Prompt 模板失败: {}, err={}", file, ex.getMessage());
                }
            }
        }
        log.warn("未在外置目录找到 Prompt 模板 {}，已启用内置兜底文案", fileName);
        return fallbackContent;
    }
}
