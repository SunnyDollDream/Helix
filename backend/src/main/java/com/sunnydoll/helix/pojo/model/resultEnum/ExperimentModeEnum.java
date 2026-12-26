package com.sunnydoll.helix.pojo.model.resultEnum;

import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 开源基准评测对比实验与检索消融实验模式枚举。
 */
@Getter
@RequiredArgsConstructor
public enum ExperimentModeEnum {

    /** Baseline-1：单 LLM 无检索工具单次直接修改，无多 Agent 协作与多轮修复闭环 */
    BASELINE_LLM(
            "Baseline-1（单 LLM 直接修复）",
            false,
            false,
            new RetrievalChannels(false, false, false, false, false, false)),

    /** Baseline-2：单 Agent + 基础符号/向量检索单次修改，无规划/审查分工与多轮修复闭环 */
    BASELINE_SINGLE_AGENT(
            "Baseline-2（单 Agent + 基础检索）",
            false,
            true,
            new RetrievalChannels(true, true, false, false, false, false)),

    /** 消融实验 1：仅开启纯向量语义检索（R2），关闭符号、AST 调用图、Git 演进与查询改写 */
    ABLATION_VECTOR_ONLY(
            "消融：纯向量语义检索 (R2)",
            true,
            true,
            RetrievalChannels.vectorOnly()),

    /** 消融实验 2：仅开启关键词符号与 AST 静态调用图（R1 + R3），关闭向量与 Git 演进 */
    ABLATION_SYMBOL_AST_ONLY(
            "消融：符号关键词 + AST 调用图 (R1+R3)",
            true,
            true,
            new RetrievalChannels(true, false, true, false, false, false)),

    /** 消融实验 3：去除 Git 共变热点与历史 Fix 记忆（仅保留静态 R1 + R2 + R3） */
    ABLATION_NO_GIT(
            "消融：去除 Git 共变与历史修复记忆 (R1+R2+R3)",
            true,
            true,
            new RetrievalChannels(true, true, true, false, false, false)),

    /** 消融实验 4：基础四维检索（R1+R2+R3+R4，关闭 Code-HyDE 查询改写与自学习词表注入） */
    ABLATION_RAW_FOUR_DIM(
            "消融：基础四维检索（无 Code-HyDE 与词表）",
            true,
            true,
            RetrievalChannels.rawFourChannels()),

    /** 消融实验 5：四维检索 + 自学习词表注入（关闭快模型 Code-HyDE 查询改写） */
    ABLATION_NO_HYDE(
            "消融：四维检索 + 自学习词表（无 Code-HyDE）",
            true,
            true,
            RetrievalChannels.withoutQueryRewrite()),

    /** 消融实验 6：四维检索 + Code-HyDE 查询改写（关闭仓库自学习词表注入） */
    ABLATION_NO_GLOSSARY(
            "消融：四维检索 + Code-HyDE（无自学习词表）",
            true,
            true,
            new RetrievalChannels(true, true, true, true, true, false)),

    /** Ours：完整 Helix 多 Agent 协作 + 四维演进检索 + Code-HyDE 查询改写 + 自学习词表 + 沙箱多轮闭环 */
    OURS(
            "Ours（Helix 完整多 Agent 方案）",
            true,
            true,
            RetrievalChannels.allEnabled());

    /** 实验模式中文展示标签 */
    private final String label;

    /** 是否启用多 Agent 分工与多轮沙箱自动修复闭环（false 表示单次直改基线） */
    private final boolean multiAgentPipeline;

    /** 是否在评测中启用代码检索通道（BASELINE_LLM 为 false） */
    private final boolean retrievalEnabled;

    /** 该实验模式对应的四维检索与前置增强消融开关配置 */
    private final RetrievalChannels retrievalChannels;
}
