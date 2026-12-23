package com.sunnydoll.helix.storage;

import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.pojo.model.result.index.SimilarFixCommitResult;
import com.sunnydoll.helix.util.JsonUtils;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 双集合 Qdrant 向量索引存储层（封装 {@code code_chunks} 与 {@code git_fix_history} 的懒初始化、按 {@code repoId} 严格隔离及离线降级）。
 * <p>采用 {@link ObjectProvider} 懒装配 {@link QdrantClient} 与 {@link EmbeddingModel}，确保无外网/测试 Profile 或 Qdrant 未启动时应用仍可正常启动并平滑降级。</p>
 */
@Slf4j
@Repository
public class VectorIndexStorage {

    /** 核心业务代码方法切片 Qdrant 集合名称 */
    public static final String COLLECTION_CODE_CHUNKS = "code_chunks";
    /** 历史 Bugfix 修复经验（Commit-as-Memory）Qdrant 集合名称 */
    public static final String COLLECTION_GIT_FIX_HISTORY = "git_fix_history";

    /** 单次批量写入向量存储的文档条数上限 */
    private static final int UPSERT_BATCH_SIZE = 32;
    /** 懒初始化 Qdrant 集合时的 gRPC 调用超时时间（秒） */
    private static final long QDRANT_INIT_TIMEOUT_SECONDS = 5L;

    private final ObjectProvider<QdrantClient> qdrantClientProvider;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final HelixProperties properties;
    private final Environment environment;

    /** 离线/测试场景下的本地历史修复经验内存缓存（repoId -> Bugfix 载荷列表），保证离线靶场 Commit-as-Memory 检索开箱可用 */
    private final ConcurrentHashMap<Long, List<FixHistoryPayload>> localFixHistoryCache = new ConcurrentHashMap<>();

    /** 懒初始化的 code_chunks 集合向量存储实例 */
    private volatile VectorStore codeChunksVectorStore;
    /** 懒初始化的 git_fix_history 集合向量存储实例 */
    private volatile VectorStore gitFixHistoryVectorStore;
    /** 是否启用了测试替身 VectorStore 覆盖（true 时跳过远端 Qdrant 集合存在性检查） */
    private volatile boolean customStoreOverride;

    /**
     * 注入 Qdrant 客户端提供者、向量嵌入模型提供者与全局配置。
     *
     * @param qdrantClientProvider   Qdrant gRPC 客户端延迟提供者
     * @param embeddingModelProvider Spring AI 嵌入模型延迟提供者
     * @param properties             Helix 平台属性配置
     * @param environment            Spring 运行环境（用于校验 API Key 是否已实际配置）
     */
    public VectorIndexStorage(ObjectProvider<QdrantClient> qdrantClientProvider,
                              ObjectProvider<EmbeddingModel> embeddingModelProvider,
                              HelixProperties properties,
                              Environment environment) {
        this.qdrantClientProvider = qdrantClientProvider;
        this.embeddingModelProvider = embeddingModelProvider;
        this.properties = properties;
        this.environment = environment;
    }

    /**
     * 待向量化的核心业务代码切片载荷。
     *
     * @param symbolId   对应 {@code code_symbol_node.id}
     * @param filePath   文件相对路径
     * @param className  所属类名
     * @param methodName 方法名
     * @param signature  方法签名
     * @param startLine  起始行号
     * @param endLine    结束行号
     * @param text       包含类/注解/Javadoc/方法体的完整切片文本
     */
    public record CodeChunkPayload(
            /** 对应 code_symbol_node.id */
            Long symbolId,
            /** 文件相对路径 */
            String filePath,
            /** 所属类名 */
            String className,
            /** 方法名 */
            String methodName,
            /** 方法签名 */
            String signature,
            /** 起始行号 */
            int startLine,
            /** 结束行号 */
            int endLine,
            /** 完整切片文本 */
            String text
    ) {
    }

    /**
     * 待向量化的历史缺陷修复经验（Commit-as-Memory）载荷。
     *
     * @param commitHash    Commit SHA-1 哈希
     * @param commitMessage 提交说明
     * @param changedFiles  涉及的变更文件路径列表
     * @param committedAt   提交时间 ISO 字符串
     * @param diffSummary   精简后的 Unified Diff 摘要
     * @param text          拼接后的向量化检索全文
     */
    public record FixHistoryPayload(
            /** Commit SHA-1 哈希 */
            String commitHash,
            /** 提交说明 */
            String commitMessage,
            /** 涉及的变更文件路径列表 */
            List<String> changedFiles,
            /** 提交时间 ISO 字符串 */
            String committedAt,
            /** 精简后的 Unified Diff 摘要 */
            String diffSummary,
            /** 拼接后的向量化检索全文 */
            String text
    ) {
    }

    /**
     * Qdrant {@code code_chunks} 集合语义向量召回单条命中项。
     *
     * @param symbolId   命中的符号主键 ID（可为 null）
     * @param filePath   文件路径
     * @param className  所属类名
     * @param methodName 方法名
     * @param signature  方法签名
     * @param startLine  起始行号
     * @param endLine    结束行号
     * @param score      向量余弦相似度得分
     */
    public record VectorCodeHit(
            /** 命中的符号主键 ID */
            Long symbolId,
            /** 文件路径 */
            String filePath,
            /** 所属类名 */
            String className,
            /** 方法名 */
            String methodName,
            /** 方法签名 */
            String signature,
            /** 起始行号 */
            int startLine,
            /** 结束行号 */
            int endLine,
            /** 向量余弦相似度得分 */
            double score
    ) {
    }

    /**
     * 仅供单元测试/集成测试注入内存版 {@link VectorStore} 替身以验证 R2 通道与 {@code repoId} 过滤隔离。
     *
     * @param codeStore 核心代码切片向量存储替身（传 null 表示清除覆盖）
     * @param fixStore  历史修复经验向量存储替身（传 null 表示清除覆盖）
     */
    public void setOverrideVectorStoresForTest(VectorStore codeStore, VectorStore fixStore) {
        this.codeChunksVectorStore = codeStore;
        this.gitFixHistoryVectorStore = fixStore;
        this.customStoreOverride = (codeStore != null || fixStore != null);
    }

    /**
     * 全量替换指定仓库在 Qdrant {@code code_chunks} 集合中的业务代码切片向量。
     *
     * @param repoId 仓库 ID
     * @param chunks 核心代码切片载荷列表
     * @return 若实际写入向量存储成功返回 true；离线或未配置有效 API Key 降级跳过时返回 false
     */
    public boolean replaceRepoCodeChunks(Long repoId, List<CodeChunkPayload> chunks) {
        VectorStore store = resolveCodeChunksStore();
        if (store == null) {
            return false;
        }
        try {
            if (!customStoreOverride) {
                ensureCollectionExists(COLLECTION_CODE_CHUNKS);
            }
            // 先按 repoId 精确清理该仓库历史向量点，保证重索引完全幂等无脏数据
            store.delete(new FilterExpressionBuilder().eq("repoId", repoId).build());
            if (chunks == null || chunks.isEmpty()) {
                return true;
            }
            // 待写入 Qdrant code_chunks 集合的 Spring AI 文档列表
            List<Document> docs = new ArrayList<>(chunks.size());
            for (CodeChunkPayload item : chunks) {
                // Qdrant Point ID 强制要求合法 UUID 或 uint64，使用确定性 Name-Based UUID 保证幂等
                String pointId = deterministicUuid("code:" + repoId + ":" + item.filePath()
                        + ":" + item.signature() + ":" + item.startLine());
                // 文档元数据键值对（字段名 -> 值，写入 Qdrant Payload 供 repoId 隔离过滤与结果还原）
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("repoId", repoId);
                metadata.put("symbolId", item.symbolId());
                metadata.put("filePath", item.filePath());
                metadata.put("className", item.className());
                metadata.put("methodName", item.methodName());
                metadata.put("signature", item.signature());
                metadata.put("startLine", item.startLine());
                metadata.put("endLine", item.endLine());
                docs.add(new Document(pointId, item.text(), metadata));
            }
            addInBatches(store, docs);
            return true;
        } catch (Exception ex) {
            log.warn("写入仓库 {} 的 Qdrant code_chunks 向量失败，已自动降级: {}", repoId, ex.getMessage());
            return false;
        }
    }

    /**
     * 全量替换指定仓库在 {@code git_fix_history} 中的历史缺陷修复经验记忆（同时刷新本地离线回退缓存）。
     *
     * @param repoId  仓库 ID
     * @param commits 历史 Bugfix 提交载荷列表
     * @return 若实际写入向量存储成功返回 true；离线降级仅写入本地缓存时返回 false
     */
    public boolean replaceRepoFixHistory(Long repoId, List<FixHistoryPayload> commits) {
        List<FixHistoryPayload> safeList = commits != null ? List.copyOf(commits) : List.of();
        localFixHistoryCache.put(repoId, safeList);

        VectorStore store = resolveGitFixHistoryStore();
        if (store == null) {
            return false;
        }
        try {
            if (!customStoreOverride) {
                ensureCollectionExists(COLLECTION_GIT_FIX_HISTORY);
            }
            store.delete(new FilterExpressionBuilder().eq("repoId", repoId).build());
            if (safeList.isEmpty()) {
                return true;
            }
            // 待写入 Qdrant git_fix_history 集合的 Spring AI 文档列表
            List<Document> docs = new ArrayList<>(safeList.size());
            for (FixHistoryPayload item : safeList) {
                String pointId = deterministicUuid("fix:" + repoId + ":" + item.commitHash());
                // 历史修复文档 Payload 元数据（字段名 -> 值）
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("repoId", repoId);
                metadata.put("commitHash", item.commitHash());
                metadata.put("commitMessage", item.commitMessage());
                metadata.put("changedFilesJson", JsonUtils.toJson(item.changedFiles()));
                metadata.put("committedAt", item.committedAt());
                metadata.put("diffSummary", item.diffSummary());
                docs.add(new Document(pointId, item.text(), metadata));
            }
            addInBatches(store, docs);
            return true;
        } catch (Exception ex) {
            log.warn("写入仓库 {} 的 Qdrant git_fix_history 向量失败，已自动降级至本地缓存: {}", repoId, ex.getMessage());
            return false;
        }
    }

    /**
     * 在 Qdrant {@code code_chunks} 中按 {@code repoId} 严格隔离执行语义相似度检索（R2 通道）。
     *
     * @param repoId 仓库 ID
     * @param query  自然语言或代码检索问句
     * @param topK   返回条数上限
     * @return 语义召回命中列表（离线降级时返回空列表）
     */
    public List<VectorCodeHit> searchCodeChunks(Long repoId, String query, int topK) {
        VectorStore store = resolveCodeChunksStore();
        if (store == null || query == null || query.isBlank()) {
            return List.of();
        }
        try {
            SearchRequest request = SearchRequest.builder()
                    .query(query)
                    .topK(Math.max(topK, 1))
                    .filterExpression(new FilterExpressionBuilder().eq("repoId", repoId).build())
                    .build();
            List<Document> docs = store.similaritySearch(request);
            if (docs == null || docs.isEmpty()) {
                return List.of();
            }
            // 转换后的语义向量召回命中结果列表
            List<VectorCodeHit> hits = new ArrayList<>(docs.size());
            for (Document doc : docs) {
                Map<String, Object> meta = doc.getMetadata();
                hits.add(new VectorCodeHit(
                        asLong(meta.get("symbolId")),
                        asString(meta.get("filePath")),
                        asString(meta.get("className")),
                        asString(meta.get("methodName")),
                        asString(meta.get("signature")),
                        asInt(meta.get("startLine"), 1),
                        asInt(meta.get("endLine"), 1),
                        doc.getScore() != null ? doc.getScore() : 0.0
                ));
            }
            return hits;
        } catch (Exception ex) {
            log.warn("Qdrant code_chunks 向量检索失败（repoId={}），降级返回空列表: {}", repoId, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 检索指定仓库历史上最相似的缺陷修复 Commit（优先走 Qdrant {@code git_fix_history}，离线时平滑降级为本地关键词重排）。
     *
     * @param repoId 仓库 ID
     * @param query  当前缺陷描述或检索问句
     * @param topK   返回范例上限
     * @return 相似历史修复范例列表
     */
    public List<SimilarFixCommitResult> searchFixHistory(Long repoId, String query, int topK) {
        int safeTopK = Math.min(Math.max(topK, 1), 10);
        if (query == null || query.isBlank()) {
            return List.of();
        }
        VectorStore store = resolveGitFixHistoryStore();
        if (store != null) {
            try {
                SearchRequest request = SearchRequest.builder()
                        .query(query)
                        .topK(safeTopK)
                        .filterExpression(new FilterExpressionBuilder().eq("repoId", repoId).build())
                        .build();
                List<Document> docs = store.similaritySearch(request);
                if (docs != null && !docs.isEmpty()) {
                    List<SimilarFixCommitResult> results = new ArrayList<>(docs.size());
                    for (Document doc : docs) {
                        Map<String, Object> meta = doc.getMetadata();
                        results.add(new SimilarFixCommitResult(
                                asString(meta.get("commitHash")),
                                asString(meta.get("commitMessage")),
                                parseChangedFiles(asString(meta.get("changedFilesJson"))),
                                asString(meta.get("committedAt")),
                                doc.getScore() != null ? doc.getScore() : 0.0,
                                asString(meta.get("diffSummary"))
                        ));
                    }
                    return results;
                }
            } catch (Exception ex) {
                log.warn("Qdrant git_fix_history 检索失败（repoId={}），降级至本地历史缓存: {}", repoId, ex.getMessage());
            }
        }
        return searchLocalFixHistoryFallback(repoId, query, safeTopK);
    }

    /**
     * 删除指定仓库在本地缓存及 Qdrant 双集合中的全部向量数据。
     *
     * @param repoId 仓库 ID
     */
    public void deleteRepoVectors(Long repoId) {
        localFixHistoryCache.remove(repoId);
        VectorStore codeStore = resolveCodeChunksStore();
        if (codeStore != null) {
            try {
                codeStore.delete(new FilterExpressionBuilder().eq("repoId", repoId).build());
            } catch (Exception ex) {
                log.warn("清理仓库 {} 的 Qdrant code_chunks 向量失败: {}", repoId, ex.getMessage());
            }
        }
        VectorStore fixStore = resolveGitFixHistoryStore();
        if (fixStore != null) {
            try {
                fixStore.delete(new FilterExpressionBuilder().eq("repoId", repoId).build());
            } catch (Exception ex) {
                log.warn("清理仓库 {} 的 Qdrant git_fix_history 向量失败: {}", repoId, ex.getMessage());
            }
        }
    }

    /**
     * 懒解析 {@code code_chunks} 对应的 {@link VectorStore}；若处于测试替身模式直接返回替身，若未配置有效 API Key 返回 null。
     *
     * @return 可用的向量存储实例或 null
     */
    private VectorStore resolveCodeChunksStore() {
        if (customStoreOverride) {
            return codeChunksVectorStore;
        }
        if (codeChunksVectorStore == null) {
            codeChunksVectorStore = buildQdrantStoreIfConfigured(COLLECTION_CODE_CHUNKS);
        }
        return codeChunksVectorStore;
    }

    /**
     * 懒解析 {@code git_fix_history} 对应的 {@link VectorStore}；若处于测试替身模式直接返回替身，若未配置有效 API Key 返回 null。
     *
     * @return 可用的向量存储实例或 null
     */
    private VectorStore resolveGitFixHistoryStore() {
        if (customStoreOverride) {
            return gitFixHistoryVectorStore;
        }
        if (gitFixHistoryVectorStore == null) {
            gitFixHistoryVectorStore = buildQdrantStoreIfConfigured(COLLECTION_GIT_FIX_HISTORY);
        }
        return gitFixHistoryVectorStore;
    }

    /**
     * 当 {@link QdrantClient}、{@link EmbeddingModel} 均存在且已配置真实 API Key 时构建对应集合的 {@link QdrantVectorStore}。
     *
     * @param collectionName 目标 Qdrant 集合名称
     * @return 构造完成的 QdrantVectorStore，未就绪时返回 null
     */
    private synchronized VectorStore buildQdrantStoreIfConfigured(String collectionName) {
        if (!hasEffectiveApiKey()) {
            return null;
        }
        QdrantClient client = qdrantClientProvider.getIfAvailable();
        EmbeddingModel embeddingModel = embeddingModelProvider.getIfAvailable();
        if (client == null || embeddingModel == null) {
            return null;
        }
        // initializeSchema 置为 false，避免构造期连接 Qdrant；改为写入前按需懒建集合
        return QdrantVectorStore.builder(client, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(false)
                .build();
    }

    /**
     * 判断当前环境是否配置了非占位符的真实 LLM/Embedding API Key。
     *
     * @return 若已配置有效密钥返回 true
     */
    private boolean hasEffectiveApiKey() {
        String apiKey = environment.getProperty("spring.ai.openai.api-key", "");
        return !apiKey.isBlank() && !"placeholder-key".equalsIgnoreCase(apiKey.trim());
    }

    /**
     * 懒校验目标 Qdrant 集合是否存在，若不存在则按配置的向量维度与 Cosine 距离自动创建。
     *
     * @param collectionName Qdrant 集合名称
     * @throws Exception 连接或建表超时/失败时抛出
     */
    private void ensureCollectionExists(String collectionName) throws Exception {
        QdrantClient client = qdrantClientProvider.getIfAvailable();
        if (client == null) {
            return;
        }
        Boolean exists = client.collectionExistsAsync(collectionName)
                .get(QDRANT_INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!Boolean.TRUE.equals(exists)) {
            Collections.VectorParams params = Collections.VectorParams.newBuilder()
                    .setSize(properties.getLlm().getEmbeddingDimensions())
                    .setDistance(Collections.Distance.Cosine)
                    .build();
            client.createCollectionAsync(collectionName, params)
                    .get(QDRANT_INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("Auto-created Qdrant collection '{}' (dim={}, distance=Cosine)",
                    collectionName, properties.getLlm().getEmbeddingDimensions());
        }
    }

    /**
     * 按固定批次大小（{@value #UPSERT_BATCH_SIZE}）向 {@link VectorStore} 分批写入文档，避免单次 Embedding 请求过大。
     *
     * @param store 目标向量存储
     * @param docs  待写入文档列表
     */
    private void addInBatches(VectorStore store, List<Document> docs) {
        for (int i = 0; i < docs.size(); i += UPSERT_BATCH_SIZE) {
            int end = Math.min(i + UPSERT_BATCH_SIZE, docs.size());
            store.add(docs.subList(i, end));
        }
    }

    /**
     * 离线降级时的本地历史修复经验检索：按分词重合度对缓存的 Bugfix 提交进行排序并返回 Top-K。
     *
     * @param repoId 仓库 ID
     * @param query  查询词
     * @param topK   返回上限
     * @return 匹配的历史修复提交列表
     */
    private List<SimilarFixCommitResult> searchLocalFixHistoryFallback(Long repoId, String query, int topK) {
        // 当前仓库缓存的离线历史修复提交列表
        List<FixHistoryPayload> cached = localFixHistoryCache.getOrDefault(repoId, List.of());
        if (cached.isEmpty()) {
            return List.of();
        }
        // 查询问句分词后的小写去重关键词集合
        Set<String> tokens = tokenizeForFallback(query);
        record ScoredFix(FixHistoryPayload payload, double score) {
        }
        // 关键词重合度大于 0 的候选历史修复提交及得分列表
        List<ScoredFix> scored = new ArrayList<>();
        for (FixHistoryPayload item : cached) {
            String corpus = (item.commitMessage() + " " + String.join(" ", item.changedFiles())
                    + " " + (item.diffSummary() != null ? item.diffSummary() : "")).toLowerCase(Locale.ROOT);
            int hits = 0;
            for (String token : tokens) {
                if (corpus.contains(token)) {
                    hits++;
                }
            }
            if (hits > 0) {
                double score = (double) hits / Math.max(1, tokens.size());
                scored.add(new ScoredFix(item, score));
            }
        }
        return scored.stream()
                .sorted(Comparator.comparingDouble(ScoredFix::score).reversed())
                .limit(topK)
                .map(s -> new SimilarFixCommitResult(
                        s.payload().commitHash(),
                        s.payload().commitMessage(),
                        s.payload().changedFiles(),
                        s.payload().committedAt(),
                        s.score(),
                        s.payload().diffSummary()
                ))
                .toList();
    }

    /**
     * 将查询文本拆分为小写关键词集合（兼容驼峰命名拆分），用于离线修复经验匹配。
     *
     * @param text 原始查询文本
     * @return 去重关键词集合
     */
    private Set<String> tokenizeForFallback(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        for (String raw : text.split("[^\\p{L}\\p{N}_]+")) {
            if (raw.length() >= 2) {
                tokens.add(raw.toLowerCase(Locale.ROOT));
                // 拆分驼峰标识符（如 BusinessException -> business, exception）
                String splitCamel = raw.replaceAll("([a-z])([A-Z])", "$1 $2");
                for (String sub : splitCamel.split("\\s+")) {
                    if (sub.length() >= 2) {
                        tokens.add(sub.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return tokens;
    }

    /**
     * 基于输入业务唯一键生成确定性标准 UUID 字符串（符合 Qdrant Point ID 规范）。
     *
     * @param seed 唯一业务键文本
     * @return 标准 UUID 字符串
     */
    private String deterministicUuid(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * 将元数据对象安全转换为 {@link Long}。
     *
     * @param val 元数据原始值
     * @return Long 值或 null
     */
    private Long asLong(Object val) {
        if (val instanceof Number num) {
            return num.longValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return Long.valueOf(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * 将元数据对象安全转换为整型，失败时返回指定默认值。
     *
     * @param val        元数据原始值
     * @param defaultVal 默认值
     * @return 整型值
     */
    private int asInt(Object val, int defaultVal) {
        if (val instanceof Number num) {
            return num.intValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }

    /**
     * 将元数据对象安全转换为非 null 字符串。
     *
     * @param val 元数据原始值
     * @return 字符串值（null 时返回空串）
     */
    private String asString(Object val) {
        return val != null ? String.valueOf(val) : "";
    }

    /**
     * 反序列化元数据中的变更文件列表 JSON，失败时安全降级为空列表。
     *
     * @param json 变更文件路径数组 JSON
     * @return 文件路径列表
     */
    private List<String> parseChangedFiles(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = JsonUtils.fromJson(json, new TypeReference<>() {
            });
            return list != null ? list : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }
}
