package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.*;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.QueryRewriteResult;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.domain.po.*;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.index.*;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.QueryRewriteService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.storage.VectorIndexStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 代码库四维 RRF 混合检索与 Git 演进上下文查询服务实现类。
 */
@Service
@RequiredArgsConstructor
public class CodeRetrievalServiceImpl implements CodeRetrievalService {

    /** RRF 倒数排序平滑常数 k（业界标准值 60） */
    private static final double RRF_K = 60.0;
    /** R1（符号与关键词匹配）权重 */
    private static final double W1_SYMBOL_KEYWORD = 1.0;
    /** R2（Qdrant 语义向量召回）权重 */
    private static final double W2_VECTOR = 1.0;
    /** R3（AST 静态调用图 1 跳扩展）权重 */
    private static final double W3_CALL_GRAPH = 0.6;
    /** R4（Git 共变与缺陷热点演进）权重 */
    private static final double W4_GIT_EVOLUTION = 0.5;
    /** R4 共变扩展最小置信度下限 */
    private static final BigDecimal MIN_COCHANGE_CONFIDENCE = new BigDecimal("0.5000");

    /** R1 通道标签：AST 符号与源码关键词匹配 */
    private static final String CHANNEL_R1 = "R1_SYMBOL_KEYWORD";
    /** R2 通道标签：Qdrant 代码语义向量检索 */
    private static final String CHANNEL_R2 = "R2_VECTOR";
    /** R3 通道标签：AST 静态调用图 1 跳扩展 */
    private static final String CHANNEL_R3 = "R3_CALL_GRAPH";
    /** R4 通道标签：Git 历史共变与缺陷热点演进 */
    private static final String CHANNEL_R4 = "R4_GIT_COCHANGE";
    /** 前置增强标签：仓库自学习关键词映射词表命中注入 */
    private static final String CHANNEL_GLOSSARY = "GLOSSARY_INJECTED";
    /** 前置增强标签：快模型 Code-HyDE 多查询改写生效 */
    private static final String CHANNEL_HYDE_REWRITE = "CODE_HYDE_REWRITE";
    /** 单条混合检索结果代码预览片段最大字符数 */
    private static final int SNIPPET_MAX_CHARS = 500;

    private final CodeRepositoryMapper codeRepositoryMapper;
    private final CodeSymbolNodeMapper codeSymbolNodeMapper;
    private final CodeCallEdgeMapper codeCallEdgeMapper;
    private final CodeGitCochangeMapper codeGitCochangeMapper;
    private final CodeFileEvolutionMapper codeFileEvolutionMapper;
    private final GitRepoStorage gitRepoStorage;
    private final VectorIndexStorage vectorIndexStorage;
    private final QueryRewriteService queryRewriteService;

    /**
     * 四维多查询 RRF 融合检索入口（无任务上下文重载）。
     *
     * @param repoId   仓库 ID
     * @param query    检索问句或关键词
     * @param topK     返回数量上限（裁剪至 1~20）
     * @param channels 四路通道与改写开关（为 null 时默认全开）
     * @return 按融合得分降序排列的候选命中列表
     */
    @Override
    public List<HybridSearchHitResult> hybridSearch(Long repoId, String query, int topK, RetrievalChannels channels) {
        return hybridSearch(repoId, query, topK, channels, null);
    }

    /**
     * 四维多查询 RRF 融合检索核心实现：先执行仓库词表确定性注入与 Code-HyDE 查询改写，再按开关执行 R1/R2/R3/R4 召回并融合排序。
     *
     * @param repoId      仓库 ID
     * @param query       检索问句或关键词
     * @param topK        返回数量上限（裁剪至 1~20）
     * @param channels    四路通道与改写开关（为 null 时默认全开）
     * @param execContext 可选任务执行上下文（用于查询改写 Token 记账）
     * @return 按融合得分降序排列的候选命中列表
     */
    @Override
    public List<HybridSearchHitResult> hybridSearch(Long repoId,
                                                    String query,
                                                    int topK,
                                                    RetrievalChannels channels,
                                                    AgentExecutionContext execContext) {
        CodeRepository repo = requireRepo(repoId);
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int safeTopK = Math.min(Math.max(topK, 1), 20);
        RetrievalChannels cfg = channels != null ? channels : RetrievalChannels.allEnabled();
        Path mirrorDir = Path.of(repo.getLocalBasePath());

        // 前置增强：确定性仓库词表匹配 + 可选快模型 Code-HyDE 查询改写（离线/关闭时自动降级保留原句与词表词）
        QueryRewriteResult rewrite = queryRewriteService.rewrite(repoId, query, cfg, execContext);

        // 本仓库全部非 FIELD 符号节点列表（方法与类型），用于多通道候选归一化
        List<CodeSymbolNode> allSymbols = codeSymbolNodeMapper.selectList(new LambdaQueryWrapper<CodeSymbolNode>()
                .eq(CodeSymbolNode::getRepoId, repoId)
                .ne(CodeSymbolNode::getSymbolType, "FIELD"));
        // 符号主键 ID -> 符号实体查表
        Map<Long, CodeSymbolNode> symbolById = allSymbols.stream()
                .collect(Collectors.toMap(CodeSymbolNode::getId, Function.identity()));
        // 文件相对路径 -> 该文件内包含的 AST 符号列表
        Map<String, List<CodeSymbolNode>> symbolsByFile = allSymbols.stream()
                .collect(Collectors.groupingBy(CodeSymbolNode::getFilePath));
        // 合并原始查询分词与候选代码标识符（含词表命中词）后的小写去重检索词列表
        List<String> tokens = mergeTokensWithIdentifiers(tokenizeQuery(query), rewrite.candidateIdentifiers());
        // 词表确定性命中标识符小写集合（用于在 R1 中对已验证领域标识符给予优先加分）
        Set<String> glossaryLowerIds = rewrite.matchedGlossaryIdentifiers().stream()
                .map(id -> id.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        // 符号主键 ID -> RRF 融合得分与命中通道累加器
        Map<Long, RrfCandidate> fusedMap = new LinkedHashMap<>();
        // R1 通道（符号与关键词）按相关性排序的符号 ID 列表
        List<Long> r1Ids = List.of();
        // R2 通道（多查询与 Code-HyDE 语义向量）按融合相似度排序的符号 ID 列表
        List<Long> r2Ids = List.of();

        // R1：AST 符号名/路径匹配 + 候选标识符加权 + 镜像源码关键字全文匹配
        if (cfg.enableSymbolKeyword()) {
            r1Ids = recallSymbolAndKeyword(repoId, mirrorDir, allSymbols, symbolsByFile, tokens, glossaryLowerIds, 25);
            accumulateRrf(fusedMap, r1Ids, symbolById, W1_SYMBOL_KEYWORD, CHANNEL_R1);
        }

        // R2：Qdrant code_chunks 多查询向量召回（原句保底 + 代码语义描述 + Code-HyDE 假想代码片段 + 缺陷模式假设）
        if (cfg.enableVectorSemantic()) {
            r2Ids = recallVectorMultiQuery(repoId, rewrite, allSymbols, symbolById, 20);
            accumulateRrf(fusedMap, r2Ids, symbolById, W2_VECTOR, CHANNEL_R2);
        }

        // 标注生效的前置增强通道标签，方便工作台与评测报告可观测回溯
        if (!glossaryLowerIds.isEmpty()) {
            fusedMap.values().forEach(c -> c.channels.add(CHANNEL_GLOSSARY));
        }
        if (rewrite.rewriteApplied()) {
            fusedMap.values().forEach(c -> c.channels.add(CHANNEL_HYDE_REWRITE));
        }

        // R1 与 R2 交替提取的 Top-5 核心种子符号 ID，用于驱动 R3 调用图与 R4 共变图扩展
        List<Long> seedSymbolIds = collectTopSeeds(r1Ids, r2Ids, 5);

        // R3：AST 静态调用图 1 跳上下游扩展（优先 IMPL_DISPATCH 接口单实现派发边）
        if (cfg.enableAstCallGraph() && !seedSymbolIds.isEmpty()) {
            List<Long> r3Ids = recallAstCallNeighbors(repoId, seedSymbolIds, symbolById, 15);
            accumulateRrf(fusedMap, r3Ids, symbolById, W3_CALL_GRAPH, CHANNEL_R3);
        }

        // 文件相对路径 -> 文件 Git 演进热度实体查表（供 R4 共变加权与热点微调复用）
        Map<String, CodeFileEvolution> evoByFile = Map.of();
        if (cfg.enableGitEvolution()) {
            evoByFile = codeFileEvolutionMapper.selectList(
                            new LambdaQueryWrapper<CodeFileEvolution>().eq(CodeFileEvolution::getRepoId, repoId))
                    .stream()
                    .collect(Collectors.toMap(CodeFileEvolution::getFilePath, Function.identity(), (a, b) -> a));

            // 种子符号所属的去重源文件路径列表（作为 Git 共变图扩展起点）
            List<String> seedFiles = seedSymbolIds.stream()
                    .map(symbolById::get)
                    .filter(Objects::nonNull)
                    .map(CodeSymbolNode::getFilePath)
                    .distinct()
                    .limit(5)
                    .toList();
            if (!seedFiles.isEmpty()) {
                List<Long> r4Ids = recallGitCochangeSymbols(repoId, seedFiles, symbolsByFile, evoByFile, tokens, 15);
                accumulateRrf(fusedMap, r4Ids, symbolById, W4_GIT_EVOLUTION, CHANNEL_R4);
            }
            // 对历史缺陷热点文件叠加轻微 tie-breaker 加权，在 RRF 接近时优先展示缺陷高发区域
            for (RrfCandidate candidate : fusedMap.values()) {
                CodeFileEvolution evo = evoByFile.get(candidate.symbol.getFilePath());
                if (evo != null && evo.getHotspotScore() != null) {
                    candidate.score += 0.002 * evo.getHotspotScore().doubleValue();
                }
            }
        }

        return fusedMap.values().stream()
                .sorted(Comparator.comparingDouble((RrfCandidate c) -> c.score).reversed())
                .limit(safeTopK)
                .map(c -> {
                    CodeSymbolNode sym = c.symbol;
                    String snippet = gitRepoStorage.readLineWindow(
                            repoId, mirrorDir, sym.getFilePath(), sym.getStartLine(), sym.getEndLine(), SNIPPET_MAX_CHARS);
                    return new HybridSearchHitResult(
                            sym.getId(),
                            sym.getFilePath(),
                            sym.getClassName(),
                            sym.getSymbolName(),
                            sym.getSymbolType(),
                            sym.getSignature(),
                            sym.getStartLine(),
                            sym.getEndLine(),
                            round6(c.score),
                            new ArrayList<>(c.channels),
                            snippet
                    );
                })
                .toList();
    }

    /**
     * REST 接口包装：以默认四路全开配置执行混合检索。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回上限
     * @return 统一响应封装结果
     */
    @Override
    public CommonResult<List<HybridSearchHitResult>> hybridSearchApi(Long repoId, String query, int topK) {
        return CommonResult.success(hybridSearch(repoId, query, topK, RetrievalChannels.allEnabled()));
    }

    /**
     * 按类名或方法名匹配符号并关联加载其 1 跳上下游调用关系（精确匹配优先于子串匹配）。
     *
     * @param repoId      仓库 ID
     * @param symbolQuery 符号关键字
     * @param limit       返回条数上限（裁剪至 1~30）
     * @return 符号及调用链上下文列表
     */
    @Override
    public List<SymbolCallContextResult> findSymbolAndCalls(Long repoId, String symbolQuery, int limit) {
        requireRepo(repoId);
        if (symbolQuery == null || symbolQuery.isBlank()) {
            return List.of();
        }
        int safeLimit = Math.min(Math.max(limit, 1), 30);
        String needle = symbolQuery.trim();
        String lowerNeedle = needle.toLowerCase(Locale.ROOT);

        List<CodeSymbolNode> matched = codeSymbolNodeMapper.selectList(new LambdaQueryWrapper<CodeSymbolNode>()
                .eq(CodeSymbolNode::getRepoId, repoId)
                .ne(CodeSymbolNode::getSymbolType, "FIELD")
                .and(w -> w.like(CodeSymbolNode::getSymbolName, needle)
                        .or().like(CodeSymbolNode::getClassName, needle)));
        if (matched.isEmpty()) {
            return List.of();
        }

        // 排序优先级：精确符号名 > 方法节点 > 精确类名 > 其余子串命中
        List<CodeSymbolNode> ranked = matched.stream()
                .sorted(Comparator
                        .comparingInt((CodeSymbolNode s) -> symbolMatchPriority(s, lowerNeedle))
                        .thenComparing(CodeSymbolNode::getId))
                .limit(safeLimit)
                .toList();

        // 命中排序后目标符号的主键 ID 列表，用于一次性查询上下游关联边
        List<Long> ids = ranked.stream().map(CodeSymbolNode::getId).toList();
        // 以目标符号为调用方或被调方的全部 1 跳调用边
        List<CodeCallEdge> relatedEdges = codeCallEdgeMapper.selectList(new LambdaQueryWrapper<CodeCallEdge>()
                .eq(CodeCallEdge::getRepoId, repoId)
                .and(w -> w.in(CodeCallEdge::getCallerSymbolId, ids)
                        .or().in(CodeCallEdge::getCalleeSymbolId, ids)));

        // 所有关联边两端涉及的符号 ID 集合（用于批量回查避免 N+1）
        Set<Long> neighborIds = new HashSet<>();
        for (CodeCallEdge edge : relatedEdges) {
            neighborIds.add(edge.getCallerSymbolId());
            neighborIds.add(edge.getCalleeSymbolId());
        }
        // 上下游关联符号 ID -> 符号实体查表
        Map<Long, CodeSymbolNode> neighborMap = neighborIds.isEmpty()
                ? Map.of()
                : codeSymbolNodeMapper.selectByIds(neighborIds).stream()
                .collect(Collectors.toMap(CodeSymbolNode::getId, Function.identity()));

        // 调用方符号 ID -> 出边（调用下游）列表
        Map<Long, List<CodeCallEdge>> outgoingMap = relatedEdges.stream()
                .collect(Collectors.groupingBy(CodeCallEdge::getCallerSymbolId));
        // 被调方符号 ID -> 入边（上游调用者）列表
        Map<Long, List<CodeCallEdge>> incomingMap = relatedEdges.stream()
                .collect(Collectors.groupingBy(CodeCallEdge::getCalleeSymbolId));

        return ranked.stream().map(sym -> {
            List<SymbolCallContextResult.CallRelationItem> outgoing = outgoingMap
                    .getOrDefault(sym.getId(), List.of()).stream()
                    .map(e -> toCallRelationItem(neighborMap.get(e.getCalleeSymbolId()), e.getEdgeType()))
                    .filter(Objects::nonNull)
                    .toList();
            List<SymbolCallContextResult.CallRelationItem> incoming = incomingMap
                    .getOrDefault(sym.getId(), List.of()).stream()
                    .map(e -> toCallRelationItem(neighborMap.get(e.getCallerSymbolId()), e.getEdgeType()))
                    .filter(Objects::nonNull)
                    .toList();
            return new SymbolCallContextResult(
                    sym.getId(),
                    sym.getFilePath(),
                    sym.getClassName(),
                    sym.getSymbolType(),
                    sym.getSymbolName(),
                    sym.getSignature(),
                    sym.getStartLine(),
                    sym.getEndLine(),
                    outgoing,
                    incoming
            );
        }).toList();
    }

    /**
     * REST 接口包装：查询符号与 1 跳调用链。
     *
     * @param repoId      仓库 ID
     * @param symbolQuery 符号关键字
     * @param limit       返回上限
     * @return 统一响应封装结果
     */
    @Override
    public CommonResult<List<SymbolCallContextResult>> findSymbolAndCallsApi(Long repoId, String symbolQuery, int limit) {
        return CommonResult.success(findSymbolAndCalls(repoId, symbolQuery, limit));
    }

    /**
     * 查询源文件的有向 Git 共变关联文件，并补充每个关联文件的历史提交数、修复次数与热点评分。
     *
     * @param repoId   仓库 ID
     * @param filePath 源文件路径
     * @param topK     返回数量上限（裁剪至 1~30）
     * @return 共变关联项列表
     */
    @Override
    public List<GitCochangeItemResult> getGitCochange(Long repoId, String filePath, int topK) {
        requireRepo(repoId);
        if (filePath == null || filePath.isBlank()) {
            return List.of();
        }
        int safeTopK = Math.min(Math.max(topK, 1), 30);
        String normalizedPath = normalizeRelPath(filePath);

        List<CodeGitCochange> rows = codeGitCochangeMapper.selectList(new LambdaQueryWrapper<CodeGitCochange>()
                .eq(CodeGitCochange::getRepoId, repoId)
                .eq(CodeGitCochange::getFileA, normalizedPath)
                .orderByDesc(CodeGitCochange::getConfidence)
                .orderByDesc(CodeGitCochange::getCochangeCount)
                .last("LIMIT " + safeTopK));
        if (rows.isEmpty()) {
            return List.of();
        }
        // 待批量关联查询演进热度的共变目标文件路径集合
        Set<String> targetFiles = rows.stream().map(CodeGitCochange::getFileB).collect(Collectors.toSet());
        // 关联文件路径 -> 文件演进热度实体查表
        Map<String, CodeFileEvolution> evoMap = codeFileEvolutionMapper.selectList(new LambdaQueryWrapper<CodeFileEvolution>()
                        .eq(CodeFileEvolution::getRepoId, repoId)
                        .in(CodeFileEvolution::getFilePath, targetFiles))
                .stream()
                .collect(Collectors.toMap(CodeFileEvolution::getFilePath, Function.identity(), (a, b) -> a));

        return rows.stream().map(row -> {
            CodeFileEvolution evo = evoMap.get(row.getFileB());
            return new GitCochangeItemResult(
                    row.getFileB(),
                    row.getCochangeCount() != null ? row.getCochangeCount() : 0,
                    row.getConfidence() != null ? row.getConfidence().doubleValue() : 0.0,
                    evo != null && evo.getCommitCount() != null ? evo.getCommitCount() : 0,
                    evo != null && evo.getBugfixCount() != null ? evo.getBugfixCount() : 0,
                    evo != null && evo.getHotspotScore() != null ? evo.getHotspotScore().doubleValue() : 0.0
            );
        }).toList();
    }

    /**
     * REST 接口包装：查询文件的 Git 共变关联列表。
     *
     * @param repoId   仓库 ID
     * @param filePath 源文件路径
     * @param topK     返回上限
     * @return 统一响应封装结果
     */
    @Override
    public CommonResult<List<GitCochangeItemResult>> getGitCochangeApi(Long repoId, String filePath, int topK) {
        return CommonResult.success(getGitCochange(repoId, filePath, topK));
    }

    /**
     * 委托 {@link GitRepoStorage#blameLineRange(Long, Path, String, int, int)} 在读锁与路径护栏保护下执行 Blame 溯源。
     *
     * @param repoId    仓库 ID
     * @param filePath  文件相对路径
     * @param startLine 起始行号（1-based）
     * @param endLine   结束行号（1-based）
     * @return Blame 段落列表
     */
    @Override
    public List<GitBlameLineResult> getGitBlameContext(Long repoId, String filePath, int startLine, int endLine) {
        CodeRepository repo = requireRepo(repoId);
        return gitRepoStorage.blameLineRange(repoId, Path.of(repo.getLocalBasePath()), filePath, startLine, endLine);
    }

    /**
     * REST 接口包装：查询指定文件行区间的 Git Blame 溯源上下文。
     *
     * @param repoId    仓库 ID
     * @param filePath  文件相对路径
     * @param startLine 起始行号
     * @param endLine   结束行号
     * @return 统一响应封装结果
     */
    @Override
    public CommonResult<List<GitBlameLineResult>> getGitBlameContextApi(Long repoId, String filePath, int startLine, int endLine) {
        return CommonResult.success(getGitBlameContext(repoId, filePath, startLine, endLine));
    }

    /**
     * 委托 {@link VectorIndexStorage#searchFixHistory(Long, String, int)} 检索历史相似修复提交范例。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回上限
     * @return 历史修复范例列表
     */
    @Override
    public List<SimilarFixCommitResult> searchSimilarFixCommits(Long repoId, String query, int topK) {
        requireRepo(repoId);
        return vectorIndexStorage.searchFixHistory(repoId, query, topK);
    }

    /**
     * REST 接口包装：检索历史相似 Bugfix 修复范例。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回上限
     * @return 统一响应封装结果
     */
    @Override
    public CommonResult<List<SimilarFixCommitResult>> searchSimilarFixCommitsApi(Long repoId, String query, int topK) {
        return CommonResult.success(searchSimilarFixCommits(repoId, query, topK));
    }

    /**
     * R1 通道：综合 AST 符号名称/类/路径/Javadoc 匹配分、词表确认标识符加分与镜像源码行级关键字匹配分，产出 Top-N 符号 ID 排序列表。
     *
     * @param repoId           仓库 ID
     * @param mirrorDir        本地镜像目录
     * @param allSymbols       本仓库全部非 FIELD 符号列表
     * @param symbolsByFile    按文件路径分组的符号映射
     * @param tokens           融合原句与候选标识符后的小写检索词列表
     * @param glossaryLowerIds 词表确定性命中的小写候选标识符集合
     * @param limit            通道召回上限
     * @return 按得分降序排列的符号 ID 列表
     */
    private List<Long> recallSymbolAndKeyword(Long repoId,
                                              Path mirrorDir,
                                              List<CodeSymbolNode> allSymbols,
                                              Map<String, List<CodeSymbolNode>> symbolsByFile,
                                              List<String> tokens,
                                              Set<String> glossaryLowerIds,
                                              int limit) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        // 符号主键 ID -> R1 通道关键词与符号综合打分累加表
        Map<Long, Double> scores = new HashMap<>();
        for (CodeSymbolNode sym : allSymbols) {
            double score = 0.0;
            String symLower = sym.getSymbolName().toLowerCase(Locale.ROOT);
            String clsLower = sym.getClassName().toLowerCase(Locale.ROOT);
            String sigLower = sym.getSignature() != null ? sym.getSignature().toLowerCase(Locale.ROOT) : "";
            String pathLower = sym.getFilePath().toLowerCase(Locale.ROOT);
            String docLower = sym.getJavadocSummary() != null ? sym.getJavadocSummary().toLowerCase(Locale.ROOT) : "";

            for (String token : tokens) {
                // 经仓库术语词表确认注入的候选标识符获得适度加成，使业务黑话快速对齐真实代码符号
                double boost = glossaryLowerIds.contains(token) ? 1.35 : 1.0;
                if (symLower.equals(token) || clsLower.equals(token)) {
                    score += 10.0 * boost;
                } else if (symLower.contains(token) || clsLower.contains(token)) {
                    score += 5.0 * boost;
                }
                if (sigLower.contains(token) || pathLower.contains(token)) {
                    score += 2.0 * boost;
                }
                if (!docLower.isEmpty() && docLower.contains(token)) {
                    score += 2.0;
                }
            }
            if (score > 0.0) {
                // 核心业务实现方法优先于 1 行接口声明与测试代码，提升缺陷定位 Top-K 精度
                if ("METHOD".equals(sym.getSymbolType())) {
                    score += 1.5;
                }
                if (Boolean.TRUE.equals(sym.getIsCoreBusiness())) {
                    score += 3.5;
                }
                if (sym.getFilePath().startsWith("src/test/") || sym.getFilePath().contains("/src/test/")) {
                    score *= 0.7;
                }
                scores.put(sym.getId(), score);
            }
        }

        // 补充镜像源码文本行检索命中，将其映射回覆盖该行号的最内层 AST 符号（优先 METHOD）
        List<GitRepoStorage.TextSearchMatch> textHits = gitRepoStorage.searchTextInMirror(repoId, mirrorDir, tokens, 40);
        for (GitRepoStorage.TextSearchMatch hit : textHits) {
            CodeSymbolNode enclosing = findEnclosingSymbol(symbolsByFile.get(hit.filePath()), hit.lineNumber());
            if (enclosing != null) {
                scores.merge(enclosing.getId(), 3.0, Double::sum);
            }
        }

        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * R2 多查询通道：融合原始查询（保底基准）、代码语义改写、Code-HyDE 假想 Java 代码片段及 2~3 条缺陷模式假设，
     * 通过内部 RRF 归并得到综合语义召回符号列表。
     *
     * @param repoId     仓库 ID
     * @param rewrite    查询改写与词表匹配结果
     * @param allSymbols 本仓库全部非 FIELD 符号列表
     * @param symbolById 符号主键索引
     * @param topK       每路向量召回与最终归并上限
     * @return 按多查询语义 RRF 降序排列的符号 ID 列表
     */
    private List<Long> recallVectorMultiQuery(Long repoId,
                                              QueryRewriteResult rewrite,
                                              List<CodeSymbolNode> allSymbols,
                                              Map<Long, CodeSymbolNode> symbolById,
                                              int topK) {
        // 构造 R2 多查询子集合（权重随子查询类型区分，始终保留原句基准路防漂移）
        List<WeightedSubQuery> subQueries = new ArrayList<>();
        String baseQuery = rewrite.originalQuery();
        // 离线未启用 LLM 改写但命中了词表时，将词表标识符直接拼入基准向量问句
        if (!rewrite.rewriteApplied() && !rewrite.matchedGlossaryIdentifiers().isEmpty()) {
            baseQuery = baseQuery + " " + String.join(" ", rewrite.matchedGlossaryIdentifiers());
        }
        subQueries.add(new WeightedSubQuery(baseQuery, 1.0));

        if (rewrite.rewriteApplied()) {
            if (rewrite.codeSemanticQuery() != null && !rewrite.codeSemanticQuery().isBlank()) {
                subQueries.add(new WeightedSubQuery(rewrite.codeSemanticQuery(), 1.0));
            }
            // Code-HyDE 假想代码片段在代码向量空间与真实 Java 方法同模态匹配，赋予较高权重 1.15
            if (rewrite.hypotheticalCodeSnippet() != null && !rewrite.hypotheticalCodeSnippet().isBlank()) {
                subQueries.add(new WeightedSubQuery(rewrite.hypotheticalCodeSnippet(), 1.15));
            }
            if (rewrite.defectHypotheses() != null) {
                for (String hypothesis : rewrite.defectHypotheses()) {
                    if (hypothesis != null && !hypothesis.isBlank()) {
                        subQueries.add(new WeightedSubQuery(hypothesis, 0.7));
                    }
                }
            }
        }

        if (subQueries.size() == 1) {
            return recallVectorSemantic(repoId, subQueries.getFirst().queryText(), allSymbols, symbolById, topK);
        }

        // 符号 ID -> 多路向量子查询内部 RRF 得分累加表
        Map<Long, Double> multiRrf = new LinkedHashMap<>();
        for (WeightedSubQuery sq : subQueries) {
            List<Long> singleHits = recallVectorSemantic(repoId, sq.queryText(), allSymbols, symbolById, topK);
            for (int i = 0; i < singleHits.size(); i++) {
                double contrib = sq.weight() / (RRF_K + (i + 1));
                multiRrf.merge(singleHits.get(i), contrib, Double::sum);
            }
        }
        return multiRrf.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(topK)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * 将原始问句分词与候选代码标识符列表（含驼峰拆分）合并为有序去重的小写检索词集合。
     *
     * @param baseTokens           原始查询分词列表
     * @param candidateIdentifiers 词表与改写器产出的候选代码标识符列表
     * @return 合并去重后的检索词列表
     */
    private List<String> mergeTokensWithIdentifiers(List<String> baseTokens, List<String> candidateIdentifiers) {
        LinkedHashSet<String> merged = new LinkedHashSet<>(baseTokens);
        if (candidateIdentifiers != null) {
            for (String id : candidateIdentifiers) {
                if (id == null || id.isBlank()) {
                    continue;
                }
                merged.addAll(tokenizeQuery(id));
            }
        }
        return new ArrayList<>(merged);
    }

    /**
     * R2 多查询子问句与融合权重载体。
     *
     * @param queryText 子查询文本（原始描述、双语代码语义、假想 Java 代码片段或缺陷假设）
     * @param weight    该子查询在 R2 内部 RRF 融合中的相对权重
     */
    private record WeightedSubQuery(
            /** 子查询文本 */
            String queryText,
            /** 相对融合权重 */
            double weight
    ) {
    }

    /**
     * R2 通道：调用 {@link VectorIndexStorage#searchCodeChunks(Long, String, int)} 召回语义相似代码块并映射至本库符号 ID。
     *
     * @param repoId     仓库 ID
     * @param query      检索问句
     * @param allSymbols 本仓库全部符号（用于 symbolId 缺失时的路径+签名回退匹配）
     * @param symbolById 符号主键索引
     * @param topK       向量召回上限
     * @return 按语义相似度降序排列的符号 ID 列表
     */
    private List<Long> recallVectorSemantic(Long repoId,
                                            String query,
                                            List<CodeSymbolNode> allSymbols,
                                            Map<Long, CodeSymbolNode> symbolById,
                                            int topK) {
        List<VectorIndexStorage.VectorCodeHit> hits = vectorIndexStorage.searchCodeChunks(repoId, query, topK);
        if (hits.isEmpty()) {
            return List.of();
        }
        // 已解析出本库符号 ID 的有序去重召回列表
        List<Long> resolved = new ArrayList<>();
        // 已收录符号 ID 去重集合（同一方法多个切片命中时保留最高排名）
        Set<Long> seen = new HashSet<>();
        for (VectorIndexStorage.VectorCodeHit hit : hits) {
            Long id = hit.symbolId();
            if (id != null && symbolById.containsKey(id)) {
                if (seen.add(id)) {
                    resolved.add(id);
                }
                continue;
            }
            // 若向量元数据中未携带 symbolId，则按 filePath + methodName 回退匹配本地符号表
            for (CodeSymbolNode sym : allSymbols) {
                if (sym.getFilePath().equals(hit.filePath())
                        && sym.getSymbolName().equals(hit.methodName())
                        && seen.add(sym.getId())) {
                    resolved.add(sym.getId());
                    break;
                }
            }
        }
        return resolved;
    }

    /**
     * R3 通道：基于种子符号集合沿 {@code code_call_edge} 做 1 跳上下游调用图扩展（优先 {@code IMPL_DISPATCH} 实现派发边）。
     *
     * @param repoId        仓库 ID
     * @param seedSymbolIds R1/R2 合并前 5 个种子符号 ID
     * @param symbolById    符号主键映射
     * @param limit         通道召回上限
     * @return 1 跳扩展邻居符号 ID 列表
     */
    private List<Long> recallAstCallNeighbors(Long repoId,
                                              List<Long> seedSymbolIds,
                                              Map<Long, CodeSymbolNode> symbolById,
                                              int limit) {
        List<CodeCallEdge> edges = codeCallEdgeMapper.selectList(new LambdaQueryWrapper<CodeCallEdge>()
                .eq(CodeCallEdge::getRepoId, repoId)
                .and(w -> w.in(CodeCallEdge::getCallerSymbolId, seedSymbolIds)
                        .or().in(CodeCallEdge::getCalleeSymbolId, seedSymbolIds)));
        if (edges.isEmpty()) {
            return List.of();
        }
        // 种子符号 ID 快速查找集合，用于区分边上的对端邻居符号
        Set<Long> seedSet = new HashSet<>(seedSymbolIds);
        // 优先排入 IMPL_DISPATCH（直达业务实现方法），其次优先排入核心业务方法，避免 1 行接口声明挤占 Top-K
        List<CodeCallEdge> sortedEdges = edges.stream()
                .sorted(Comparator
                        .comparingInt((CodeCallEdge e) -> "IMPL_DISPATCH".equals(e.getEdgeType()) ? 0 : 1)
                        .thenComparingInt(e -> {
                            Long cid = seedSet.contains(e.getCallerSymbolId()) ? e.getCalleeSymbolId() : e.getCallerSymbolId();
                            CodeSymbolNode node = symbolById.get(cid);
                            return (node != null && Boolean.TRUE.equals(node.getIsCoreBusiness())) ? 0 : 1;
                        }))
                .toList();

        // 1 跳扩展召回的有序邻居符号 ID 列表
        List<Long> neighbors = new ArrayList<>();
        // 邻居符号 ID 去重集合
        Set<Long> seen = new HashSet<>();
        for (CodeCallEdge edge : sortedEdges) {
            Long candidateId = seedSet.contains(edge.getCallerSymbolId())
                    ? edge.getCalleeSymbolId()
                    : edge.getCallerSymbolId();
            if (candidateId != null && symbolById.containsKey(candidateId) && seen.add(candidateId)) {
                neighbors.add(candidateId);
                if (neighbors.size() >= limit) {
                    break;
                }
            }
        }
        return neighbors;
    }

    /**
     * R4 通道：依据种子文件集合查询高频 Git 共变关联文件（{@code confidence >= 0.50}），将其核心业务方法映射到检索候选列表。
     *
     * @param repoId        仓库 ID
     * @param seedFiles     种子文件路径列表
     * @param symbolsByFile 按文件路径分组的符号映射
     * @param evoByFile     文件演进热度映射
     * @param tokens        分词后的检索词列表
     * @param limit         通道召回上限
     * @return 按共变置信度与热点排序的符号 ID 列表
     */
    private List<Long> recallGitCochangeSymbols(Long repoId,
                                                List<String> seedFiles,
                                                Map<String, List<CodeSymbolNode>> symbolsByFile,
                                                Map<String, CodeFileEvolution> evoByFile,
                                                List<String> tokens,
                                                int limit) {
        // 放宽单次 SQL 查询条数并在内存中按 fileB 去重聚合，避免多种子文件等置信度时过早截断目标共变业务文件
        List<CodeGitCochange> cochanges = codeGitCochangeMapper.selectList(new LambdaQueryWrapper<CodeGitCochange>()
                .eq(CodeGitCochange::getRepoId, repoId)
                .in(CodeGitCochange::getFileA, seedFiles)
                .ge(CodeGitCochange::getConfidence, MIN_COCHANGE_CONFIDENCE)
                .orderByDesc(CodeGitCochange::getConfidence)
                .orderByDesc(CodeGitCochange::getCochangeCount)
                .last("LIMIT 60"));
        if (cochanges.isEmpty()) {
            return List.of();
        }

        // 符号主键 ID -> 共变置信度与热点综合加权分（多条共变边命中同一方法时取最大值）
        Map<Long, Double> scored = new LinkedHashMap<>();
        for (CodeGitCochange row : cochanges) {
            List<CodeSymbolNode> fileSymbols = symbolsByFile.get(row.getFileB());
            if (fileSymbols == null || fileSymbols.isEmpty()) {
                continue;
            }
            double conf = row.getConfidence() != null ? row.getConfidence().doubleValue() : 0.5;
            CodeFileEvolution evo = evoByFile.get(row.getFileB());
            double hotspot = (evo != null && evo.getHotspotScore() != null) ? evo.getHotspotScore().doubleValue() : 0.0;

            List<CodeSymbolNode> prioritized = fileSymbols.stream()
                    .filter(s -> Boolean.TRUE.equals(s.getIsCoreBusiness()))
                    .toList();
            if (prioritized.isEmpty()) {
                prioritized = fileSymbols.stream()
                        .filter(s -> "METHOD".equals(s.getSymbolType()))
                        .toList();
            }
            if (prioritized.isEmpty()) {
                prioritized = fileSymbols;
            }
            for (CodeSymbolNode sym : prioritized) {
                double coreBonus = Boolean.TRUE.equals(sym.getIsCoreBusiness()) ? 0.5 : 0.0;
                double tokenBonus = computeSimpleTokenOverlap(sym, tokens) * 0.25;
                double weight = conf + 0.3 * hotspot + coreBonus + tokenBonus;
                scored.merge(sym.getId(), weight, Math::max);
            }
        }
        return scored.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * 将单路召回的有序符号 ID 列表按公式 {@code weight / (60 + rank)} 累加进 RRF 融合表，并记录命中的通道标签。
     *
     * @param fusedMap    RRF 候选累加表
     * @param rankedIds   单路召回的有序符号 ID 列表
     * @param symbolById  符号主键映射
     * @param weight      当前通道权重
     * @param channelName 当前通道标签名
     */
    private void accumulateRrf(Map<Long, RrfCandidate> fusedMap,
                               List<Long> rankedIds,
                               Map<Long, CodeSymbolNode> symbolById,
                               double weight,
                               String channelName) {
        for (int i = 0; i < rankedIds.size(); i++) {
            Long id = rankedIds.get(i);
            CodeSymbolNode sym = symbolById.get(id);
            if (sym == null) {
                continue;
            }
            // RRF 排名 rank 从 1 开始
            double contribution = weight / (RRF_K + (i + 1));
            RrfCandidate candidate = fusedMap.computeIfAbsent(id, k -> new RrfCandidate(sym));
            candidate.score += contribution;
            candidate.channels.add(channelName);
        }
    }

    /**
     * 交替合并 R1 与 R2 召回结果，提取去重后的前 {@code maxSeeds} 个种子符号 ID 供 R3/R4 扩展。
     *
     * @param r1Ids    R1 召回 ID 列表
     * @param r2Ids    R2 召回 ID 列表
     * @param maxSeeds 最大种子数量
     * @return 种子符号 ID 列表
     */
    private List<Long> collectTopSeeds(List<Long> r1Ids, List<Long> r2Ids, int maxSeeds) {
        // 交替抽取并保序去重的种子符号 ID 集合
        LinkedHashSet<Long> seeds = new LinkedHashSet<>();
        int maxLen = Math.max(r1Ids.size(), r2Ids.size());
        for (int i = 0; i < maxLen && seeds.size() < maxSeeds; i++) {
            if (i < r1Ids.size()) {
                seeds.add(r1Ids.get(i));
            }
            if (seeds.size() < maxSeeds && i < r2Ids.size()) {
                seeds.add(r2Ids.get(i));
            }
        }
        return new ArrayList<>(seeds);
    }

    /**
     * 在给定文件的符号列表中定位覆盖目标行号的最内层符号（优先匹配行区间最窄的 METHOD 符号）。
     *
     * @param fileSymbols 文件内全部非 FIELD 符号列表
     * @param lineNumber  命中源码行号（1-based）
     * @return 最内层覆盖符号，未覆盖时返回 null
     */
    private CodeSymbolNode findEnclosingSymbol(List<CodeSymbolNode> fileSymbols, int lineNumber) {
        if (fileSymbols == null || fileSymbols.isEmpty()) {
            return null;
        }
        return fileSymbols.stream()
                .filter(s -> s.getStartLine() <= lineNumber && lineNumber <= s.getEndLine())
                .min(Comparator
                        .comparingInt((CodeSymbolNode s) -> "METHOD".equals(s.getSymbolType()) ? 0 : 1)
                        .thenComparingInt(s -> s.getEndLine() - s.getStartLine()))
                .orElse(null);
    }

    /**
     * 计算符号名/类名/签名与查询词列表的简单命中个数，用于 R4 共变文件内的方法优先级排序。
     *
     * @param sym    符号节点
     * @param tokens 查询词列表
     * @return 命中的查询词数量
     */
    private int computeSimpleTokenOverlap(CodeSymbolNode sym, List<String> tokens) {
        String combined = (sym.getClassName() + " " + sym.getSymbolName() + " "
                + (sym.getSignature() != null ? sym.getSignature() : "")).toLowerCase(Locale.ROOT);
        int count = 0;
        for (String token : tokens) {
            if (combined.contains(token)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 将查询问句拆分为小写检索词列表（支持标点切分与英文驼峰标识符拆分，过滤单字符噪声）。
     *
     * @param query 原始查询文本
     * @return 去重小写检索词列表
     */
    private List<String> tokenizeQuery(String query) {
        // 保序去重的小写检索词集合（含完整词与驼峰拆分后的子词）
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        for (String part : query.split("[^\\p{L}\\p{N}_]+")) {
            if (part.length() < 2) {
                continue;
            }
            tokens.add(part.toLowerCase(Locale.ROOT));
            String camelSplit = part.replaceAll("([a-z])([A-Z])", "$1 $2");
            for (String sub : camelSplit.split("\\s+")) {
                if (sub.length() >= 2) {
                    tokens.add(sub.toLowerCase(Locale.ROOT));
                }
            }
        }
        return new ArrayList<>(tokens);
    }

    /**
     * 计算符号精确匹配排序优先级（值越小优先级越高：精确方法名 > 精确类名 > 方法子串 > 类子串）。
     *
     * @param sym         符号节点
     * @param lowerNeedle 小写查询词
     * @return 优先级序号
     */
    private int symbolMatchPriority(CodeSymbolNode sym, String lowerNeedle) {
        boolean exactSym = sym.getSymbolName().toLowerCase(Locale.ROOT).equals(lowerNeedle);
        boolean exactCls = sym.getClassName().toLowerCase(Locale.ROOT).equals(lowerNeedle);
        boolean isMethod = "METHOD".equals(sym.getSymbolType());
        if (exactSym && isMethod) {
            return 0;
        }
        if (exactSym || exactCls) {
            return 1;
        }
        return isMethod ? 2 : 3;
    }

    /**
     * 将邻居符号实体与调用边类型转换为 {@link SymbolCallContextResult.CallRelationItem}。
     *
     * @param node     邻居符号实体（不存在时返回 null）
     * @param edgeType 调用边类型
     * @return 调用关系摘要项或 null
     */
    private SymbolCallContextResult.CallRelationItem toCallRelationItem(CodeSymbolNode node, String edgeType) {
        if (node == null) {
            return null;
        }
        return new SymbolCallContextResult.CallRelationItem(
                node.getId(),
                node.getFilePath(),
                node.getClassName(),
                node.getSymbolName(),
                node.getSignature(),
                node.getStartLine(),
                edgeType
        );
    }

    /**
     * 规范化前端或工具传入的相对文件路径（反斜杠转正斜杠并去除前导斜杠）。
     *
     * @param rawPath 原始相对路径
     * @return 规范化后的相对路径
     */
    private String normalizeRelPath(String rawPath) {
        String normalized = rawPath.trim().replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    /**
     * 按主键查询仓库实体，不存在时抛出 NOT_FOUND 异常。
     *
     * @param repoId 仓库 ID
     * @return 仓库实体
     */
    private CodeRepository requireRepo(Long repoId) {
        CodeRepository repo = codeRepositoryMapper.selectById(repoId);
        if (repo == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "仓库不存在: " + repoId);
        }
        return repo;
    }

    /**
     * 将浮点 RRF 分数保留 6 位小数以便前后端展示与测试断言稳定。
     *
     * @param val 原始分数
     * @return 保留 6 位小数后的分数
     */
    private double round6(double val) {
        return Math.round(val * 1_000_000.0) / 1_000_000.0;
    }

    /**
     * RRF 融合排序期间单个候选符号的得分与命中通道累加器。
     */
    private static final class RrfCandidate {
        /** 候选符号实体 */
        final CodeSymbolNode symbol;
        /** 累计 RRF 融合得分 */
        double score;
        /** 命中该候选的通道标识有序去重集合 */
        final LinkedHashSet<String> channels = new LinkedHashSet<>();

        /**
         * 构造候选累加器。
         *
         * @param symbol 关联的符号节点
         */
        private RrfCandidate(CodeSymbolNode symbol) {
            this.symbol = symbol;
        }
    }
}
