package com.sunnydoll.helix.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * 统一 JSON 序列化与反序列化静态工具类（基于 Spring Boot 4 / Jackson 3）。
 */
@Slf4j
@Component
public class JsonUtils {

    /** 静态持有的 Jackson 3 ObjectMapper（Spring 启动后自动替换为容器配置的全局实例） */
    private static volatile ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public JsonUtils(ObjectMapper objectMapper) {
        JsonUtils.objectMapper = objectMapper;
    }

    /**
     * 将对象序列化为 JSON 字符串（严格模式，序列化失败直接抛出异常）。
     *
     * @param value 待序列化对象（null 返回 null）
     * @return JSON 字符串
     */
    public static String toJson(Object value) {
        if (value == null) {
            return null;
        }
        return objectMapper.writeValueAsString(value);
    }

    /**
     * 安全序列化对象为合法 JSON 字符串（适用于操作审计、Agent 轨迹等旁路日志场景）。
     * 若序列化失败，则记录告警并通过 ObjectMapper 封装为合法的 {@code {"raw": "..."}} JSON，避免手拼导致非法 JSON 写入 MySQL JSON 列失败。
     *
     * @param value 待序列化对象（null 返回 null）
     * @return 保证语法合法的 JSON 字符串
     */
    public static String toJsonSafe(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            log.warn("JSON 序列化失败，降级为 raw 文本记录: type={}, error={}",
                    value.getClass().getName(), ex.getMessage());
            return objectMapper.writeValueAsString(Map.of("raw", String.valueOf(value)));
        }
    }

    /**
     * 将 JSON 字符串反序列化为目标类型对象。
     *
     * @param json  JSON 字符串（null 或空白串返回 null）
     * @param clazz 目标类型
     * @param <T>   泛型类型
     * @return 反序列化结果对象
     */
    public static <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, clazz);
    }

    /**
     * 将 JSON 字符串反序列化为复杂泛型类型（如 List、Map 等）。
     *
     * @param json    JSON 字符串（null 或空白串返回 null）
     * @param typeRef Jackson 泛型类型引用
     * @param <T>     泛型类型
     * @return 反序列化结果对象
     */
    public static <T> T fromJson(String json, TypeReference<T> typeRef) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, typeRef);
    }
}
