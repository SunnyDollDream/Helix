package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.config.ModelRouter;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.CodeRepositoryMapper;
import com.sunnydoll.helix.mapper.RepoKeywordMappingMapper;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.po.CodeRepository;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.domain.po.RepoKeywordMapping;
import com.sunnydoll.helix.pojo.model.request.glossary.SaveGlossaryMappingRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.glossary.KeywordMappingResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.KeywordGlossaryService;
import com.sunnydoll.helix.util.JsonBlockExtractor;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 仓库自学习业务关键词—代码标识符映射表服务实现类。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KeywordGlossaryServiceImpl implements KeywordGlossaryService {

    /** 单个映射词簇允许保留的最大同义业务关键词数量上限 */
    private static final int MAX_KEYWORDS_PER_CLUSTER = 15;
    /** 单个映射词簇允许保留的最大候选代码标识符数量上限 */
    private static final int MAX_IDENTIFIERS_PER_CLUSTER = 15;
    /** 单次检索允许注入的最大命中词簇数量上限（防止语义稀释） */
    private static final int MAX_MATCHED_CLUSTERS_PER_QUERY = 5;
    /** 关键词最小有效字符长度（忽略单字以防误触） */
    private static final int MIN_KEYWORD_LENGTH = 2;
    /** 词簇来源标识：沙箱验证通过后由快模型自动提炼 */
    public static final String SOURCE_AUTO_LEARNED = "AUTO_LEARNED";
    /** 词簇来源标识：团队成员人工新建或修订 */
    public static final String SOURCE_MANUAL = "MANUAL";

    /** 通用 Java 基础类型与 Spring 框架泛化标识符停用词集合（小写归一化比对） */
    private static final Set<String> GENERIC_IDENTIFIER_STOPWORDS = Set.of(
            "string", "integer", "long", "double", "float", "boolean", "bigdecimal", "object",
            "list", "map", "set", "collection", "optional", "void", "null", "true", "false",
            "id", "ids", "name", "type", "code", "msg", "message", "data", "result", "value", "item", "items",
            "status", "state", "count", "size", "listall", "get", "add", "update", "delete", "save", "find",
            "service", "serviceimpl", "impl", "controller", "mapper", "repository", "component", "config", "util", "utils",
            "commonresult", "exception", "runtimeexception", "entity", "dto", "vo", "po", "request", "response", "test"
    );

    /** 通用无业务区分度的泛化中文/英文关键词停用词集合 */
    private static final Set<String> GENERIC_KEYWORD_STOPWORDS = Set.of(
            "问题", "缺陷", "异常", "报错", "修复", "修改", "代码", "方法", "逻辑", "功能", "接口", "数据", "系统", "服务",
            "bug", "fix", "error", "issue", "code", "method", "service", "test"
    );

    /** 兜底术语提炼系统提示词（外置 prompts/keyword-extractor.md 缺失时使用） */
    private static final String FALLBACK_EXTRACTOR_PROMPT =
            "你是仓库术语提炼器。请从任务描述与验证通过的 Diff 中提炼 1~3 组业务同义关键词到 Java 代码标识符的映射，"
                    + "仅输出 JSON 代码块：{\"mappings\":[{\"keywords\":[...],\"identifiers\":[...]}]}";

    private final RepoKeywordMappingMapper mappingMapper;
    private final CodeRepositoryMapper codeRepositoryMapper;
    private final ModelRouter modelRouter;
    private final ActivityService activityService;

    /**
     * 快速模型提炼输出的 JSON 包装载荷契约。
     *
     * @param mappings 提炼出的业务关键词—代码标识符词簇列表
     */
    private record ExtractedGlossaryPayload(
            /** 提炼出的业务关键词—代码标识符词簇列表 */
            List<KeywordClusterInput> mappings
    ) {
    }

    /**
     * 匹配查询语句命中的仓库词簇：忽略长度小于 2 的关键词，命中组内任意词即取出该组全部候选标识符（上限 Top-5 词簇）。
     *
     * @param repoId 仓库 ID
     * @param query  用户或 Issue 查询语句
     * @return 命中的候选标识符、可读提示与词簇 ID 集合
     */
    @Override
    public GlossaryMatchResult matchAndExpandIdentifiers(Long repoId, String query) {
        if (repoId == null || query == null || query.isBlank()) {
            return GlossaryMatchResult.empty();
        }
        List<RepoKeywordMapping> allMappings = mappingMapper.selectList(
                new LambdaQueryWrapper<RepoKeywordMapping>()
                        .eq(RepoKeywordMapping::getRepoId, repoId)
                        .orderByDesc(RepoKeywordMapping::getVerifiedCount)
                        .orderByDesc(RepoKeywordMapping::getHitCount)
                        .orderByAsc(RepoKeywordMapping::getId));
        if (allMappings.isEmpty()) {
            return GlossaryMatchResult.empty();
        }

        String lowerQuery = query.toLowerCase(Locale.ROOT);
        // 保序去重的全部候选代码标识符集合
        LinkedHashSet<String> mergedIdentifiers = new LinkedHashSet<>();
        // 可读词簇映射提示文本列表（供注入查询改写 Prompt）
        List<String> hints = new ArrayList<>();
        // 命中的词簇主键 ID 列表（用于递增 hit_count）
        List<Long> matchedIds = new ArrayList<>();

        for (RepoKeywordMapping mapping : allMappings) {
            if (matchedIds.size() >= MAX_MATCHED_CLUSTERS_PER_QUERY) {
                break;
            }
            List<String> keywords = parseStringList(mapping.getKeywordsJson());
            List<String> identifiers = parseStringList(mapping.getIdentifiersJson());
            if (keywords.isEmpty() || identifiers.isEmpty()) {
                continue;
            }

            // 只要查询语句包含组内任意一个长度 >= 2 的关键词，即整组触发全簇注入
            boolean matched = false;
            for (String kw : keywords) {
                if (kw.length() >= MIN_KEYWORD_LENGTH && lowerQuery.contains(kw.toLowerCase(Locale.ROOT))) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                continue;
            }

            matchedIds.add(mapping.getId());
            mergedIdentifiers.addAll(identifiers);
            hints.add(String.join(",", keywords) + " -> " + String.join(",", identifiers));

            // 累加词簇命中计数，用于后续 Top-5 优先级排序与效果观测
            mapping.setHitCount((mapping.getHitCount() != null ? mapping.getHitCount() : 0) + 1);
            mappingMapper.updateById(mapping);
        }

        if (matchedIds.isEmpty()) {
            return GlossaryMatchResult.empty();
        }
        return new GlossaryMatchResult(new ArrayList<>(mergedIdentifiers), hints, matchedIds);
    }

    /**
     * 对待写入的词簇执行停用词过滤，并与同仓库存在关键词交集的既有词簇执行去重并集归并（单簇上限各 15 项）。
     *
     * @param repoId       仓库 ID
     * @param clusters     待入库词簇列表
     * @param sourceType   来源类型（AUTO_LEARNED / MANUAL）
     * @param sourceTaskId 关联任务 ID
     * @return 成功新增或归并更新的词簇条数
     */
    @Override
    public int upsertAndMergeClusters(Long repoId,
                                      List<KeywordClusterInput> clusters,
                                      String sourceType,
                                      Long sourceTaskId) {
        if (repoId == null || clusters == null || clusters.isEmpty()) {
            return 0;
        }
        int affected = 0;
        for (KeywordClusterInput input : clusters) {
            if (input == null) {
                continue;
            }
            List<String> cleanKeywords = sanitizeKeywords(input.keywords(), SOURCE_MANUAL.equals(sourceType));
            List<String> cleanIdentifiers = sanitizeIdentifiers(input.identifiers(), SOURCE_MANUAL.equals(sourceType));
            if (cleanKeywords.isEmpty() || cleanIdentifiers.isEmpty()) {
                continue;
            }
            upsertSingleCluster(repoId, cleanKeywords, cleanIdentifiers, sourceType, sourceTaskId);
            affected++;
        }
        return affected;
    }

    /**
     * 任务通过沙箱单测验证并进入 {@code COMPLETED} 终态后，调用快速模型提炼并沉淀本仓库业务术语—代码标识符词簇。
     *
     * @param task        已完成任务实体
     * @param diagnosis   诊断报告（可为 null）
     * @param execContext 可选任务执行上下文（用于 Trace 与 Token 记账）
     * @return 本次沉淀或归并的词簇条数
     */
    @Override
    public int learnFromCompletedTask(MaintenanceTask task,
                                      DiagnosisReport diagnosis,
                                      AgentExecutionContext execContext) {
        // 防污染红线：仅通过沙箱验证的修改类 COMPLETED 任务允许自动沉淀，DIAGNOSE_ONLY 不自动入库
        if (task == null || !TaskStatusEnum.COMPLETED.name().equals(task.getStatus())) {
            return 0;
        }
        if (TaskTypeEnum.DIAGNOSE_ONLY.name().equals(task.getTaskType())) {
            return 0;
        }
        if (task.getFinalDiff() == null || task.getFinalDiff().isBlank()) {
            return 0;
        }
        if (!modelRouter.isLlmAvailable()) {
            return 0;
        }

        try {
            String systemPrompt = PromptTemplateLoader.load("keyword-extractor.md", FALLBACK_EXTRACTOR_PROMPT);
            StringBuilder userPrompt = new StringBuilder();
            userPrompt.append("## 原始任务标题与描述\n")
                    .append("标题：").append(task.getTitle()).append("\n")
                    .append("描述：").append(truncate(task.getDescription(), 1200)).append("\n\n");
            if (diagnosis != null && diagnosis.evidences() != null && !diagnosis.evidences().isEmpty()) {
                userPrompt.append("## 确认的根因文件与证据\n");
                for (DiagnosisReport.CodeEvidence ev : diagnosis.evidences()) {
                    userPrompt.append("- ").append(ev.filePath())
                            .append(":").append(ev.startLine()).append("-").append(ev.endLine())
                            .append(" -> ").append(ev.reason()).append("\n");
                }
                userPrompt.append("\n");
            }
            userPrompt.append("## 验证通过的最终 Unified Diff\n```diff\n")
                    .append(truncate(task.getFinalDiff(), 3500))
                    .append("\n```\n");

            String rawOutput = modelRouter.callText(
                    ModelRouter.PRESET_FLASH,
                    0.0,
                    "GLOSSARY_EXTRACTOR",
                    systemPrompt,
                    userPrompt.toString(),
                    execContext);
            ExtractedGlossaryPayload payload = JsonBlockExtractor.extractAndParse(rawOutput, ExtractedGlossaryPayload.class);
            if (payload == null || payload.mappings() == null || payload.mappings().isEmpty()) {
                return 0;
            }
            int merged = upsertAndMergeClusters(task.getRepoId(), payload.mappings(), SOURCE_AUTO_LEARNED, task.getId());
            log.info("任务 {} 完工自学习提炼仓库 {} 术语词簇完成，新增/归并 {} 组", task.getId(), task.getRepoId(), merged);
            return merged;
        } catch (Exception ex) {
            // 术语自学习属于增强旁路，严禁影响主任务终态或交付流程
            log.warn("任务 {} 完工提炼仓库术语映射失败（已忽略，不影响任务完成）: {}", task.getId(), ex.getMessage());
            return 0;
        }
    }

    /**
     * 查询指定仓库的全部关键词映射词簇。
     *
     * @param repoId 仓库 ID
     * @return 词簇视图列表响应
     */
    @Override
    public CommonResult<List<KeywordMappingResult>> listMappings(Long repoId) {
        requireRepo(repoId);
        List<RepoKeywordMapping> rows = mappingMapper.selectList(
                new LambdaQueryWrapper<RepoKeywordMapping>()
                        .eq(RepoKeywordMapping::getRepoId, repoId)
                        .orderByDesc(RepoKeywordMapping::getVerifiedCount)
                        .orderByDesc(RepoKeywordMapping::getHitCount)
                        .orderByDesc(RepoKeywordMapping::getUpdatedAt));
        return CommonResult.success(rows.stream().map(this::toResult).toList());
    }

    /**
     * 人工新增或按关键词交集归并一条仓库术语映射词簇。
     *
     * @param operatorId 操作人 ID
     * @param repoId     仓库 ID
     * @param request    词簇请求体
     * @return 保存后的词簇视图响应
     */
    @Override
    public CommonResult<KeywordMappingResult> createMapping(Long operatorId,
                                                            Long repoId,
                                                            SaveGlossaryMappingRequest request) {
        CodeRepository repo = requireRepo(repoId);
        List<String> cleanKeywords = sanitizeKeywords(request.keywords(), true);
        List<String> cleanIdentifiers = sanitizeIdentifiers(request.identifiers(), true);
        if (cleanKeywords.isEmpty()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "至少需要提供一个长度不少于 2 个字符的有效业务关键词");
        }
        if (cleanIdentifiers.isEmpty()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "至少需要提供一个有效的候选代码标识符");
        }

        RepoKeywordMapping saved = upsertSingleCluster(repoId, cleanKeywords, cleanIdentifiers, SOURCE_MANUAL, null);
        activityService.record(operatorId, "UPSERT_GLOSSARY", repoId, null, null,
                "维护仓库 " + repo.getName() + " 术语映射：" + String.join(",", cleanKeywords),
                Map.of("mappingId", saved.getId(), "keywords", cleanKeywords, "identifiers", cleanIdentifiers));
        return CommonResult.success(toResult(saved));
    }

    /**
     * 人工修订指定映射词簇的关键词与标识符内容。
     *
     * @param operatorId 操作人 ID
     * @param repoId     仓库 ID
     * @param mappingId  词簇主键 ID
     * @param request    修订后的词簇内容
     * @return 更新后的词簇视图响应
     */
    @Override
    public CommonResult<KeywordMappingResult> updateMapping(Long operatorId,
                                                            Long repoId,
                                                            Long mappingId,
                                                            SaveGlossaryMappingRequest request) {
        CodeRepository repo = requireRepo(repoId);
        RepoKeywordMapping existing = requireMapping(repoId, mappingId);
        List<String> cleanKeywords = sanitizeKeywords(request.keywords(), true);
        List<String> cleanIdentifiers = sanitizeIdentifiers(request.identifiers(), true);
        if (cleanKeywords.isEmpty() || cleanIdentifiers.isEmpty()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "关键词（长度>=2）与候选代码标识符均不能为空");
        }

        existing.setKeywordsJson(JsonUtils.toJson(cleanKeywords));
        existing.setIdentifiersJson(JsonUtils.toJson(cleanIdentifiers));
        existing.setSourceType(SOURCE_MANUAL);
        existing.setVerifiedCount((existing.getVerifiedCount() != null ? existing.getVerifiedCount() : 0) + 1);
        existing.setUpdatedAt(LocalDateTime.now());
        mappingMapper.updateById(existing);

        activityService.record(operatorId, "UPDATE_GLOSSARY", repoId, null, null,
                "修订仓库 " + repo.getName() + " 术语映射 #" + mappingId,
                Map.of("mappingId", mappingId, "keywords", cleanKeywords, "identifiers", cleanIdentifiers));
        return CommonResult.success(toResult(existing));
    }

    /**
     * 删除指定仓库的单个术语映射词簇。
     *
     * @param operatorId 操作人 ID
     * @param repoId     仓库 ID
     * @param mappingId  词簇主键 ID
     * @return 空数据成功响应
     */
    @Override
    public CommonResult<Void> deleteMapping(Long operatorId, Long repoId, Long mappingId) {
        CodeRepository repo = requireRepo(repoId);
        RepoKeywordMapping existing = requireMapping(repoId, mappingId);
        mappingMapper.deleteById(existing.getId());
        activityService.record(operatorId, "DELETE_GLOSSARY", repoId, null, null,
                "删除仓库 " + repo.getName() + " 术语映射 #" + mappingId,
                Map.of("mappingId", mappingId));
        return CommonResult.success();
    }

    /**
     * 级联清理指定仓库下的全部术语映射记录。
     *
     * @param repoId 仓库 ID
     */
    @Override
    public void deleteByRepoId(Long repoId) {
        mappingMapper.delete(new LambdaQueryWrapper<RepoKeywordMapping>()
                .eq(RepoKeywordMapping::getRepoId, repoId));
    }

    /**
     * 判断标识符是否属于通用 Java/框架泛化停用词。
     *
     * @param identifier 待校验标识符
     * @return true 表示属于停用词
     */
    @Override
    public boolean isGenericIdentifierStopword(String identifier) {
        if (identifier == null || identifier.trim().length() < MIN_KEYWORD_LENGTH) {
            return true;
        }
        return GENERIC_IDENTIFIER_STOPWORDS.contains(identifier.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 将单个清洗后的词簇写入或按关键词交集与已有词簇执行去重并集归并（若跨越多个旧词簇则一并合并消除碎片）。
     *
     * @param repoId           仓库 ID
     * @param cleanKeywords    清洗后的业务关键词列表
     * @param cleanIdentifiers 清洗后的代码标识符列表
     * @param sourceType       来源类型
     * @param sourceTaskId     来源任务 ID
     * @return 落库或归并后的主词簇实体
     */
    private RepoKeywordMapping upsertSingleCluster(Long repoId,
                                                   List<String> cleanKeywords,
                                                   List<String> cleanIdentifiers,
                                                   String sourceType,
                                                   Long sourceTaskId) {
        List<RepoKeywordMapping> existingRows = mappingMapper.selectList(
                new LambdaQueryWrapper<RepoKeywordMapping>()
                        .eq(RepoKeywordMapping::getRepoId, repoId)
                        .orderByDesc(RepoKeywordMapping::getVerifiedCount)
                        .orderByAsc(RepoKeywordMapping::getId));

        // 新词簇的小写关键词集合，用于 O(1) 交集检测
        Set<String> newKwLower = new HashSet<>();
        for (String kw : cleanKeywords) {
            newKwLower.add(kw.toLowerCase(Locale.ROOT));
        }

        // 所有与新词簇存在关键词交集的既有词簇列表
        List<RepoKeywordMapping> overlapping = new ArrayList<>();
        for (RepoKeywordMapping row : existingRows) {
            List<String> rowKeywords = parseStringList(row.getKeywordsJson());
            boolean intersects = rowKeywords.stream()
                    .anyMatch(k -> newKwLower.contains(k.toLowerCase(Locale.ROOT)));
            if (intersects) {
                overlapping.add(row);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        if (overlapping.isEmpty()) {
            RepoKeywordMapping created = new RepoKeywordMapping();
            created.setRepoId(repoId);
            created.setKeywordsJson(JsonUtils.toJson(limitList(cleanKeywords, MAX_KEYWORDS_PER_CLUSTER)));
            created.setIdentifiersJson(JsonUtils.toJson(limitList(cleanIdentifiers, MAX_IDENTIFIERS_PER_CLUSTER)));
            created.setSourceType(sourceType);
            created.setSourceTaskId(sourceTaskId);
            created.setHitCount(0);
            created.setVerifiedCount(1);
            created.setCreatedAt(now);
            created.setUpdatedAt(now);
            mappingMapper.insert(created);
            return created;
        }

        // 存在交集时以第一个（验证次数最高）既有词簇为主记录，执行关键词与标识符的去重并集归并
        RepoKeywordMapping primary = overlapping.getFirst();
        // 小写词 -> 首次保留的原大小写词（防止重复词簇大小写分叉）
        LinkedHashMap<String, String> mergedKwMap = new LinkedHashMap<>();
        LinkedHashMap<String, String> mergedIdMap = new LinkedHashMap<>();
        int totalHits = 0;
        int totalVerified = 1;
        boolean keepManual = SOURCE_MANUAL.equals(sourceType);

        for (RepoKeywordMapping row : overlapping) {
            for (String kw : parseStringList(row.getKeywordsJson())) {
                mergedKwMap.putIfAbsent(kw.toLowerCase(Locale.ROOT), kw);
            }
            for (String id : parseStringList(row.getIdentifiersJson())) {
                mergedIdMap.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
            }
            totalHits += (row.getHitCount() != null ? row.getHitCount() : 0);
            totalVerified += (row.getVerifiedCount() != null ? row.getVerifiedCount() : 0);
            if (SOURCE_MANUAL.equals(row.getSourceType())) {
                keepManual = true;
            }
        }
        for (String kw : cleanKeywords) {
            mergedKwMap.putIfAbsent(kw.toLowerCase(Locale.ROOT), kw);
        }
        for (String id : cleanIdentifiers) {
            mergedIdMap.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
        }

        primary.setKeywordsJson(JsonUtils.toJson(limitList(new ArrayList<>(mergedKwMap.values()), MAX_KEYWORDS_PER_CLUSTER)));
        primary.setIdentifiersJson(JsonUtils.toJson(limitList(new ArrayList<>(mergedIdMap.values()), MAX_IDENTIFIERS_PER_CLUSTER)));
        primary.setSourceType(keepManual ? SOURCE_MANUAL : SOURCE_AUTO_LEARNED);
        if (sourceTaskId != null) {
            primary.setSourceTaskId(sourceTaskId);
        }
        primary.setHitCount(totalHits);
        primary.setVerifiedCount(totalVerified);
        primary.setUpdatedAt(now);
        mappingMapper.updateById(primary);

        // 若新词簇桥接了多个旧词簇，删除已被归并吸收的次要记录
        for (int i = 1; i < overlapping.size(); i++) {
            mappingMapper.deleteById(overlapping.get(i).getId());
        }
        return primary;
    }

    /**
     * 清洗并去重业务关键词列表（过滤单字词，自动学习模式额外剔除泛化业务停用词）。
     *
     * @param rawKeywords 原始关键词列表
     * @param manualMode  是否为人工维护模式（人工模式放宽停用词限制，仅校验长度 >= 2）
     * @return 清洗去重且截断至上限的关键词列表
     */
    private List<String> sanitizeKeywords(List<String> rawKeywords, boolean manualMode) {
        if (rawKeywords == null || rawKeywords.isEmpty()) {
            return List.of();
        }
        LinkedHashMap<String, String> dedup = new LinkedHashMap<>();
        for (String raw : rawKeywords) {
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.length() < MIN_KEYWORD_LENGTH) {
                continue;
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (!manualMode && GENERIC_KEYWORD_STOPWORDS.contains(lower)) {
                continue;
            }
            dedup.putIfAbsent(lower, trimmed);
            if (dedup.size() >= MAX_KEYWORDS_PER_CLUSTER) {
                break;
            }
        }
        return new ArrayList<>(dedup.values());
    }

    /**
     * 清洗并去重候选代码标识符列表（过滤长度不足与自动模式下的通用框架/类型停用词）。
     *
     * @param rawIdentifiers 原始标识符列表
     * @param manualMode     是否为人工维护模式
     * @return 清洗去重且截断至上限的标识符列表
     */
    private List<String> sanitizeIdentifiers(List<String> rawIdentifiers, boolean manualMode) {
        if (rawIdentifiers == null || rawIdentifiers.isEmpty()) {
            return List.of();
        }
        LinkedHashMap<String, String> dedup = new LinkedHashMap<>();
        for (String raw : rawIdentifiers) {
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.length() < MIN_KEYWORD_LENGTH) {
                continue;
            }
            if (!manualMode && isGenericIdentifierStopword(trimmed)) {
                continue;
            }
            dedup.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
            if (dedup.size() >= MAX_IDENTIFIERS_PER_CLUSTER) {
                break;
            }
        }
        return new ArrayList<>(dedup.values());
    }

    /**
     * 校验仓库存在性并返回仓库实体。
     *
     * @param repoId 仓库 ID
     * @return 仓库实体
     */
    private CodeRepository requireRepo(Long repoId) {
        CodeRepository repo = codeRepositoryMapper.selectById(repoId);
        if (repo == null) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "代码仓库不存在: " + repoId);
        }
        return repo;
    }

    /**
     * 校验词簇存在且归属指定仓库。
     *
     * @param repoId    仓库 ID
     * @param mappingId 词簇主键 ID
     * @return 词簇实体
     */
    private RepoKeywordMapping requireMapping(Long repoId, Long mappingId) {
        RepoKeywordMapping row = mappingMapper.selectById(mappingId);
        if (row == null || !repoId.equals(row.getRepoId())) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "术语映射词簇不存在: " + mappingId);
        }
        return row;
    }

    /**
     * 反序列化 JSON 字符串数组列为不可变列表（解析失败时安全降级为空列表）。
     *
     * @param json JSON 字符串
     * @return 字符串列表
     */
    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = JsonUtils.fromJson(json, new TypeReference<List<String>>() {
            });
            return parsed != null ? parsed : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }

    /**
     * 将词簇实体转换为对外响应视图。
     *
     * @param entity 词簇数据库实体
     * @return 词簇视图对象
     */
    private KeywordMappingResult toResult(RepoKeywordMapping entity) {
        return new KeywordMappingResult(
                entity.getId(),
                entity.getRepoId(),
                parseStringList(entity.getKeywordsJson()),
                parseStringList(entity.getIdentifiersJson()),
                entity.getSourceType(),
                entity.getSourceTaskId(),
                entity.getHitCount() != null ? entity.getHitCount() : 0,
                entity.getVerifiedCount() != null ? entity.getVerifiedCount() : 0,
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    /**
     * 按最大上限截断列表。
     *
     * @param list     源列表
     * @param maxItems 最大条目数
     * @return 截断后列表
     */
    private List<String> limitList(List<String> list, int maxItems) {
        return list.size() <= maxItems ? list : list.subList(0, maxItems);
    }

    /**
     * 按字符数上限裁剪文本。
     *
     * @param text     源文本
     * @param maxChars 最大字符数
     * @return 裁剪后文本
     */
    private String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text != null ? text : "";
        }
        return text.substring(0, maxChars) + "\n...[truncated]";
    }
}
