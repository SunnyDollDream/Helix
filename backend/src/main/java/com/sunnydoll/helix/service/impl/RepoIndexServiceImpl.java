package com.sunnydoll.helix.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithJavadoc;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.*;
import com.sunnydoll.helix.pojo.domain.contract.RepoProfile;
import com.sunnydoll.helix.pojo.domain.po.*;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.repo.RepoIndexSummaryResult;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoIndexStatusEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.RepoPlatformEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.RepoIndexService;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.storage.VectorIndexStorage;
import com.sunnydoll.helix.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 仓库双螺旋代码索引与演进挖掘服务实现类。
 * <p>依次执行：1) 读锁快照源码与 pom.xml；2) JavaParser 两阶段 AST 符号提取与 Spring 单实现派发调用图构建；
 * 3) JGit 历史共变图、文件缺陷热点与 Bugfix 修复经验挖掘；4) Qdrant 双集合向量化及仓库画像持久化。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RepoIndexServiceImpl implements RepoIndexService {

    /** 第一层正向（英文）：匹配英文修复动词、缺陷名词、运行时异常标识及 HTTP 500 错误描述 */
    private static final Pattern BUGFIX_EN_KEYWORD_PATTERN = Pattern.compile(
            "(?i)(\\b(?:fix|fixes|fixed|fixing|bug|bugs|bugfix|hotfix|defect|npe|oom|crash|crashed|"
                    + "resolve|resolved|patch|regression|nullpointerexception|indexoutofboundsexception|"
                    + "illegalargumentexception|illegalstateexception)\\b"
                    + "|\\b500\\s*(?:error|status|exception)\\b|\\b(?:http|status)\\s*500\\b)");
    /** 第一层正向（中文）：匹配中文高频缺陷修复表达与 500 报错描述（中文字符在默认正则下为非词字符，不使用 \\b 词边界） */
    private static final Pattern BUGFIX_ZH_KEYWORD_PATTERN = Pattern.compile(
            "(修复|修正|解决|缺陷|故障|报错|异常|空指针|判空|越界|兜底|崩溃|闪退|死锁|死循环|内存泄漏|回滚|500\\s*(?:错误|报错|异常))");
    /** 第一层负向降噪：显式声明非业务缺陷修复的 Conventional Commit 类型前缀 */
    private static final Pattern LAYER1_NOISE_PREFIX_PATTERN = Pattern.compile(
            "(?i)^(docs|doc|style|chore|ci|build|perf|refactor|test)(\\([^)]*\\))?!?:");
    /** 第一层负向降噪：拼写纠错、代码格式化、Lint 与纯注释调整等非缺陷噪声描述 */
    private static final Pattern LAYER1_NOISE_MESSAGE_PATTERN = Pattern.compile(
            "(?i)(\\bfix(?:es|ed)?\\s+(?:a\\s+)?typos?\\b|\\btypos?\\b|"
                    + "\\b(?:checkstyle|lint|linter|formatting|indentation|javadoc)\\b|"
                    + "错别字|拼写错误|格式调整|代码格式化|补充注释|修改注释)");
    /** 第二层：从提交信息中提取关联 Issue 编号的正则（兼容 #12、closes #12、GH-12 等格式） */
    private static final Pattern ISSUE_REF_PATTERN = Pattern.compile("(?i)(?:#|\\bGH-)(\\d+)\\b");
    /** 第二层：判定为缺陷类 Issue 的标准标签名集合（全小写匹配） */
    private static final Set<String> BUG_ISSUE_LABELS = Set.of(
            "bug", "bugs", "defect", "hotfix", "crash", "regression", "fault", "error", "npe", "exception");
    /** 第三层：排除显式声明非缺陷修复意图的 Conventional Commit 前缀正则 */
    private static final Pattern EXPLICIT_NON_FIX_PREFIX_PATTERN = Pattern.compile(
            "(?i)^(feat|feature|docs|doc|style|refactor|perf|chore|build|ci|test|init)(\\([^)]*\\))?!?:");
    /** 第三层：识别新增代码中判空、边界保护、异常捕获/抛出等典型防御性修复代码的正则 */
    private static final Pattern DEFENSIVE_CODE_PATTERN = Pattern.compile(
            "(==\\s*null|!=\\s*null|Objects\\.(?:isNull|nonNull|requireNonNull)|\\.(?:isEmpty|isBlank)\\s*\\(|"
                    + "StringUtils\\.(?:hasText|isBlank|isEmpty)|\\.compareTo\\s*\\(|Math\\.(?:max|min)\\s*\\(|"
                    + "BigDecimal\\.ZERO|\\b(?:try\\s*\\{|catch\\s*\\(|throw\\s+new\\s+\\w*(?:Exception|Error)))");
    /** 第三层：识别 if 条件判断行的正则（用于发现布尔取反或边界运算符修正） */
    private static final Pattern IF_CONDITION_LINE_PATTERN = Pattern.compile("\\bif\\s*\\(");
    /** 第三层结构启发允许的最大总变更文件数 */
    private static final int HEURISTIC_MAX_CHANGED_FILES = 5;
    /** 第三层结构启发允许修改的最大已有主源码 Java 文件数 */
    private static final int HEURISTIC_MAX_MODIFIED_MAIN_FILES = 3;
    /** 第三层结构启发允许的最大新增代码行数 */
    private static final int HEURISTIC_MAX_ADDED_LINES = 60;
    /** 第三层结构启发允许的最大增删总行数 */
    private static final int HEURISTIC_MAX_TOTAL_CHURN_LINES = 90;
    /** 第三层结构启发判定为缺陷修复的最低综合得分阈值 */
    private static final int HEURISTIC_MIN_PASS_SCORE = 2;
    /** 从 pom.xml 的 spring-boot-starter-parent 父工程块提取 Spring Boot 版本号的正则 */
    private static final Pattern SPRING_BOOT_PARENT_PATTERN = Pattern.compile(
            "<artifactId>spring-boot-starter-parent</artifactId>\\s*<version>\\s*([^<\\s]+)\\s*</version>",
            Pattern.DOTALL);
    /** 从 pom.xml properties 提取 spring-boot.version 属性的正则 */
    private static final Pattern SPRING_BOOT_PROP_PATTERN = Pattern.compile(
            "<spring-boot\\.version>\\s*([^<\\s]+)\\s*</spring-boot\\.version>");
    /** 从父级 pom.xml 提取 Maven 多模块 <module> 子模块名称的正则 */
    private static final Pattern MODULE_PATTERN = Pattern.compile("<module>\\s*([^<\\s]+)\\s*</module>");

    /** 向量化切片时排除的对象通用样板方法名集合 */
    private static final Set<String> BOILERPLATE_METHODS = Set.of("equals", "hashCode", "toString", "canEqual");
    /** 识别核心业务/组件类的 Spring 常用注解集合 */
    private static final Set<String> BUSINESS_STEREOTYPES = Set.of(
            "RestController", "Controller", "Service", "Component", "Repository", "Mapper", "Aspect", "Configuration");
    /** 纯数据载体/POJO/异常类所在包段集合（无业务注解时排除向量切片） */
    private static final Set<String> PURE_MODEL_PACKAGE_SEGMENTS = Set.of(
            "model", "pojo", "dto", "vo", "entity", "request", "result", "exception", "domain");
    /** 纳入 Git 文件共变关系图统计的代码与核心配置扩展名白名单 */
    private static final Set<String> COCHANGE_TRACKED_EXTENSIONS = Set.of(
            ".java", ".xml", ".yml", ".yaml", ".properties", ".sql");

    private final CodeRepositoryMapper codeRepositoryMapper;
    private final CodeSymbolNodeMapper codeSymbolNodeMapper;
    private final CodeCallEdgeMapper codeCallEdgeMapper;
    private final CodeGitCochangeMapper codeGitCochangeMapper;
    private final CodeFileEvolutionMapper codeFileEvolutionMapper;
    private final RepoIssueMapper repoIssueMapper;
    private final GitRepoStorage gitRepoStorage;
    private final VectorIndexStorage vectorIndexStorage;
    private final SettingsService settingsService;
    private final ActivityService activityService;

    /**
     * 管理员手动触发仓库全量重建索引：对 GitHub 远端库先拉取最新提交，再重建全部索引并记录团队动态。
     *
     * @param operatorId 管理员 ID
     * @param repoId     目标仓库 ID
     * @return 索引执行汇总结果
     */
    @Override
    public CommonResult<RepoIndexSummaryResult> reindexRepo(Long operatorId, Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        if (RepoIndexStatusEnum.INDEXING.name().equals(repo.getIndexStatus())) {
            throw new HelixBaseException(ResultEnum.CONFLICT, "该仓库正在构建索引中，请稍候");
        }
        if (RepoPlatformEnum.GITHUB.name().equalsIgnoreCase(repo.getPlatformType())) {
            String latestHash = gitRepoStorage.syncRemoteMirror(
                    repoId,
                    Path.of(repo.getLocalBasePath()),
                    repo.getDefaultBranch(),
                    settingsService.getEffectiveGithubPat());
            if (latestHash != null) {
                repo.setLastCommitHash(latestHash);
            }
        }
        RepoIndexSummaryResult summary = indexRepositoryInternal(repo);
        activityService.record(operatorId, "REINDEX_REPO", repoId, null, null,
                "重建仓库 " + repo.getName() + " 的双螺旋代码索引（" + summary.symbolCount() + " 个符号，"
                        + summary.callEdgeCount() + " 条调用边）",
                Map.of(
                        "symbolCount", summary.symbolCount(),
                        "callEdgeCount", summary.callEdgeCount(),
                        "cochangePairCount", summary.cochangePairCount(),
                        "vectorIndexed", summary.vectorIndexed()
                ));
        return CommonResult.success(summary);
    }

    /**
     * 执行双螺旋代码索引主流程，并在开始/成功/失败时实时更新 {@code code_repository.index_status}。
     *
     * @param repository 仓库实体
     * @return 索引汇总结果
     */
    @Override
    public RepoIndexSummaryResult indexRepositoryInternal(CodeRepository repository) {
        Long repoId = repository.getId();
        Path mirrorDir = Path.of(repository.getLocalBasePath());
        repository.setIndexStatus(RepoIndexStatusEnum.INDEXING.name());
        repository.setIndexError(null);
        repository.setUpdatedAt(LocalDateTime.now());
        codeRepositoryMapper.updateById(repository);

        try {
            // 1. 在短临界区读锁内将 pom.xml 与全部 .java 源码一次性快照至内存，避免长时间占用仓库锁
            GitRepoStorage.RepoSourceSnapshot snapshot = gitRepoStorage.snapshotRepoSources(repoId, mirrorDir);

            // 2. JavaParser 两阶段提取 AST 符号节点、核心业务代码切片与 Spring 感知静态调用图
            AstIndexStats astStats = buildAstAndCallGraph(repoId, snapshot.javaFiles());

            // 3. JGit 单次提交遍历挖掘文件演进热度、有向共变关系图与历史 Bugfix 经验记忆
            int scanLimit = settingsService.getIntValue(SettingsServiceImpl.KEY_GIT_HISTORY_SCAN_LIMIT, 300);
            EvolutionIndexStats evoStats = buildGitEvolutionIndex(repoId, mirrorDir, scanLimit);

            // 4. Qdrant 双集合向量化（离线或未配置有效 API Key 时自动降级，不影响 MySQL 索引与本地缓存）
            boolean codeVecOk = vectorIndexStorage.replaceRepoCodeChunks(repoId, astStats.coreChunks());
            boolean fixVecOk = vectorIndexStorage.replaceRepoFixHistory(repoId, evoStats.fixHistoryPayloads());
            boolean vectorIndexed = codeVecOk || fixVecOk;

            // 5. 生成仓库静态画像 RepoProfile 并更新仓库主表为 READY
            RepoProfile profile = new RepoProfile(
                    repository.getJdkVersion() != null ? repository.getJdkVersion() : "17",
                    detectSpringBootVersion(snapshot.pomXmlContent()),
                    detectJunitVersion(snapshot.pomXmlContent()),
                    extractModules(snapshot.pomXmlContent()),
                    astStats.basePackages(),
                    astStats.mainJavaFiles(),
                    astStats.testJavaFiles(),
                    astStats.symbolCount(),
                    astStats.callEdgeCount(),
                    astStats.coreChunks().size(),
                    evoStats.scannedCommits(),
                    evoStats.bugfixCommits()
            );

            LocalDateTime indexedAt = LocalDateTime.now();
            if (snapshot.headCommitHash() != null) {
                repository.setLastCommitHash(snapshot.headCommitHash());
            }
            repository.setFileCount(snapshot.totalFileCount());
            repository.setSymbolCount(astStats.symbolCount());
            repository.setRepoProfileJson(JsonUtils.toJson(profile));
            repository.setIndexStatus(RepoIndexStatusEnum.READY.name());
            repository.setIndexError(null);
            repository.setIndexedAt(indexedAt);
            repository.setUpdatedAt(indexedAt);
            codeRepositoryMapper.updateById(repository);

            return new RepoIndexSummaryResult(
                    repoId,
                    repository.getIndexStatus(),
                    repository.getLastCommitHash(),
                    snapshot.totalFileCount(),
                    astStats.symbolCount(),
                    astStats.callEdgeCount(),
                    astStats.coreChunks().size(),
                    evoStats.cochangePairCount(),
                    evoStats.evolutionFileCount(),
                    evoStats.fixHistoryPayloads().size(),
                    vectorIndexed,
                    profile,
                    indexedAt
            );
        } catch (Exception ex) {
            log.error("构建仓库 {} 代码索引失败: {}", repoId, ex.getMessage(), ex);
            repository.setIndexStatus(RepoIndexStatusEnum.FAILED.name());
            repository.setIndexError(truncate(ex.getMessage(), 2000));
            repository.setUpdatedAt(LocalDateTime.now());
            codeRepositoryMapper.updateById(repository);
            if (ex instanceof HelixBaseException hbe) {
                throw hbe;
            }
            throw new HelixBaseException(ResultEnum.FAILURE, "构建仓库索引失败: " + ex.getMessage());
        }
    }

    /**
     * 查询指定仓库已生成的静态结构与演化画像；尚未生成时抛出 NOT_FOUND 提示先执行索引。
     *
     * @param repoId 仓库 ID
     * @return 仓库画像响应
     */
    @Override
    public CommonResult<RepoProfile> getRepoProfile(Long repoId) {
        CodeRepository repo = requireRepo(repoId);
        if (repo.getRepoProfileJson() == null || repo.getRepoProfileJson().isBlank()) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "该仓库尚未完成代码索引，请先执行重建索引");
        }
        return CommonResult.success(JsonUtils.fromJson(repo.getRepoProfileJson(), RepoProfile.class));
    }

    /**
     * 级联清理指定仓库的 AST 符号、调用边、Git 共变/演进表以及 Qdrant 双集合向量数据。
     *
     * @param repoId 仓库 ID
     */
    @Override
    public void deleteRepoIndexData(Long repoId) {
        codeCallEdgeMapper.delete(new LambdaQueryWrapper<CodeCallEdge>().eq(CodeCallEdge::getRepoId, repoId));
        codeSymbolNodeMapper.delete(new LambdaQueryWrapper<CodeSymbolNode>().eq(CodeSymbolNode::getRepoId, repoId));
        codeGitCochangeMapper.delete(new LambdaQueryWrapper<CodeGitCochange>().eq(CodeGitCochange::getRepoId, repoId));
        codeFileEvolutionMapper.delete(new LambdaQueryWrapper<CodeFileEvolution>().eq(CodeFileEvolution::getRepoId, repoId));
        vectorIndexStorage.deleteRepoVectors(repoId);
    }

    /**
     * JavaParser 两阶段解析：第一阶段提取全部类/接口/字段/方法符号并落库获取主键，第二阶段结合字段注入与接口单实现规则构建调用边。
     *
     * @param repoId    仓库 ID
     * @param javaFiles 内存中的 Java 源码快照列表
     * @return AST 与调用图统计结果及核心代码切片列表
     */
    private AstIndexStats buildAstAndCallGraph(Long repoId, List<GitRepoStorage.JavaSourceFile> javaFiles) {
        // 使用独立局部 JavaParser 实例（JAVA_21 语法级别），避免多线程并发修改全局 StaticJavaParser 配置
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));

        // 待批量落库的全部 AST 符号节点列表（类/接口/枚举/记录/字段/方法）
        List<CodeSymbolNode> allSymbols = new ArrayList<>();
        // Pass 1 提取的方法 AST 引用列表，供落库回填主键 ID 后在 Pass 2 构建调用边与向量切片
        List<ParsedMethodRef> parsedMethods = new ArrayList<>();
        // 类简单名 -> (字段名 -> 字段简单类型名)，用于方法体内成员变量调用接收者类型推导
        Map<String, Map<String, String>> classFieldTypes = new HashMap<>();
        // 本仓库内已识别的全部类/接口/枚举/记录简单名集合（用于识别静态工具类调用）
        Set<String> knownClassNames = new HashSet<>();
        // 本仓库内所有接口简单名集合（配合单实现映射判定 IMPL_DISPATCH）
        Set<String> interfaceNames = new HashSet<>();
        // 接口/父类简单名 -> 实现类/子类简单名集合（用于识别 Spring 单实现类派发）
        Map<String, Set<String>> interfaceToImplementors = new HashMap<>();
        // 主源码目录（非测试）中出现过的全部 Java 包名有序集合（用于收敛基础包画像）
        Set<String> mainPackages = new TreeSet<>();
        // 主源码目录下的 Java 文件计数
        int mainJavaFiles = 0;
        // 测试源码目录（src/test）下的 Java 文件计数
        int testJavaFiles = 0;

        // Pass 1：遍历全部 Java 文件提取类型、字段与方法符号
        for (GitRepoStorage.JavaSourceFile source : javaFiles) {
            boolean isTest = isTestFile(source.relativePath());
            if (isTest) {
                testJavaFiles++;
            } else {
                mainJavaFiles++;
            }
            ParseResult<CompilationUnit> parseResult = parser.parse(source.content());
            if (!parseResult.isSuccessful() || parseResult.getResult().isEmpty()) {
                log.warn("JavaParser 解析文件失败，跳过: repoId={}, file={}", repoId, source.relativePath());
                continue;
            }
            CompilationUnit cu = parseResult.getResult().get();
            String packageName = cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse("");
            if (!isTest && !packageName.isBlank()) {
                mainPackages.add(packageName);
            }
            String[] sourceLines = source.content().split("\\R", -1);

            for (TypeDeclaration<?> typeDecl : cu.findAll(TypeDeclaration.class)) {
                String className = typeDecl.getNameAsString();
                knownClassNames.add(className);
                String symbolType = resolveTypeKind(typeDecl);
                List<String> typeAnnotations = extractAnnotationNames(typeDecl);
                List<String> superTypes = extractSuperTypes(typeDecl);
                if ("INTERFACE".equals(symbolType)) {
                    interfaceNames.add(className);
                } else {
                    // 记录实现类/子类与接口/父类的映射，供后续 Spring 单实现派发调用边（IMPL_DISPATCH）使用
                    for (String superType : superTypes) {
                        interfaceToImplementors.computeIfAbsent(superType, k -> new LinkedHashSet<>()).add(className);
                    }
                }

                String fqn = packageName.isBlank() ? className : (packageName + "." + className);
                CodeSymbolNode typeNode = new CodeSymbolNode();
                typeNode.setRepoId(repoId);
                typeNode.setFilePath(source.relativePath());
                typeNode.setPackageName(packageName);
                typeNode.setClassName(className);
                typeNode.setSymbolType(symbolType);
                typeNode.setSymbolName(className);
                typeNode.setSignature(truncate(fqn, 500));
                typeNode.setAnnotationsJson(JsonUtils.toJson(typeAnnotations));
                typeNode.setSuperTypesJson(JsonUtils.toJson(superTypes));
                typeNode.setStartLine(startLineOf(typeDecl));
                typeNode.setEndLine(endLineOf(typeDecl));
                typeNode.setJavadocSummary(extractJavadocSummary(typeDecl));
                typeNode.setIsCoreBusiness(false);
                allSymbols.add(typeNode);

                Map<String, String> fieldMap = classFieldTypes.computeIfAbsent(className, k -> new HashMap<>());
                // 提取类成员变量声明（涵盖构造器注入 final 字段、@Autowired/@Resource 字段等）
                for (FieldDeclaration field : typeDecl.getFields()) {
                    List<String> fieldAnns = extractAnnotationNames(field);
                    for (VariableDeclarator var : field.getVariables()) {
                        String simpleType = simplifyTypeName(var.getType().asString());
                        fieldMap.put(var.getNameAsString(), simpleType);

                        CodeSymbolNode fieldNode = new CodeSymbolNode();
                        fieldNode.setRepoId(repoId);
                        fieldNode.setFilePath(source.relativePath());
                        fieldNode.setPackageName(packageName);
                        fieldNode.setClassName(className);
                        fieldNode.setSymbolType("FIELD");
                        fieldNode.setSymbolName(var.getNameAsString());
                        fieldNode.setSignature(truncate(simpleType, 500));
                        fieldNode.setAnnotationsJson(JsonUtils.toJson(fieldAnns));
                        fieldNode.setSuperTypesJson("[]");
                        fieldNode.setStartLine(startLineOf(field));
                        fieldNode.setEndLine(endLineOf(field));
                        fieldNode.setJavadocSummary(extractJavadocSummary(field));
                        fieldNode.setIsCoreBusiness(false);
                        allSymbols.add(fieldNode);
                    }
                }
                // Java Record 组件同样视为类字段，支持 record 内方法调用解析
                if (typeDecl instanceof RecordDeclaration recordDecl) {
                    for (Parameter component : recordDecl.getParameters()) {
                        fieldMap.put(component.getNameAsString(), simplifyTypeName(component.getType().asString()));
                    }
                }

                // 提取类/接口内的全部方法声明
                for (MethodDeclaration method : typeDecl.getMethods()) {
                    int mStart = startLineOf(method);
                    int mEnd = endLineOf(method);
                    List<String> methodAnns = extractAnnotationNames(method);
                    String sig = buildMethodSignature(method);
                    boolean coreBiz = isCoreBusinessMethod(
                            source.relativePath(), packageName, typeAnnotations, method, mStart, mEnd);

                    CodeSymbolNode methodNode = new CodeSymbolNode();
                    methodNode.setRepoId(repoId);
                    methodNode.setFilePath(source.relativePath());
                    methodNode.setPackageName(packageName);
                    methodNode.setClassName(className);
                    methodNode.setSymbolType("METHOD");
                    methodNode.setSymbolName(method.getNameAsString());
                    methodNode.setSignature(truncate(sig, 500));
                    methodNode.setAnnotationsJson(JsonUtils.toJson(methodAnns));
                    methodNode.setSuperTypesJson("[]");
                    methodNode.setStartLine(mStart);
                    methodNode.setEndLine(mEnd);
                    methodNode.setJavadocSummary(extractJavadocSummary(method));
                    methodNode.setIsCoreBusiness(coreBiz);
                    allSymbols.add(methodNode);

                    parsedMethods.add(new ParsedMethodRef(
                            methodNode, method, className, typeAnnotations, sourceLines, method.getParameters().size()));
                }
            }
        }

        // 先清除旧的符号与调用边记录，再批量插入全部新符号以回填自增主键 ID
        codeCallEdgeMapper.delete(new LambdaQueryWrapper<CodeCallEdge>().eq(CodeCallEdge::getRepoId, repoId));
        codeSymbolNodeMapper.delete(new LambdaQueryWrapper<CodeSymbolNode>().eq(CodeSymbolNode::getRepoId, repoId));
        for (CodeSymbolNode node : allSymbols) {
            codeSymbolNodeMapper.insert(node);
        }

        // "类名#方法名" -> 候选方法符号节点列表，供 Pass 2 按接收者类型和方法名定位被调方法
        Map<String, List<CodeSymbolNode>> methodLookup = new HashMap<>();
        // 方法符号主键 ID -> 形参个数，用于存在同名重载方法时按实参数量精确匹配
        Map<Long, Integer> methodArityMap = new HashMap<>();
        // 筛选出的核心业务方法向量切片载荷列表（将写入 Qdrant code_chunks）
        List<VectorIndexStorage.CodeChunkPayload> coreChunks = new ArrayList<>();
        for (ParsedMethodRef ref : parsedMethods) {
            CodeSymbolNode node = ref.node();
            methodLookup.computeIfAbsent(ref.className() + "#" + node.getSymbolName(), k -> new ArrayList<>()).add(node);
            methodArityMap.put(node.getId(), ref.paramCount());
            if (Boolean.TRUE.equals(node.getIsCoreBusiness())) {
                coreChunks.add(buildCodeChunkPayload(ref));
            }
        }

        // Pass 2：遍历每个方法体内的 MethodCallExpr 构建 DIRECT_CALL 与 Spring 单实现 IMPL_DISPATCH 调用边
        // 已落库调用边去重键集合（格式：callerId:calleeId:edgeType）
        Set<String> dedupEdgeKeys = new HashSet<>();
        // 本次构建成功写入的静态调用边总数
        int edgeCount = 0;
        for (ParsedMethodRef ref : parsedMethods) {
            Long callerId = ref.node().getId();
            if (callerId == null || ref.astMethod().getBody().isEmpty()) {
                continue;
            }
            // 当前方法可见作用域内的变量名 -> 简单类型名映射（合并类字段、方法形参与局部变量）
            Map<String, String> scopeVarTypes = new HashMap<>(classFieldTypes.getOrDefault(ref.className(), Map.of()));
            for (Parameter param : ref.astMethod().getParameters()) {
                scopeVarTypes.put(param.getNameAsString(), simplifyTypeName(param.getType().asString()));
            }
            for (VariableDeclarator localVar : ref.astMethod().findAll(VariableDeclarator.class)) {
                scopeVarTypes.put(localVar.getNameAsString(), simplifyTypeName(localVar.getType().asString()));
            }

            for (MethodCallExpr call : ref.astMethod().findAll(MethodCallExpr.class)) {
                String targetClass = resolveCallReceiverType(call, ref.className(), scopeVarTypes, knownClassNames);
                if (targetClass == null) {
                    continue;
                }
                String calledName = call.getNameAsString();
                int argCount = call.getArguments().size();

                // 建立直接调用边（DIRECT_CALL）
                for (CodeSymbolNode callee : matchTargetMethods(methodLookup, methodArityMap, targetClass, calledName, argCount)) {
                    if (addEdgeIfAbsent(repoId, callerId, callee.getId(), "DIRECT_CALL", dedupEdgeKeys)) {
                        edgeCount++;
                    }
                }
                // Spring 特征启发式：若接收类型为接口且仓库内仅有唯一实现类，则额外建立 IMPL_DISPATCH 派发边
                if (interfaceNames.contains(targetClass)) {
                    Set<String> impls = interfaceToImplementors.get(targetClass);
                    if (impls != null && impls.size() == 1) {
                        String uniqueImplClass = impls.iterator().next();
                        for (CodeSymbolNode implCallee : matchTargetMethods(
                                methodLookup, methodArityMap, uniqueImplClass, calledName, argCount)) {
                            if (addEdgeIfAbsent(repoId, callerId, implCallee.getId(), "IMPL_DISPATCH", dedupEdgeKeys)) {
                                edgeCount++;
                            }
                        }
                    }
                }
            }
        }

        return new AstIndexStats(
                allSymbols.size(),
                edgeCount,
                mainJavaFiles,
                testJavaFiles,
                deriveBasePackages(mainPackages),
                coreChunks
        );
    }

    /**
     * 基于 JGit 历史扫描结果构建文件演进热度表、有向文件共变关系表及历史修复经验（Commit-as-Memory）载荷列表。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录
     * @param scanLimit 扫描最近提交数量上限
     * @return 演进索引统计与历史修复载荷
     */
    private EvolutionIndexStats buildGitEvolutionIndex(Long repoId, Path mirrorDir, int scanLimit) {
        // JGit 扫描得到的有效非合并历史提交列表（按时间由新到旧）
        List<GitRepoStorage.CommitHistoryEntry> commits = gitRepoStorage.scanCommitHistory(
                repoId, mirrorDir, scanLimit);
        // 当前仓库在 repo_issue 中带有缺陷类标签的 Issue 编号集合（供第二层兜底判定使用）
        Set<Integer> bugIssueNumbers = loadBugLabeledIssueNumbers(repoId);

        // 文件相对路径 -> 文件演进统计累加器（总提交数、Bugfix 数与最近提交元数据）
        Map<String, FileEvolutionAccumulator> evoMap = new LinkedHashMap<>();
        // 无序文件对键（fileA\0fileB） -> 同次提交共同修改次数
        Map<String, Integer> unorderedPairCount = new HashMap<>();
        // 提取的历史 Bugfix 修复经验载荷列表（供 Commit-as-Memory 检索与向量化）
        List<VectorIndexStorage.FixHistoryPayload> fixPayloads = new ArrayList<>();
        // 扫描窗口内命中的缺陷修复类提交总数
        int bugfixCommits = 0;

        for (GitRepoStorage.CommitHistoryEntry commit : commits) {
            // 三层递进判定：第一层正则 -> 第二层关联缺陷 Issue 标签兜底 -> 第三层 Diff 结构启发兜底
            boolean isBugfix = isBugfixCommit(commit, bugIssueNumbers);
            if (isBugfix) {
                bugfixCommits++;
            }
            // 仅将代码与核心配置文件纳入共变图统计，过滤无关文档噪声
            List<String> trackedFiles = commit.changedFiles().stream()
                    .filter(this::isTrackedCochangeFile)
                    .distinct()
                    .sorted()
                    .toList();

            for (String file : trackedFiles) {
                FileEvolutionAccumulator acc = evoMap.computeIfAbsent(file, k -> new FileEvolutionAccumulator());
                acc.commitCount++;
                if (isBugfix) {
                    acc.bugfixCount++;
                }
                // RevWalk 按由新到旧遍历，首次见到的提交即为该文件最近一次修改
                if (acc.lastCommitHash == null) {
                    acc.lastCommitHash = commit.commitHash();
                    acc.lastCommitMsg = truncate(commit.shortMessage(), 500);
                    acc.lastModifiedAt = commit.committedAt();
                }
            }

            // 对同一次 Commit 内共同变更的文件两两配对累计共变次数
            for (int i = 0; i < trackedFiles.size(); i++) {
                for (int j = i + 1; j < trackedFiles.size(); j++) {
                    String pairKey = trackedFiles.get(i) + "\u0000" + trackedFiles.get(j);
                    unorderedPairCount.merge(pairKey, 1, Integer::sum);
                }
            }

            // 收集历史 Bugfix 修复经验载荷（Commit-as-Memory）
            if (isBugfix && commit.unifiedDiffSummary() != null && !commit.unifiedDiffSummary().isBlank()) {
                String committedAtIso = commit.committedAt() != null ? commit.committedAt().toString() : "";
                String text = "Fix Commit: " + commit.fullMessage()
                        + "\nChanged Files: " + String.join(", ", commit.changedFiles())
                        + "\nDiff:\n" + commit.unifiedDiffSummary();
                fixPayloads.add(new VectorIndexStorage.FixHistoryPayload(
                        commit.commitHash(),
                        truncate(commit.shortMessage(), 500),
                        commit.changedFiles(),
                        committedAtIso,
                        commit.unifiedDiffSummary(),
                        text
                ));
            }
        }

        // 仓库内单文件最大提交次数与最大 Bugfix 次数（用作归一化热点分分母）
        int maxCommits = evoMap.values().stream().mapToInt(a -> a.commitCount).max().orElse(1);
        int maxBugfixes = Math.max(1, evoMap.values().stream().mapToInt(a -> a.bugfixCount).max().orElse(0));

        // 替换写入 code_file_evolution
        codeFileEvolutionMapper.delete(new LambdaQueryWrapper<CodeFileEvolution>().eq(CodeFileEvolution::getRepoId, repoId));
        for (Map.Entry<String, FileEvolutionAccumulator> entry : evoMap.entrySet()) {
            FileEvolutionAccumulator acc = entry.getValue();
            // 归一化热点评分：缺陷修复频次权重 0.6 + 变更活跃度权重 0.4，值域稳定在 [0.0000, 1.0000]
            double rawHotspot = 0.4 * ((double) acc.commitCount / Math.max(1, maxCommits))
                    + 0.6 * ((double) acc.bugfixCount / maxBugfixes);
            CodeFileEvolution evo = new CodeFileEvolution();
            evo.setRepoId(repoId);
            evo.setFilePath(entry.getKey());
            evo.setCommitCount(acc.commitCount);
            evo.setBugfixCount(acc.bugfixCount);
            evo.setHotspotScore(BigDecimal.valueOf(Math.min(1.0, rawHotspot)).setScale(4, RoundingMode.HALF_UP));
            evo.setLastCommitHash(acc.lastCommitHash);
            evo.setLastCommitMsg(acc.lastCommitMsg);
            evo.setLastModifiedAt(acc.lastModifiedAt);
            codeFileEvolutionMapper.insert(evo);
        }

        // 替换写入有向共变关系表 code_git_cochange（A -> B 与 B -> A 各自按分母提交数计算条件概率 P(B|A)）
        codeGitCochangeMapper.delete(new LambdaQueryWrapper<CodeGitCochange>().eq(CodeGitCochange::getRepoId, repoId));
        // 本次写入的有向共变关系记录总行数
        int cochangeRows = 0;
        for (Map.Entry<String, Integer> entry : unorderedPairCount.entrySet()) {
            String[] parts = entry.getKey().split("\u0000", 2);
            String fileA = parts[0];
            String fileB = parts[1];
            int count = entry.getValue();
            int commitsA = Math.max(1, evoMap.get(fileA).commitCount);
            int commitsB = Math.max(1, evoMap.get(fileB).commitCount);

            insertCochangeRow(repoId, fileA, fileB, count, commitsA);
            insertCochangeRow(repoId, fileB, fileA, count, commitsB);
            cochangeRows += 2;
        }

        return new EvolutionIndexStats(commits.size(), bugfixCommits, cochangeRows, evoMap.size(), fixPayloads);
    }

    /**
     * 插入一条有向共变记录，计算 {@code P(B|A) = min(1.0, cochangeCount / commitCount(A))} 并保留 4 位小数。
     *
     * @param repoId        仓库 ID
     * @param fileA         源变更文件 A
     * @param fileB         伴随变更文件 B
     * @param cochangeCount 共变次数
     * @param commitsA      文件 A 的总提交次数
     */
    private void insertCochangeRow(Long repoId, String fileA, String fileB, int cochangeCount, int commitsA) {
        double conf = Math.min(1.0, (double) cochangeCount / Math.max(1, commitsA));
        CodeGitCochange row = new CodeGitCochange();
        row.setRepoId(repoId);
        row.setFileA(fileA);
        row.setFileB(fileB);
        row.setCochangeCount(cochangeCount);
        row.setConfidence(BigDecimal.valueOf(conf).setScale(4, RoundingMode.HALF_UP));
        codeGitCochangeMapper.insert(row);
    }

    /**
     * 三层递进判定提交是否为缺陷修复提交：
     * <ol>
     *     <li>第一层：中英文正向关键字词库 + 负向噪声过滤（排除 {@code fix typo}、{@code docs:/style:/chore:}、纯文档/仅测试夹具及纯注释/空行提交）；</li>
     *     <li>第二层（兜底）：提取提交关联的 Issue 编号，校验对应 {@code repo_issue} 是否带缺陷类标签；</li>
     *     <li>第三层（兜底）：当提交信息无规范前缀且改动收敛于已有业务 Java 类时，基于 Diff 结构特征启发式打分。</li>
     * </ol>
     *
     * @param commit          单条有效历史提交记录
     * @param bugIssueNumbers 本仓库带缺陷类标签的 Issue 编号集合
     * @return 判定为缺陷修复提交时返回 true
     */
    private boolean isBugfixCommit(GitRepoStorage.CommitHistoryEntry commit, Set<Integer> bugIssueNumbers) {
        if (matchesLayer1KeywordRule(commit)) {
            return true;
        }
        if (matchesBugIssueLabel(commit.fullMessage(), bugIssueNumbers)) {
            return true;
        }
        return matchesDiffStructureHeuristics(commit);
    }

    /**
     * 第一层判定：基于中英文正向缺陷词库匹配提交信息，并经过负向降噪规则过滤非业务缺陷提交。
     *
     * @param commit 单条有效历史提交记录
     * @return 命中中英文正向词库且不属于噪声提交时返回 true
     */
    private boolean matchesLayer1KeywordRule(GitRepoStorage.CommitHistoryEntry commit) {
        String msg = commit.fullMessage();
        if (msg == null || msg.isBlank()) {
            return false;
        }
        // 分别匹配英文词边界词库与中文短语词库
        boolean hitKeyword = BUGFIX_EN_KEYWORD_PATTERN.matcher(msg).find()
                || BUGFIX_ZH_KEYWORD_PATTERN.matcher(msg).find();
        if (!hitKeyword) {
            return false;
        }
        return !isLayer1NoiseCommit(commit);
    }

    /**
     * 第一层负向降噪过滤：排除显式非业务修复前缀、拼写/格式化/注释噪声、无主源码/配置变动（如纯文档或仅测试夹具）以及纯注释/空行 Diff 提交。
     *
     * @param commit 单条有效历史提交记录
     * @return 属于噪声提交应予排除时返回 true
     */
    private boolean isLayer1NoiseCommit(GitRepoStorage.CommitHistoryEntry commit) {
        String trimmedMsg = commit.fullMessage().trim();
        if (LAYER1_NOISE_PREFIX_PATTERN.matcher(trimmedMsg).find()) {
            return true;
        }
        if (LAYER1_NOISE_MESSAGE_PATTERN.matcher(trimmedMsg).find()) {
            return true;
        }
        // 若本次提交未触及任何非测试目录的源码或配置文件（例如仅改 README.md 或仅改 src/test 夹具），排除
        if (!hasMainCodeOrConfigChange(commit.changedFiles())) {
            return true;
        }
        // 对于已生成完整 Diff 统计的小范围提交，若增删行全部为空行或注释（有效代码变更行数为 0），排除
        return commit.diffStats() != null
                && commit.unifiedDiffSummary() != null
                && commit.diffStats().effectiveCodeLines() == 0;
    }

    /**
     * 判断提交的变更文件列表中是否包含至少一个非测试目录（非 {@code src/test}）的业务源码或核心配置文件。
     *
     * @param changedFiles 本次提交涉及的规范化文件路径列表
     * @return 包含至少一个主源码/配置文件时返回 true
     */
    private boolean hasMainCodeOrConfigChange(List<String> changedFiles) {
        if (changedFiles == null || changedFiles.isEmpty()) {
            return false;
        }
        for (String path : changedFiles) {
            if (!isTestFile(path) && isTrackedCochangeFile(path)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 预加载指定仓库在 {@code repo_issue} 表中带有缺陷类标签的 Issue 编号集合，避免扫描每条提交时重复查库。
     *
     * @param repoId 仓库 ID
     * @return 带缺陷标签的 Issue 编号去重集合
     */
    private Set<Integer> loadBugLabeledIssueNumbers(Long repoId) {
        // 本仓库已同步缓存的全部 Issue 列表
        List<RepoIssue> issues = repoIssueMapper.selectList(
                new LambdaQueryWrapper<RepoIssue>().eq(RepoIssue::getRepoId, repoId));
        if (issues.isEmpty()) {
            return Set.of();
        }
        // 命中缺陷标签条件的 Issue 编号集合
        Set<Integer> bugIssueNumbers = new HashSet<>();
        for (RepoIssue issue : issues) {
            if (issue.getIssueNumber() == null || issue.getLabelsJson() == null || issue.getLabelsJson().isBlank()) {
                continue;
            }
            try {
                // 解析 Issue 标签 JSON 数组
                List<String> labels = JsonUtils.fromJson(issue.getLabelsJson(), new TypeReference<>() {
                });
                if (hasBugLabel(labels)) {
                    bugIssueNumbers.add(issue.getIssueNumber());
                }
            } catch (Exception ignored) {
                // 忽略格式异常的标签 JSON，继续处理其余 Issue
            }
        }
        return bugIssueNumbers;
    }

    /**
     * 判断 Issue 标签列表是否包含常见缺陷类标签（兼容英文标准标签及中英文关键字子串）。
     *
     * @param labels Issue 标签名称列表
     * @return 若包含任一缺陷类标签返回 true
     */
    private boolean hasBugLabel(List<String> labels) {
        if (labels == null || labels.isEmpty()) {
            return false;
        }
        for (String raw : labels) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String lower = raw.trim().toLowerCase(Locale.ROOT);
            if (BUG_ISSUE_LABELS.contains(lower)
                    || lower.contains("bug")
                    || lower.contains("defect")
                    || lower.contains("缺陷")
                    || lower.contains("故障")
                    || lower.contains("报错")
                    || lower.contains("异常")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 第二层兜底：从提交信息中提取 {@code #12} / {@code GH-12} 等 Issue 引用号，命中带缺陷标签的 Issue 时判定为修复提交。
     *
     * @param fullMessage     完整提交说明
     * @param bugIssueNumbers 本仓库带缺陷标签的 Issue 编号集合
     * @return 若关联了任一缺陷类 Issue 返回 true
     */
    private boolean matchesBugIssueLabel(String fullMessage, Set<Integer> bugIssueNumbers) {
        if (bugIssueNumbers.isEmpty() || fullMessage == null || fullMessage.isBlank()) {
            return false;
        }
        Matcher matcher = ISSUE_REF_PATTERN.matcher(fullMessage);
        while (matcher.find()) {
            try {
                int issueNum = Integer.parseInt(matcher.group(1));
                if (bugIssueNumbers.contains(issueNum)) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                // 忽略超长数字串
            }
        }
        return false;
    }

    /**
     * 第三层兜底：基于 Diff 结构统计特征与代码片段模式执行确定性启发式判定（不依赖提交信息关键字）。
     * <p>排除初始根提交、显式声明非修复前缀（如 {@code feat:}、{@code refactor:}）及新增整类文件的新功能提交，
     * 对收敛在已有主源码 Java 文件中的小改动综合防御代码、条件修正、伴随回归测试与微创替换信号打分。</p>
     *
     * @param commit 单条有效提交记录
     * @return 结构启发式综合得分达到阈值（{@value #HEURISTIC_MIN_PASS_SCORE}）时返回 true
     */
    private boolean matchesDiffStructureHeuristics(GitRepoStorage.CommitHistoryEntry commit) {
        GitRepoStorage.CommitDiffStats stats = commit.diffStats();
        if (stats == null || stats.parentCount() != 1) {
            return false;
        }
        String diff = commit.unifiedDiffSummary();
        if (diff == null || diff.isBlank()) {
            return false;
        }
        // 尊重显式声明的非修复 Conventional Commit 前缀（如 feat:/docs:/refactor:/chore:），避免误判
        if (EXPLICIT_NON_FIX_PREFIX_PATTERN.matcher(commit.fullMessage().trim()).find()) {
            return false;
        }
        // 改动必须收敛：总文件数 <= 5、仅修改已有主源码 Java 类（1~3 个）且不新增主源码类、增删行数紧凑
        int fileCount = commit.changedFiles().size();
        if (fileCount < 1 || fileCount > HEURISTIC_MAX_CHANGED_FILES) {
            return false;
        }
        if (stats.addedMainJavaFiles() > 0
                || stats.modifiedMainJavaFiles() < 1
                || stats.modifiedMainJavaFiles() > HEURISTIC_MAX_MODIFIED_MAIN_FILES) {
            return false;
        }
        if (stats.addedLines() < 1
                || stats.effectiveCodeLines() < 1
                || stats.addedLines() > HEURISTIC_MAX_ADDED_LINES
                || (stats.addedLines() + stats.deletedLines()) > HEURISTIC_MAX_TOTAL_CHURN_LINES) {
            return false;
        }

        // 结构启发式累计得分（达到 HEURISTIC_MIN_PASS_SCORE 判定为缺陷修复）
        int score = 0;
        // 信号 1（+2 分）：新增防御性代码（判空/边界/异常）或改写了已有 if 条件表达式
        if (hasDefensiveOrConditionFixInDiff(diff)) {
            score += 2;
        }
        // 信号 2（+2 分）：在修改已有主源码的同时伴随新增或修改测试目录 Java 文件（典型修 bug + 补单测）
        if (stats.touchedTestJavaFiles() >= 1) {
            score += 2;
        }
        // 信号 3（+1 分）：单文件极小范围行级微创替换（1~15 行增删），作为辅助收敛加分
        if (stats.modifiedMainJavaFiles() == 1
                && stats.addedLines() <= 15
                && stats.deletedLines() >= 1
                && stats.deletedLines() <= 15) {
            score += 1;
        }
        return score >= HEURISTIC_MIN_PASS_SCORE;
    }

    /**
     * 检查精简 Unified Diff 的有效新增/删除代码行中是否包含判空/边界/异常防御代码或 {@code if} 条件表达式修正。
     *
     * @param unifiedDiff 精简 Unified Diff 文本
     * @return 命中防御性代码或条件表达式修正特征时返回 true
     */
    private boolean hasDefensiveOrConditionFixInDiff(String unifiedDiff) {
        // 标记 Diff 中是否同时存在被删除与被新增的 if 条件行（典型布尔取反或边界运算符修改）
        boolean hasRemovedIf = false;
        boolean hasAddedIf = false;
        for (String line : unifiedDiff.split("\\R")) {
            if (line.startsWith("+") && !line.startsWith("+++")) {
                String code = line.substring(1).trim();
                if (isPureCommentLine(code)) {
                    continue;
                }
                if (DEFENSIVE_CODE_PATTERN.matcher(code).find()) {
                    return true;
                }
                if (IF_CONDITION_LINE_PATTERN.matcher(code).find()) {
                    hasAddedIf = true;
                }
            } else if (line.startsWith("-") && !line.startsWith("---")) {
                String code = line.substring(1).trim();
                if (!isPureCommentLine(code) && IF_CONDITION_LINE_PATTERN.matcher(code).find()) {
                    hasRemovedIf = true;
                }
            }
        }
        return hasRemovedIf && hasAddedIf;
    }

    /**
     * 判断去除首尾空白后的代码行是否为空行或纯注释行，避免注释文本干扰防御性代码启发式判断。
     *
     * @param trimmedCode 去除首尾空白后的单行代码文本
     * @return 若为空行或纯注释行返回 true
     */
    private boolean isPureCommentLine(String trimmedCode) {
        return trimmedCode.isEmpty()
                || trimmedCode.startsWith("//")
                || trimmedCode.startsWith("/*")
                || trimmedCode.startsWith("*");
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
     * 识别 AST 类型声明的具体符号种类（INTERFACE / CLASS / ENUM / RECORD）。
     *
     * @param typeDecl AST 类型声明节点
     * @return 符号类型字符串
     */
    private String resolveTypeKind(TypeDeclaration<?> typeDecl) {
        if (typeDecl instanceof ClassOrInterfaceDeclaration cid) {
            return cid.isInterface() ? "INTERFACE" : "CLASS";
        }
        if (typeDecl instanceof EnumDeclaration) {
            return "ENUM";
        }
        if (typeDecl instanceof RecordDeclaration) {
            return "RECORD";
        }
        return "CLASS";
    }

    /**
     * 提取 AST 节点上标注的全部注解简单名列表。
     *
     * @param decl 支持注解的声明节点
     * @return 注解名称列表
     */
    private List<String> extractAnnotationNames(BodyDeclaration<?> decl) {
        return decl.getAnnotations().stream()
                .map(ann -> ann.getName().getIdentifier())
                .toList();
    }

    /**
     * 提取类/接口/枚举/记录体所继承或实现的父类型简单名列表。
     *
     * @param typeDecl AST 类型声明节点
     * @return 父类型简单名列表
     */
    private List<String> extractSuperTypes(TypeDeclaration<?> typeDecl) {
        List<String> types = new ArrayList<>();
        if (typeDecl instanceof ClassOrInterfaceDeclaration cid) {
            cid.getExtendedTypes().forEach(t -> types.add(simplifyTypeName(t.getNameAsString())));
            cid.getImplementedTypes().forEach(t -> types.add(simplifyTypeName(t.getNameAsString())));
        } else if (typeDecl instanceof RecordDeclaration rd) {
            rd.getImplementedTypes().forEach(t -> types.add(simplifyTypeName(t.getNameAsString())));
        } else if (typeDecl instanceof EnumDeclaration ed) {
            ed.getImplementedTypes().forEach(t -> types.add(simplifyTypeName(t.getNameAsString())));
        }
        return types;
    }

    /**
     * 剥离类型声明中的泛型参数与数组后缀，提取简洁类名（如 {@code List<Order>} → {@code List}）。
     *
     * @param rawType 原始类型字符串
     * @return 规整后的简单类名
     */
    private String simplifyTypeName(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return "";
        }
        String cleaned = rawType.trim();
        int genericIdx = cleaned.indexOf('<');
        if (genericIdx > 0) {
            cleaned = cleaned.substring(0, genericIdx);
        }
        cleaned = cleaned.replace("[]", "").replace("...", "").trim();
        int dotIdx = cleaned.lastIndexOf('.');
        return dotIdx >= 0 ? cleaned.substring(dotIdx + 1) : cleaned;
    }

    /**
     * 构造紧凑的方法参数签名（格式：{@code methodName(ParamType1, ParamType2)}）。
     *
     * @param method AST 方法声明节点
     * @return 方法签名字符串
     */
    private String buildMethodSignature(MethodDeclaration method) {
        String params = method.getParameters().stream()
                .map(p -> simplifyTypeName(p.getType().asString()))
                .reduce((a, b) -> a + ", " + b)
                .orElse("");
        return method.getNameAsString() + "(" + params + ")";
    }

    /**
     * 判定方法是否属于核心业务逻辑切片（过滤测试代码、纯数据模型、短方法与样板 Getter/Setter）。
     *
     * @param filePath        文件相对路径
     * @param packageName     包名
     * @param typeAnnotations 所属类的注解名列表
     * @param method          AST 方法声明
     * @param startLine       起始行号
     * @param endLine         结束行号
     * @return 是否入选 Qdrant {@code code_chunks} 向量化
     */
    private boolean isCoreBusinessMethod(String filePath,
                                         String packageName,
                                         List<String> typeAnnotations,
                                         MethodDeclaration method,
                                         int startLine,
                                         int endLine) {
        if (isTestFile(filePath)) {
            return false;
        }
        int lineSpan = endLine - startLine + 1;
        if (lineSpan < 4) {
            return false;
        }
        String name = method.getNameAsString();
        if (BOILERPLATE_METHODS.contains(name)) {
            return false;
        }
        if ((name.startsWith("get") || name.startsWith("set") || name.startsWith("is")) && lineSpan <= 4) {
            return false;
        }
        boolean hasBusinessStereotype = typeAnnotations.stream().anyMatch(BUSINESS_STEREOTYPES::contains);
        if (!hasBusinessStereotype && isPureModelPackage(packageName)) {
            return false;
        }
        return true;
    }

    /**
     * 判断包名是否位于纯数据结构/POJO/异常包下，避免对简单实体类做无意义向量切片。
     *
     * @param packageName Java 包名
     * @return 是否为纯模型包
     */
    private boolean isPureModelPackage(String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return false;
        }
        for (String seg : packageName.toLowerCase(Locale.ROOT).split("\\.")) {
            if (PURE_MODEL_PACKAGE_SEGMENTS.contains(seg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 组装单个核心业务方法的富文本切片载荷，包含路径、类注解、Javadoc 及方法体源码。
     *
     * @param ref 已落库的方法 AST 引用
     * @return 向量切片载荷
     */
    private VectorIndexStorage.CodeChunkPayload buildCodeChunkPayload(ParsedMethodRef ref) {
        CodeSymbolNode node = ref.node();
        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(node.getFilePath()).append('\n');
        sb.append("Class: ").append(node.getClassName());
        if (!ref.typeAnnotations().isEmpty()) {
            sb.append(" [").append(String.join(", ", ref.typeAnnotations())).append(']');
        }
        sb.append('\n');
        sb.append("Method: ").append(node.getSignature()).append('\n');
        if (node.getJavadocSummary() != null && !node.getJavadocSummary().isBlank()) {
            sb.append("Doc: ").append(node.getJavadocSummary()).append('\n');
        }
        int from = Math.max(1, node.getStartLine());
        int to = Math.min(ref.sourceLines().length, node.getEndLine());
        for (int line = from; line <= to; line++) {
            sb.append(ref.sourceLines()[line - 1]).append('\n');
            if (sb.length() > 3000) {
                sb.append("... [truncated]");
                break;
            }
        }
        return new VectorIndexStorage.CodeChunkPayload(
                node.getId(),
                node.getFilePath(),
                node.getClassName(),
                node.getSymbolName(),
                node.getSignature(),
                node.getStartLine(),
                node.getEndLine(),
                sb.toString()
        );
    }

    /**
     * 解析方法调用表达式 {@link MethodCallExpr} 的接收者类型简单名（支持同类调用、字段/局部变量/形参调用及静态工具类调用）。
     *
     * @param call            方法调用 AST 节点
     * @param enclosingClass  当前所在类名
     * @param scopeVarTypes   当前方法可见的变量名到类型映射表
     * @param knownClassNames 本仓库已知类/接口名集合
     * @return 目标接收者类名，无法解析时返回 null
     */
    private String resolveCallReceiverType(MethodCallExpr call,
                                           String enclosingClass,
                                           Map<String, String> scopeVarTypes,
                                           Set<String> knownClassNames) {
        Optional<Expression> scopeOpt = call.getScope();
        if (scopeOpt.isEmpty() || scopeOpt.get() instanceof ThisExpr) {
            return enclosingClass;
        }
        Expression scope = scopeOpt.get();
        if (scope instanceof NameExpr nameExpr) {
            String ident = nameExpr.getNameAsString();
            String resolved = scopeVarTypes.get(ident);
            if (resolved != null) {
                return resolved;
            }
            if (knownClassNames.contains(ident)) {
                return ident;
            }
        } else if (scope instanceof FieldAccessExpr fa && fa.getScope() instanceof ThisExpr) {
            return scopeVarTypes.get(fa.getNameAsString());
        }
        return null;
    }

    /**
     * 按类名与方法名在仓库符号索引中查找目标方法；存在多个重载时优先匹配实参个数一致的方法。
     *
     * @param methodLookup   方法查找表
     * @param methodArityMap 方法主键到参数个数的映射
     * @param targetClass    目标类名
     * @param methodName     方法名
     * @param argCount       调用实参个数
     * @return 匹配的目标方法节点列表
     */
    private List<CodeSymbolNode> matchTargetMethods(Map<String, List<CodeSymbolNode>> methodLookup,
                                                    Map<Long, Integer> methodArityMap,
                                                    String targetClass,
                                                    String methodName,
                                                    int argCount) {
        List<CodeSymbolNode> candidates = methodLookup.get(targetClass + "#" + methodName);
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        if (candidates.size() == 1) {
            return candidates;
        }
        List<CodeSymbolNode> exactArity = candidates.stream()
                .filter(c -> Objects.equals(methodArityMap.get(c.getId()), argCount))
                .toList();
        return exactArity.isEmpty() ? candidates : exactArity;
    }

    /**
     * 去重插入单条静态调用边（跳过自调用与已存在边）。
     *
     * @param repoId        仓库 ID
     * @param callerId      调用方符号 ID
     * @param calleeId      被调用方符号 ID
     * @param edgeType      调用边类型（DIRECT_CALL / IMPL_DISPATCH）
     * @param dedupEdgeKeys 已插入边去重键集合
     * @return 若实际新增插入返回 true
     */
    private boolean addEdgeIfAbsent(Long repoId,
                                    Long callerId,
                                    Long calleeId,
                                    String edgeType,
                                    Set<String> dedupEdgeKeys) {
        if (calleeId == null || Objects.equals(callerId, calleeId)) {
            return false;
        }
        String key = callerId + ":" + calleeId + ":" + edgeType;
        if (!dedupEdgeKeys.add(key)) {
            return false;
        }
        CodeCallEdge edge = new CodeCallEdge();
        edge.setRepoId(repoId);
        edge.setCallerSymbolId(callerId);
        edge.setCalleeSymbolId(calleeId);
        edge.setEdgeType(edgeType);
        codeCallEdgeMapper.insert(edge);
        return true;
    }

    /**
     * 从主源码包集合中收敛提取顶层公共基础包列表（最多取前 5 个）。
     *
     * @param mainPackages 主源码目录中扫描到的全部包名集合
     * @return 顶层基础包路径列表
     */
    private List<String> deriveBasePackages(Set<String> mainPackages) {
        if (mainPackages.isEmpty()) {
            return List.of();
        }
        Set<String> roots = new LinkedHashSet<>();
        for (String pkg : mainPackages) {
            String[] segs = pkg.split("\\.");
            if (segs.length >= 3) {
                roots.add(segs[0] + "." + segs[1] + "." + segs[2]);
            } else {
                roots.add(pkg);
            }
            if (roots.size() >= 5) {
                break;
            }
        }
        return new ArrayList<>(roots);
    }

    /**
     * 从 {@code pom.xml} 文本中探测 Spring Boot 版本号，未命中时返回 null。
     *
     * @param pomXml pom.xml 原文内容
     * @return Spring Boot 版本字符串或 null
     */
    private String detectSpringBootVersion(String pomXml) {
        if (pomXml == null) {
            return null;
        }
        Matcher m1 = SPRING_BOOT_PARENT_PATTERN.matcher(pomXml);
        if (m1.find()) {
            return m1.group(1);
        }
        Matcher m2 = SPRING_BOOT_PROP_PATTERN.matcher(pomXml);
        return m2.find() ? m2.group(1) : null;
    }

    /**
     * 从 {@code pom.xml} 依赖声明中探测测试框架版本（JUnit 5 / JUnit 4 / Unknown）。
     *
     * @param pomXml pom.xml 原文内容
     * @return 测试框架标识
     */
    private String detectJunitVersion(String pomXml) {
        if (pomXml == null) {
            return "Unknown";
        }
        if (pomXml.contains("junit-jupiter") || pomXml.contains("spring-boot-starter-test")) {
            return "JUnit 5";
        }
        if (pomXml.contains("<artifactId>junit</artifactId>")) {
            return "JUnit 4";
        }
        return "Unknown";
    }

    /**
     * 从父级 {@code pom.xml} 中提取 Maven 多模块子模块名称列表。
     *
     * @param pomXml pom.xml 原文内容
     * @return 子模块名称列表
     */
    private List<String> extractModules(String pomXml) {
        if (pomXml == null || !pomXml.contains("<module>")) {
            return List.of();
        }
        List<String> modules = new ArrayList<>();
        Matcher matcher = MODULE_PATTERN.matcher(pomXml);
        while (matcher.find()) {
            modules.add(matcher.group(1));
        }
        return modules;
    }

    /**
     * 判断相对路径是否属于测试代码目录。
     *
     * @param relativePath 规范化相对路径
     * @return 是否位于测试源码目录
     */
    private boolean isTestFile(String relativePath) {
        return relativePath.startsWith("src/test/") || relativePath.contains("/src/test/");
    }

    /**
     * 判断文件扩展名是否属于需要纳入 Git 共变图统计的代码或核心配置文件。
     *
     * @param filePath 相对路径
     * @return 是否纳入共变统计
     */
    private boolean isTrackedCochangeFile(String filePath) {
        String lower = filePath.toLowerCase(Locale.ROOT);
        for (String ext : COCHANGE_TRACKED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 安全提取 AST 节点的起始行号（缺失范围信息时默认为 1）。
     *
     * @param node AST 节点
     * @return 1-based 起始行号
     */
    private int startLineOf(Node node) {
        return node.getRange().map(r -> r.begin.line).orElse(1);
    }

    /**
     * 安全提取 AST 节点的结束行号（缺失范围信息时回退起始行号）。
     *
     * @param node AST 节点
     * @return 1-based 结束行号
     */
    private int endLineOf(Node node) {
        return node.getRange().map(r -> r.end.line).orElse(startLineOf(node));
    }

    /**
     * 提取 AST 声明节点的 Javadoc 描述摘要并裁剪至 1000 字符以内。
     *
     * @param node 支持 Javadoc 的 AST 节点
     * @return 精简 Javadoc 摘要（无注释时返回 null）
     */
    private String extractJavadocSummary(Node node) {
        if (!(node instanceof NodeWithJavadoc<?> javadocNode)) {
            return null;
        }
        return javadocNode.getJavadoc()
                .map(doc -> doc.getDescription().toText().replaceAll("\\s+", " ").trim())
                .filter(s -> !s.isBlank())
                .map(s -> truncate(s, 1000))
                .orElse(null);
    }

    /**
     * 按最大长度安全截断字符串，防止超长内容写入数据库字段溢出。
     *
     * @param text   原始字符串
     * @param maxLen 最大允许字符数
     * @return 截断后的字符串（null 原样返回）
     */
    private String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen);
    }

    /**
     * Pass 1 与 Pass 2 之间传递的已落库方法符号与 AST 节点内部绑定结构。
     */
    private record ParsedMethodRef(
            /** 已落库回填主键的方法符号实体 */
            CodeSymbolNode node,
            /** 原始 JavaParser 方法声明 AST */
            MethodDeclaration astMethod,
            /** 所属类简单名 */
            String className,
            /** 所属类注解列表 */
            List<String> typeAnnotations,
            /** 所在文件按行切分后的源码数组 */
            String[] sourceLines,
            /** 方法形参个数（用于重载匹配） */
            int paramCount
    ) {
    }

    /**
     * AST 与调用图构建阶段的内部汇总统计。
     */
    private record AstIndexStats(
            /** 提取的 AST 符号总数 */
            int symbolCount,
            /** 构建的调用边总数 */
            int callEdgeCount,
            /** 主源码 Java 文件数 */
            int mainJavaFiles,
            /** 测试源码 Java 文件数 */
            int testJavaFiles,
            /** 顶层基础包列表 */
            List<String> basePackages,
            /** 入选向量化的核心代码切片列表 */
            List<VectorIndexStorage.CodeChunkPayload> coreChunks
    ) {
    }

    /**
     * Git 演进挖掘阶段的内部汇总统计。
     */
    private record EvolutionIndexStats(
            /** 扫描的有效非合并提交数 */
            int scannedCommits,
            /** 命中的缺陷修复提交数 */
            int bugfixCommits,
            /** 写入的有向共变记录数 */
            int cochangePairCount,
            /** 写入的文件演进热度记录数 */
            int evolutionFileCount,
            /** 提取的历史 Bugfix 经验载荷列表 */
            List<VectorIndexStorage.FixHistoryPayload> fixHistoryPayloads
    ) {
    }

    /**
     * 单个文件在提交历史扫描期间的可变演进累加器。
     */
    private static final class FileEvolutionAccumulator {
        /** 累计变更次数 */
        int commitCount;
        /** 累计 Bugfix 变更次数 */
        int bugfixCount;
        /** 最近一次修改的 Commit Hash */
        String lastCommitHash;
        /** 最近一次修改的提交说明 */
        String lastCommitMsg;
        /** 最近一次修改的时间 */
        LocalDateTime lastModifiedAt;
    }
}
