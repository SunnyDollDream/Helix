package com.sunnydoll.helix.pojo.domain.contract;

/**
 * 四维 RRF 混合检索通道开关契约（支持正常全开检索与基准评测消融实验）。
 *
 * @param enableSymbolKeyword  是否启用 R1 通道（AST 符号与源码关键词匹配）
 * @param enableVectorSemantic 是否启用 R2 通道（Qdrant 代码语义向量检索）
 * @param enableAstCallGraph   是否启用 R3 通道（AST 静态调用图 1 跳扩展）
 * @param enableGitEvolution   是否启用 R4 通道（Git 历史共变与缺陷热点加权）
 */
public record RetrievalChannels(
        /** 是否启用 R1 通道（AST 符号与源码关键词匹配） */
        boolean enableSymbolKeyword,
        /** 是否启用 R2 通道（Qdrant 代码语义向量检索） */
        boolean enableVectorSemantic,
        /** 是否启用 R3 通道（AST 静态调用图 1 跳扩展） */
        boolean enableAstCallGraph,
        /** 是否启用 R4 通道（Git 历史共变与缺陷热点加权） */
        boolean enableGitEvolution
) {

    /**
     * 构造四路通道全部启用的默认完整配置。
     *
     * @return 全通道启用配置
     */
    public static RetrievalChannels allEnabled() {
        return new RetrievalChannels(true, true, true, true);
    }

    /**
     * 构造仅开启纯语义向量检索（R2）的消融对照配置。
     *
     * @return 仅向量检索配置
     */
    public static RetrievalChannels vectorOnly() {
        return new RetrievalChannels(false, true, false, false);
    }

    /**
     * 构造仅开启关键词与 AST 调用图（R1 + R3，关闭向量与 Git 演进）的消融对照配置。
     *
     * @return 符号加调用图配置
     */
    public static RetrievalChannels symbolAndAstOnly() {
        return new RetrievalChannels(true, false, true, false);
    }
}
