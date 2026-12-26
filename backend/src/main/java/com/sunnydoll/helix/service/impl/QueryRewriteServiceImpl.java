package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.mapper.CodeSymbolNodeMapper;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.QueryRewriteResult;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.domain.po.CodeSymbolNode;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于快速模型（Gemini 4 Hydrogen, temperature=0）的 Code-HyDE 查询改写服务实现类。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueryRewriteServiceImpl implements QueryRewriteService {

    /** 注入改写 Prompt 的仓库真实核心符号词汇表最大条目数 */
    private static final int MAX_REPO_VOCAB_SYMBOLS = 40;
    /** 单次改写保留的最大缺陷模式假设条数（避免语义稀释） */
    private static final int MAX_DEFECT_HYPOTHESES = 3;
    /** 单次改写最多保留的候选标识符数量上限 */
    private static final int MAX_CANDIDATE_IDENTIFIERS = 20;
    /** 内存缓存最大条目数（超出时触发轻量清理防内存增长） */
    private static final int MAX_CACHE_ENTRIES = 256;

    /** 兜底查询改写系统提示词（外置 prompts/query-rewriter.md 缺失时使用） */
    private static final String FALLBACK_REWRITER_PROMPT =
            "你是 Java 代码语义查询改写器。请输出一个合法 JSON 代码块，包含字段："
                    + "codeSemanticQuery(字符串), candidateIdentifiers(字符串数组), "
                    + "defectHypotheses(2~3条缺陷模式假设数组), hypotheticalCodeSnippet(5~15行假想Java代码片段)。";

    private final KeywordGlossaryService keywordGlossaryService;
    private final CodeSymbolNodeMapper codeSymbolNodeMapper;
    private final ModelRouter modelRouter;

    /** (repoId + queryHash + 开关位) -> 改写结果缓存（避免同一任务重复对相同问句调用快模型） */
    private final ConcurrentHashMap<String, QueryRewriteResult> rewriteCache = new ConcurrentHashMap<>();

    /**
     * 快速模型返回的原始结构化改写 JSON 载荷。
     *
     * @param codeSemanticQuery       中英双语代码语义改写描述
     * @param candidateIdentifiers    模型推断的候选代码标识符列表
     * @param defectHypotheses        2~3 条代码级缺陷模式假设
     * @param hypotheticalCodeSnippet 5~15 行假想 Java 代码片段（Code-HyDE）
     */
    private record LlmRewritePayload(
            /** 中英双语代码语义改写描述 */
            String codeSemanticQuery,
            /** 模型推断的候选代码标识符列表 */
            List<String> candidateIdentifiers,
            /** 2~3 条代码级缺陷模式假设 */
            List<String> defectHypotheses,
            /** 5~15 行假想 Java 代码片段（Code-HyDE） */
            String hypotheticalCodeSnippet
    ) {
    }

    /**
     * 执行双路查询增强：先查仓库关键词映射表做确定性注入，再在模型可用且开关开启时调用快速模型产出 Code-HyDE 改写结果。
     *
     * @param repoId      目标仓库 ID
     * @param query       原始自然语言查询或 Issue 描述
     * @param channels    检索通道与消融开关配置
     * @param execContext 可选任务执行上下文
     * @return 结构化查询改写结果
     */
    @Override
    public QueryRewriteResult rewrite(Long repoId,
                                      String query,
                                      RetrievalChannels channels,
                                      AgentExecutionContext execContext) {
        if (query == null || query.isBlank()) {
            return new QueryRewriteResult("", List.of(), List.of(), "", List.of(), List.of(), "", false);
        }
        RetrievalChannels cfg = channels != null ? channels : RetrievalChannels.allEnabled();

        // 路径 A：零延迟确定性查询仓库自学习关键词映射表（离线或关闭 LLM 改写时依然生效）
        KeywordGlossaryService.GlossaryMatchResult glossaryMatch = cfg.enableGlossaryInjection()
                ? keywordGlossaryService.matchAndExpandIdentifiers(repoId, query)
                : KeywordGlossaryService.GlossaryMatchResult.empty();

        // 若关闭查询改写或当前无可用大模型，直接平滑降级为“原句 + 词表确定性注入”
        if (!cfg.enableQueryRewrite() || !modelRouter.isLlmAvailable()) {
            return new QueryRewriteResult(
                    query,
                    glossaryMatch.identifiers(),
                    glossaryMatch.clusterHints(),
                    "",
                    glossaryMatch.identifiers(),
                    List.of(),
                    "",
                    false
            );
        }

        // 仅在启用 LLM 改写时查缓存，缓存键包含仓库 ID、查询哈希与词表命中指纹以防词表变更后命中旧值
        String cacheKey = buildCacheKey(repoId, query, glossaryMatch.identifiers());
        QueryRewriteResult cached = rewriteCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        // 路径 B：调用快速模型（Gemini 4 Hydrogen, temperature=0）结合仓库真实词汇表与词表提示做 Code-HyDE 改写
        try {
            List<String> repoVocabulary = loadCoreRepoVocabulary(repoId);
            String systemPrompt = PromptTemplateLoader.load("query-rewriter.md", FALLBACK_REWRITER_PROMPT);
            String userPrompt = buildRewriterUserPrompt(query, glossaryMatch.clusterHints(), repoVocabulary);

            String rawResponse = modelRouter.callText(
                    ModelRouter.PRESET_FLASH,
                    0.0,
                    "QUERY_REWRITER",
                    systemPrompt,
                    userPrompt,
                    execContext);
            LlmRewritePayload parsed = JsonBlockExtractor.extractAndParse(rawResponse, LlmRewritePayload.class);

            // 合并词表确定性标识符（高优先级）与模型推断标识符，过滤泛化停用词
            LinkedHashMap<String, String> mergedIds = new LinkedHashMap<>();
            for (String id : glossaryMatch.identifiers()) {
                mergedIds.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
            }
            if (parsed.candidateIdentifiers() != null) {
                for (String id : parsed.candidateIdentifiers()) {
                    if (id == null || keywordGlossaryService.isGenericIdentifierStopword(id)) {
                        continue;
                    }
                    String trimmed = id.trim();
                    mergedIds.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
                    if (mergedIds.size() >= MAX_CANDIDATE_IDENTIFIERS) {
                        break;
                    }
                }
            }

            // 严格裁剪缺陷模式假设至 2~3 条，避免过多猜测导致向量语义稀释
            List<String> cleanHypotheses = new ArrayList<>();
            if (parsed.defectHypotheses() != null) {
                for (String h : parsed.defectHypotheses()) {
                    if (h != null && !h.isBlank()) {
                        cleanHypotheses.add(h.trim());
                        if (cleanHypotheses.size() >= MAX_DEFECT_HYPOTHESES) {
                            break;
                        }
                    }
                }
            }

            String semanticQuery = parsed.codeSemanticQuery() != null ? parsed.codeSemanticQuery().trim() : "";
            String hydeSnippet = parsed.hypotheticalCodeSnippet() != null ? parsed.hypotheticalCodeSnippet().trim() : "";
            QueryRewriteResult result = new QueryRewriteResult(
                    query,
                    glossaryMatch.identifiers(),
                    glossaryMatch.clusterHints(),
                    semanticQuery,
                    new ArrayList<>(mergedIds.values()),
                    cleanHypotheses,
                    hydeSnippet,
                    true
            );
            putCache(cacheKey, result);
            return result;
        } catch (Exception ex) {
            log.warn("仓库 {} 查询改写失败，已平滑降级为原始查询 + 词表注入: {}", repoId, ex.getMessage());
            return new QueryRewriteResult(
                    query,
                    glossaryMatch.identifiers(),
                    glossaryMatch.clusterHints(),
                    "",
                    glossaryMatch.identifiers(),
                    List.of(),
                    "",
                    false
            );
        }
    }

    /**
     * 清理指定仓库或全部仓库的查询改写缓存。
     *
     * @param repoId 仓库 ID（null 表示清空全部）
     */
    @Override
    public void clearCache(Long repoId) {
        if (repoId == null) {
            rewriteCache.clear();
            return;
        }
        String prefix = repoId + ":";
        rewriteCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    /**
     * 从 {@code code_symbol_node} 加载当前仓库最具代表性的核心业务类名与方法名词汇表，约束模型改写不产生幻觉命名。
     *
     * @param repoId 仓库 ID
     * @return 仓库核心符号词汇列表（格式 {@code ClassName#methodName} 或 {@code ClassName}）
     */
    private List<String> loadCoreRepoVocabulary(Long repoId) {
        if (repoId == null) {
            return List.of();
        }
        List<CodeSymbolNode> coreMethods = codeSymbolNodeMapper.selectList(
                new LambdaQueryWrapper<CodeSymbolNode>()
                        .eq(CodeSymbolNode::getRepoId, repoId)
                        .eq(CodeSymbolNode::getIsCoreBusiness, true)
                        .eq(CodeSymbolNode::getSymbolType, "METHOD")
                        .orderByAsc(CodeSymbolNode::getClassName)
                        .orderByAsc(CodeSymbolNode::getSymbolName)
                        .last("LIMIT " + MAX_REPO_VOCAB_SYMBOLS));
        LinkedHashSet<String> vocab = new LinkedHashSet<>();
        for (CodeSymbolNode sym : coreMethods) {
            vocab.add(sym.getClassName() + "#" + sym.getSymbolName());
        }
        if (vocab.size() < 15) {
            List<CodeSymbolNode> types = codeSymbolNodeMapper.selectList(
                    new LambdaQueryWrapper<CodeSymbolNode>()
                            .eq(CodeSymbolNode::getRepoId, repoId)
                            .in(CodeSymbolNode::getSymbolType, List.of("CLASS", "INTERFACE"))
                            .last("LIMIT " + (MAX_REPO_VOCAB_SYMBOLS - vocab.size())));
            for (CodeSymbolNode type : types) {
                vocab.add(type.getClassName());
            }
        }
        return new ArrayList<>(vocab);
    }

    /**
     * 拼装传给快速模型查询改写器的结构化用户输入（含原始故障描述、命中词表提示与仓库真实符号词汇表）。
     *
     * @param query          原始查询
     * @param glossaryHints  仓库词表命中提示
     * @param repoVocabulary 仓库真实核心类/方法词汇表
     * @return 用户提示词文本
     */
    private String buildRewriterUserPrompt(String query, List<String> glossaryHints, List<String> repoVocabulary) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 用户原始故障/需求描述\n").append(query.trim()).append("\n\n");
        if (glossaryHints != null && !glossaryHints.isEmpty()) {
            sb.append("## 本仓库已确认的业务术语映射提示（强相关，请优先沿用）\n");
            for (String hint : glossaryHints) {
                sb.append("- ").append(hint).append("\n");
            }
            sb.append("\n");
        }
        if (repoVocabulary != null && !repoVocabulary.isEmpty()) {
            sb.append("## 本仓库真实存在的核心类与方法词汇表（生成候选标识符与假想代码片段时优先复用）\n");
            sb.append(String.join(", ", repoVocabulary)).append("\n");
        }
        return sb.toString();
    }

    /**
     * 计算查询改写缓存键（由仓库 ID、归一化查询 SHA-256 摘要与词表命中标识符共同决定）。
     *
     * @param repoId              仓库 ID
     * @param query               原始查询
     * @param glossaryIdentifiers 命中的词表标识符
     * @return 缓存键字符串
     */
    private String buildCacheKey(Long repoId, String query, List<String> glossaryIdentifiers) {
        String raw = query.trim().toLowerCase(Locale.ROOT) + "|" + String.join(",", glossaryIdentifiers);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 12; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return repoId + ":" + hex;
        } catch (Exception ex) {
            return repoId + ":" + raw.hashCode();
        }
    }

    /**
     * 写入有界查询改写缓存（超出容量上限时执行轻量淘汰）。
     *
     * @param key   缓存键
     * @param value 改写结果
     */
    private void putCache(String key, QueryRewriteResult value) {
        if (rewriteCache.size() >= MAX_CACHE_ENTRIES) {
            rewriteCache.clear();
        }
        rewriteCache.put(key, value);
    }
}
