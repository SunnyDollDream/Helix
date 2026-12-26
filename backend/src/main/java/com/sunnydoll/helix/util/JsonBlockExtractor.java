package com.sunnydoll.helix.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 面向多模型兼容的容错 JSON 代码块提取与反序列化静态工具类。
 * <p>优先解析 Markdown {@code ```json ... ```} 围栏代码块，未命中时自动扫描文本中首个平衡的 JSON 对象或数组区间。</p>
 */
public final class JsonBlockExtractor {

    /** 匹配 Markdown 围栏内 JSON 代码块（支持 ```json 或普通 ``` 围栏）的正则表达式 */
    private static final Pattern FENCED_JSON_PATTERN = Pattern.compile(
            "```(?:json|JSON)?\\s*([\\s\\S]*?)```");

    private JsonBlockExtractor() {
    }

    /**
     * 从大模型原始回复文本中提取合法 JSON 字符串片段。
     *
     * @param rawText 模型原始输出文本
     * @return 提取出的 JSON 字符串，无法识别有效 JSON 结构时返回 null
     */
    public static String extractJsonString(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String trimmed = rawText.trim();
        // 1. 若整段文本本身即以 { 或 [ 开头且平衡，直接作为首选候选
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            String balancedWhole = findBalancedJson(trimmed);
            if (balancedWhole != null) {
                return balancedWhole;
            }
        }

        // 2. 优先提取所有 Markdown 代码块中的最后一个合法 JSON 块（工具调用型 Agent 常在思考后输出最终块）
        Matcher matcher = FENCED_JSON_PATTERN.matcher(trimmed);
        String lastFencedCandidate = null;
        while (matcher.find()) {
            String block = matcher.group(1).trim();
            String candidate = findBalancedJson(block);
            if (candidate != null) {
                lastFencedCandidate = candidate;
            }
        }
        if (lastFencedCandidate != null) {
            return lastFencedCandidate;
        }

        // 3. 回退扫描整段文本中首个平衡的 JSON 对象或数组
        return findBalancedJson(trimmed);
    }

    /**
     * 从大模型原始回复文本中容错提取 JSON 并反序列化为目标 Java Record / POJO 类型。
     *
     * @param rawText     模型原始输出文本
     * @param targetClass 目标反序列化类型
     * @param <T>         目标泛型类型
     * @return 反序列化后的目标对象
     * @throws IllegalArgumentException 当无法提取或反序列化为合法目标对象时抛出
     */
    public static <T> T extractAndParse(String rawText, Class<T> targetClass) {
        String json = extractJsonString(rawText);
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("模型输出中未包含合法 JSON 代码块");
        }
        try {
            T parsed = JsonUtils.fromJson(json, targetClass);
            if (parsed == null) {
                throw new IllegalArgumentException("JSON 解析结果为空");
            }
            return parsed;
        } catch (Exception ex) {
            throw new IllegalArgumentException("解析模型输出 JSON 失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 扫描文本寻找第一个括号严格平衡的 JSON 对象（{@code {...}}）或数组（{@code [...]}），正确跳过字符串字面量与转义符。
     *
     * @param text 待扫描文本
     * @return 平衡的 JSON 子串，未找到时返回 null
     */
    private static String findBalancedJson(String text) {
        int objIdx = text.indexOf('{');
        int arrIdx = text.indexOf('[');
        int start = -1;
        char openChar = '{';
        char closeChar = '}';
        if (objIdx >= 0 && (arrIdx < 0 || objIdx < arrIdx)) {
            start = objIdx;
        } else if (arrIdx >= 0) {
            start = arrIdx;
            openChar = '[';
            closeChar = ']';
        }
        if (start < 0) {
            return null;
        }

        // 当前嵌套深度计数
        int depth = 0;
        // 是否正处于双引号 JSON 字符串字面量内部
        boolean inString = false;
        // 前一个字符是否为反斜杠转义符
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == openChar) {
                depth++;
            } else if (ch == closeChar) {
                depth--;
                if (depth == 0) {
                    return text.substring(start, i + 1);
                }
            }
        }
        return null;
    }
}
