package com.sunnydoll.helix.pojo.domain.contract;

/**
 * 四维多查询 RRF 混合检索通道与前置增强开关契约（支持正常全开检索与基准评测消融实验）。
 *
 * @param enableSymbolKeyword     是否启用 R1 通道（AST 符号与源码关键词匹配）
 * @param enableVectorSemantic    是否启用 R2 通道（Qdrant 代码语义向量检索）
 * @param enableAstCallGraph      是否启用 R3 通道（AST 静态调用图 1 跳扩展）
 * @param enableGitEvolution      是否启用 R4 通道（Git 历史共变与缺陷热点加权）
 * @param enableQueryRewrite      是否启用快模型 Code-HyDE 查询改写（含双语语义、候选标识符、缺陷假设与假想代码片段）
 * @param enableGlossaryInjection 是否启用仓库自学习业务关键词—代码标识符映射表确定性注入
 */
public record RetrievalChannels(
        /** 是否启用 R1 通道（AST 符号与源码关键词匹配） */
        boolean enableSymbolKeyword,
        /** 是否启用 R2 通道（Qdrant 代码语义向量检索） */
        boolean enableVectorSemantic,
        /** 是否启用 R3 通道（AST 静态调用图 1 跳扩展） */
        boolean enableAstCallGraph,
        /** 是否启用 R4 通道（Git 历史共变与缺陷热点加权） */
        boolean enableGitEvolution,
        /** 是否启用快模型 Code-HyDE 查询改写 */
        boolean enableQueryRewrite,
        /** 是否启用仓库自学习关键词映射表确定性注入 */
        boolean enableGlossaryInjection
) {

    /**
     * 兼容旧版四通道构造器（默认启用词表注入与查询改写）。
     *
     * @param enableSymbolKeyword  是否启用 R1 通道
     * @param enableVectorSemantic 是否启用 R2 通道
     * @param enableAstCallGraph   是否启用 R3 通道
     * @param enableGitEvolution   是否启用 R4 通道
     */
    public RetrievalChannels(boolean enableSymbolKeyword,
                             boolean enableVectorSemantic,
                             boolean enableAstCallGraph,
                             boolean enableGitEvolution) {
        this(enableSymbolKeyword, enableVectorSemantic, enableAstCallGraph, enableGitEvolution, true, true);
    }

    /**
     * 构造四路通道与前置增强全部启用的默认完整配置。
     *
     * @return 全通道与增强启用配置
     */
    public static RetrievalChannels allEnabled() {
        return new RetrievalChannels(true, true, true, true, true, true);
    }

    /**
     * 构造关闭查询改写但保留词表确定性注入的四维检索消融配置。
     *
     * @return 关闭查询改写的消融配置
     */
    public static RetrievalChannels withoutQueryRewrite() {
        return new RetrievalChannels(true, true, true, true, false, true);
    }

    /**
     * 构造同时关闭查询改写与自学习词表注入的原始四维检索消融配置。
     *
     * @return 原始四维检索消融配置
     */
    public static RetrievalChannels rawFourChannels() {
        return new RetrievalChannels(true, true, true, true, false, false);
    }

    /**
     * 构造仅开启纯语义向量检索（R2）的消融对照配置。
     *
     * @return 仅向量检索配置
     */
    public static RetrievalChannels vectorOnly() {
        return new RetrievalChannels(false, true, false, false, false, false);
    }

    /**
     * 构造仅开启关键词与 AST 调用图（R1 + R3，关闭向量、Git 演进与改写）的消融对照配置。
     *
     * @return 符号加调用图配置
     */
    public static RetrievalChannels symbolAndAstOnly() {
        return new RetrievalChannels(true, false, true, false, false, true);
    }
}
