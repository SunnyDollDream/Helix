package com.sunnydoll.helix.tool;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;
import com.sunnydoll.helix.pojo.model.result.index.*;
import com.sunnydoll.helix.service.CodeRetrievalService;
import com.sunnydoll.helix.service.TaskEventBroadcaster;
import com.sunnydoll.helix.storage.GitRepoStorage;
import com.sunnydoll.helix.util.JsonUtils;
import com.sunnydoll.helix.util.WorkspacePathUtils;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * 按任务隔离的受限工具实现集合（分为只读检索演进工具集与代码修改 Git 工具集，供 {@link TaskToolFactory} 按角色最小授权装配）。
 * <p>所有文件读写均经 {@link WorkspacePathUtils#resolveSafePath(Path, String)} 校验防越权与防访问 {@code .git/**}；
 * {@code replace_code} 与 {@code create_file} 写入 {@code .java} 文件前强制执行 JavaParser 瞬时语法快检。</p>
 */
public final class TaskWorkspaceTools {

    /** 遍历任务工作区文件列表时忽略的目录集合 */
    private static final Set<String> IGNORED_DIRS = Set.of(".git", "target", "node_modules", ".idea", ".mvn", "build");
    /** 允许文本搜索的源码与配置文件扩展名集合 */
    private static final Set<String> SEARCHABLE_EXTENSIONS = Set.of(".java", ".xml", ".yml", ".yaml", ".properties", ".sql", ".md");
    /** 单次 read_file 允许读取的最大行窗口长度 */
    private static final int MAX_READ_WINDOW_LINES = 250;
    /** replace_code 行号轻微偏移自动搜索容差（±15 行） */
    private static final int ANCHOR_LINE_TOLERANCE = 15;

    private TaskWorkspaceTools() {
    }

    /**
     * 最小文件只读工具集（仅暴露 {@code list_files} / {@code read_file} / {@code search_code}，不含 AST、向量与 Git 演进检索，
     * 专供基准对比实验 {@code BASELINE_LLM} 使用）。
     */
    public static class MinimalFileReadTools {

        /** 当前任务隔离工作区根目录 */
        private final Path workspaceRoot;

        /**
         * 构造仅含基础文件读写/浏览能力的基线只读工具实例。
         *
         * @param workspaceRoot 任务工作区根目录
         */
        public MinimalFileReadTools(Path workspaceRoot) {
            this.workspaceRoot = workspaceRoot.toAbsolutePath().normalize();
        }

        /**
         * 列出任务工作区内指定子目录下的源码与配置文件路径清单。
         *
         * @param directory 可选相对子目录（留空表示根目录）
         * @return JSON 格式文件路径清单
         */
        @Tool(name = "list_files", description = "列出任务工作区内指定目录（留空为根目录）下的源码与配置文件相对路径清单")
        public String listFiles(
                @ToolParam(required = false, description = "相对子目录路径，留空表示仓库根目录") String directory) {
            return listFilesInternal(workspaceRoot, directory);
        }

        /**
         * 按 1-based 行号窗口读取任务工作区内的指定源码文件。
         *
         * @param path      文件相对路径
         * @param startLine 起始行号（默认 1）
         * @param endLine   结束行号（默认 startLine + 120）
         * @return JSON 格式带行号代码内容
         */
        @Tool(name = "read_file", description = "按行号区间读取任务工作区中的单个文件内容，返回带行号代码")
        public String readFile(
                @ToolParam(description = "文件相对路径") String path,
                @ToolParam(required = false, description = "起始行号（1-based，默认 1）") Integer startLine,
                @ToolParam(required = false, description = "结束行号（1-based，单次最多读取 250 行）") Integer endLine) {
            return readFileInternal(workspaceRoot, path, startLine, endLine);
        }

        /**
         * 在任务工作区源码中按关键字执行基础文本搜索。
         *
         * @param keyword 待检索关键字
         * @param maxHits 最大返回命中条数（默认 30）
         * @return JSON 格式命中行列表
         */
        @Tool(name = "search_code", description = "在任务工作区源码和配置文件中按关键字全文搜索")
        public String searchCode(
                @ToolParam(description = "待检索的关键字或代码片段") String keyword,
                @ToolParam(required = false, description = "最大命中条数（默认 30）") Integer maxHits) {
            return searchCodeInternal(workspaceRoot, keyword, maxHits);
        }
    }

    /**
     * 只读代码、四维多查询混合检索与 Git 演进溯源工具集（授权给诊断分析 Agent 与实现修复 Agent）。
     */
    public static class ReadOnlyWorkspaceTools {

        /** 当前任务关联的仓库 ID */
        private final Long repoId;
        /** 当前任务隔离工作区根目录 */
        private final Path workspaceRoot;
        /** 四维混合检索与演进上下文服务 */
        private final CodeRetrievalService codeRetrievalService;
        /** 当前任务执行上下文（用于查询改写 Token 记账） */
        private final AgentExecutionContext execContext;
        /** 混合检索通道开关（正常全开，评测消融时可按需裁剪） */
        private final RetrievalChannels retrievalChannels;

        /**
         * 构造任务专属只读工具实例。
         *
         * @param repoId               仓库 ID
         * @param workspaceRoot        任务工作区根目录
         * @param codeRetrievalService 四维混合检索服务
         * @param execContext          任务执行上下文
         * @param retrievalChannels    检索通道开关
         */
        public ReadOnlyWorkspaceTools(Long repoId,
                                      Path workspaceRoot,
                                      CodeRetrievalService codeRetrievalService,
                                      AgentExecutionContext execContext,
                                      RetrievalChannels retrievalChannels) {
            this.repoId = repoId;
            this.workspaceRoot = workspaceRoot.toAbsolutePath().normalize();
            this.codeRetrievalService = codeRetrievalService;
            this.execContext = execContext;
            this.retrievalChannels = retrievalChannels != null ? retrievalChannels : RetrievalChannels.allEnabled();
        }

        /**
         * 列出任务工作区内指定子目录（留空为根目录）下的源码与配置文件路径清单。
         *
         * @param directory 可选子目录相对路径（留空表示整个仓库）
         * @return JSON 格式文件路径清单
         */
        @Tool(name = "list_files", description = "列出任务工作区内指定目录（留空为根目录）下的源码与配置文件相对路径清单，自动排除 .git 与 target")
        public String listFiles(
                @ToolParam(required = false, description = "相对子目录路径，例如 src/main/java，留空表示仓库根目录") String directory) {
            return listFilesInternal(workspaceRoot, directory);
        }

        /**
         * 按 1-based 行号窗口读取任务工作区内的指定源码文件，并返回带行号前缀的文本内容。
         *
         * @param path      文件相对路径
         * @param startLine 起始行号（默认 1）
         * @param endLine   结束行号（默认 startLine + 120）
         * @return JSON 格式带行号代码窗口内容
         */
        @Tool(name = "read_file", description = "按行号区间读取任务工作区中的单个文件内容，返回带行号的代码以便精确引用或调用 replace_code")
        public String readFile(
                @ToolParam(description = "文件相对路径，例如 src/main/java/com/demo/OrderServiceImpl.java") String path,
                @ToolParam(required = false, description = "起始行号（1-based，默认 1）") Integer startLine,
                @ToolParam(required = false, description = "结束行号（1-based，单次最多读取 250 行）") Integer endLine) {
            return readFileInternal(workspaceRoot, path, startLine, endLine);
        }

        /**
         * 在任务工作区全部源码与配置文件中按关键字执行大小写不敏感全文搜索。
         *
         * @param keyword 待检索关键字或方法名片段
         * @param maxHits 最大返回命中行数（默认 30）
         * @return JSON 格式命中行列表
         */
        @Tool(name = "search_code", description = "在任务工作区源码和配置文件中按关键字全文搜索（大小写不敏感），返回命中的文件路径与行号")
        public String searchCode(
                @ToolParam(description = "待检索的关键字、类名或代码片段") String keyword,
                @ToolParam(required = false, description = "最大命中条数（默认 30，上限 60）") Integer maxHits) {
            return searchCodeInternal(workspaceRoot, keyword, maxHits);
        }

        /**
         * 检索匹配的 AST 符号节点及其 1 跳上下游调用关系（含 Spring 接口单实现派发边）。
         *
         * @param symbolQuery 类名或方法名关键字
         * @param limit       返回上限（默认 8）
         * @return JSON 格式符号与调用链列表
         */
        @Tool(name = "find_symbol_and_calls", description = "查询指定 Java 类名或方法名对应的 AST 符号位置及其 1 跳上下游调用链")
        public String findSymbolAndCalls(
                @ToolParam(description = "类名或方法名关键字，例如 redeemCoupon 或 OrderService") String symbolQuery,
                @ToolParam(required = false, description = "返回上限（默认 8）") Integer limit) {
            List<SymbolCallContextResult> results = codeRetrievalService.findSymbolAndCalls(
                    repoId, symbolQuery, limit != null ? limit : 8);
            return JsonUtils.toJsonSafe(results);
        }

        /**
         * 执行集成仓库自学习词表与 Code-HyDE 查询改写的四维多查询 RRF 混合检索。
         *
         * @param query 自然语言故障描述或技术查询问句
         * @param topK  返回候选数量上限（默认 8）
         * @return JSON 格式混合检索命中列表
         */
        @Tool(name = "hybrid_search", description = "执行融合仓库术语词表、Code-HyDE查询改写、AST调用图与Git共变热点的四维多查询 RRF 混合代码检索")
        public String hybridSearch(
                @ToolParam(description = "自然语言故障现象、Issue 描述或代码语义问句") String query,
                @ToolParam(required = false, description = "返回候选数量上限（默认 8，最大 20）") Integer topK) {
            List<HybridSearchHitResult> hits = codeRetrievalService.hybridSearch(
                    repoId, query, topK != null ? topK : 8, retrievalChannels, execContext);
            return JsonUtils.toJsonSafe(hits);
        }

        /**
         * 查询目标文件在 Git 提交历史中的高频共变关联文件及变更热度。
         *
         * @param path 文件相对路径
         * @param topK 返回上限（默认 8）
         * @return JSON 格式共变关联文件列表
         */
        @Tool(name = "get_git_cochange", description = "查询指定文件在 Git 历史中经常同步修改的高频共变文件列表及演进热度，防止漏改关联文件")
        public String getGitCochange(
                @ToolParam(description = "目标文件相对路径") String path,
                @ToolParam(required = false, description = "返回关联文件上限（默认 8）") Integer topK) {
            List<GitCochangeItemResult> items = codeRetrievalService.getGitCochange(
                    repoId, path, topK != null ? topK : 8);
            return JsonUtils.toJsonSafe(items);
        }

        /**
         * 回溯指定代码行区间的 Git Blame 最近引入提交、作者与提交说明。
         *
         * @param path      文件相对路径
         * @param startLine 起始行号
         * @param endLine   结束行号
         * @return JSON 格式 Blame 段落列表
         */
        @Tool(name = "get_git_blame_context", description = "执行 git blame 回溯可疑代码行区间的近期引入提交哈希、作者与提交说明，辅助定位回归缺陷")
        public String getGitBlameContext(
                @ToolParam(description = "目标文件相对路径") String path,
                @ToolParam(description = "起始行号（1-based）") Integer startLine,
                @ToolParam(description = "结束行号（1-based）") Integer endLine) {
            int from = startLine != null ? startLine : 1;
            int to = endLine != null ? endLine : from + 20;
            List<GitBlameLineResult> segments = codeRetrievalService.getGitBlameContext(repoId, path, from, to);
            return JsonUtils.toJsonSafe(segments);
        }

        /**
         * 从 Commit-as-Memory 记忆库检索本仓库历史上最相似的 Bugfix 提交说明与 Diff 范例。
         *
         * @param query 缺陷或修复场景描述
         * @param topK  返回范例数量上限（默认 3）
         * @return JSON 格式相似历史修复案例列表
         */
        @Tool(name = "search_similar_fix_commits", description = "检索本仓库历史上最相似的人工 Bugfix 修复 Commit 与 Diff 范例（Commit-as-Memory）")
        public String searchSimilarFixCommits(
                @ToolParam(description = "当前缺陷现象或待实现修复策略描述") String query,
                @ToolParam(required = false, description = "返回范例数量上限（默认 3）") Integer topK) {
            List<SimilarFixCommitResult> commits = codeRetrievalService.searchSimilarFixCommits(
                    repoId, query, topK != null ? topK : 3);
            return JsonUtils.toJsonSafe(commits);
        }
    }

    /**
     * 受限代码修改与工作区 Git 工具集（仅额外授权给实现与修复 Agent）。
     */
    public static class CoderWriteWorkspaceTools {

        /** 关联维护任务 ID（用于广播 DIFF_UPDATED 事件） */
        private final Long taskId;
        /** 任务隔离工作区根目录 */
        private final Path workspaceRoot;
        /** 物理 Git 存储层（用于计算 Diff 与单文件回滚） */
        private final GitRepoStorage gitRepoStorage;
        /** SSE 事件广播器 */
        private final TaskEventBroadcaster eventBroadcaster;

        /**
         * 构造任务专属写文件与 Git 工具实例。
         *
         * @param taskId           维护任务 ID
         * @param workspaceRoot    任务隔离工作区根目录
         * @param gitRepoStorage   Git 存储访问层
         * @param eventBroadcaster SSE 事件广播器
         */
        public CoderWriteWorkspaceTools(Long taskId,
                                        Path workspaceRoot,
                                        GitRepoStorage gitRepoStorage,
                                        TaskEventBroadcaster eventBroadcaster) {
            this.taskId = taskId;
            this.workspaceRoot = workspaceRoot.toAbsolutePath().normalize();
            this.gitRepoStorage = gitRepoStorage;
            this.eventBroadcaster = eventBroadcaster;
        }

        /**
         * 基于原代码片段锚点精准替换目标文件内容（支持 ±15 行容错偏移与全文件唯一锚点匹配），
         * 若为 {@code .java} 文件则在落盘前强制执行 JavaParser 瞬时语法快检，语法异常时拒绝落盘并返回具体报错行号。
         *
         * @param path               目标文件相对路径
         * @param startLine          参考起始行号（1-based）
         * @param endLine            参考结束行号（1-based）
         * @param expectedOldSnippet 期望被替换的原始代码片段（锚点）
         * @param newContent         替换后的新代码片段
         * @return JSON 格式替换结果或详细语法/锚点错误信息
         */
        @Tool(name = "replace_code", description = "基于 expectedOldSnippet 锚点精准替换已有文件代码段（支持±15行容错），写入 .java 前自动执行 JavaParser 语法快检")
        public String replaceCode(
                @ToolParam(description = "目标文件相对路径") String path,
                @ToolParam(description = "参考起始行号（1-based）") Integer startLine,
                @ToolParam(description = "参考结束行号（1-based）") Integer endLine,
                @ToolParam(description = "待替换的原始代码片段全文（用于锚点校验）") String expectedOldSnippet,
                @ToolParam(description = "替换后的新代码片段") String newContent) {
            Path target = WorkspacePathUtils.resolveSafePath(workspaceRoot, path);
            if (!Files.isRegularFile(target)) {
                return JsonUtils.toJsonSafe(Map.of("success", false, "error", "目标文件不存在: " + path));
            }
            if (expectedOldSnippet == null || expectedOldSnippet.isEmpty()) {
                return JsonUtils.toJsonSafe(Map.of("success", false, "error", "expectedOldSnippet 不能为空"));
            }
            try {
                String original = Files.readString(target, StandardCharsets.UTF_8);
                // 统一按 LF 规范化后再匹配，消除 Windows CRLF 与模型输出 LF 换行符不一致导致的误判
                String lineEnding = original.contains("\r\n") ? "\r\n" : "\n";
                String normOriginal = original.replace("\r\n", "\n");
                String normExpected = expectedOldSnippet.replace("\r\n", "\n");
                String normNew = (newContent != null ? newContent : "").replace("\r\n", "\n");

                String updatedNorm = applyAnchoredReplacement(
                        normOriginal,
                        startLine != null ? startLine : 1,
                        endLine != null ? endLine : 1,
                        normExpected,
                        normNew);
                if (updatedNorm == null) {
                    return JsonUtils.toJsonSafe(Map.of(
                            "success", false,
                            "error", "未在指定行号及 ±15 行窗口内唯一定位到 expectedOldSnippet（可能不存在或存在多处重复命中），请先 read_file 扩大上下文锚点"));
                }

                // 写入 .java 文件前在内存中执行 JavaParser 瞬时语法快检，提前拦截括号/分号/冲突标记语法错误
                if (path.endsWith(".java")) {
                    String syntaxError = validateJavaSyntax(updatedNorm);
                    if (syntaxError != null) {
                        return JsonUtils.toJsonSafe(Map.of(
                                "success", false,
                                "syntaxCheckPassed", false,
                                "error", "JavaParser 瞬时语法快检失败（未写入磁盘），请根据报错行号修正后重试: " + syntaxError));
                    }
                }

                String finalContent = "\r\n".equals(lineEnding) ? updatedNorm.replace("\n", "\r\n") : updatedNorm;
                Files.writeString(target, finalContent, StandardCharsets.UTF_8);
                notifyDiffUpdated(path);
                return JsonUtils.toJsonSafe(Map.of(
                        "success", true,
                        "syntaxCheckPassed", true,
                        "path", workspaceRoot.relativize(target).toString().replace('\\', '/'),
                        "message", "代码替换成功并通过语法快检"));
            } catch (IOException ex) {
                return JsonUtils.toJsonSafe(Map.of("success", false, "error", "读写文件失败: " + ex.getMessage()));
            }
        }

        /**
         * 在任务隔离工作区内新建文件（如新增单元测试类），对 {@code .java} 文件同样执行写前 JavaParser 语法快检。
         *
         * @param path    新文件相对路径
         * @param content 文件完整 UTF-8 内容
         * @return JSON 格式创建结果
         */
        @Tool(name = "create_file", description = "在任务工作区内创建新文件（例如新增单元测试），写入 .java 前自动执行 JavaParser 语法快检")
        public String createFile(
                @ToolParam(description = "新文件相对路径，例如 src/test/java/com/demo/CouponServiceTest.java") String path,
                @ToolParam(description = "文件完整 UTF-8 源码内容") String content) {
            Path target = WorkspacePathUtils.resolveSafePath(workspaceRoot, path);
            String safeContent = content != null ? content : "";
            if (path.endsWith(".java")) {
                String syntaxError = validateJavaSyntax(safeContent);
                if (syntaxError != null) {
                    return JsonUtils.toJsonSafe(Map.of(
                            "success", false,
                            "syntaxCheckPassed", false,
                            "error", "JavaParser 瞬时语法快检失败（未创建文件）: " + syntaxError));
                }
            }
            try {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.writeString(target, safeContent, StandardCharsets.UTF_8);
                notifyDiffUpdated(path);
                return JsonUtils.toJsonSafe(Map.of(
                        "success", true,
                        "syntaxCheckPassed", true,
                        "path", workspaceRoot.relativize(target).toString().replace('\\', '/'),
                        "message", "文件创建成功"));
            } catch (IOException ex) {
                return JsonUtils.toJsonSafe(Map.of("success", false, "error", "创建文件失败: " + ex.getMessage()));
            }
        }

        /**
         * 获取当前任务工作区相对于基线 HEAD 的完整 Unified Git Diff 及变更文件清单。
         *
         * @return JSON 格式 Diff 与变更文件列表
         */
        @Tool(name = "get_git_diff", description = "查看当前任务隔离工作区相对于基线分支的完整 Unified Git Diff 与变更文件列表")
        public String getGitDiff() {
            String diff = gitRepoStorage.computeWorkingDiff(workspaceRoot);
            List<String> files = gitRepoStorage.listChangedFiles(workspaceRoot);
            return JsonUtils.toJsonSafe(Map.of(
                    "changedFiles", files,
                    "diff", diff
            ));
        }

        /**
         * 将单个文件回滚至基线 HEAD 版本（或删除未跟踪的新增文件）。
         *
         * @param path 待回滚文件相对路径
         * @return JSON 格式回滚结果
         */
        @Tool(name = "revert_file", description = "将指定文件回滚至任务基线 HEAD 版本（若为新建未跟踪文件则删除）")
        public String revertFile(@ToolParam(description = "待回滚文件的相对路径") String path) {
            String msg = gitRepoStorage.revertFileInWorkspace(workspaceRoot, path);
            notifyDiffUpdated(path);
            return JsonUtils.toJsonSafe(Map.of("success", true, "message", msg));
        }

        /**
         * 广播工作区代码 Diff 变更 SSE 事件供前端 Monaco Diff 视图实时刷新。
         *
         * @param changedPath 发生变更的文件路径
         */
        private void notifyDiffUpdated(String changedPath) {
            if (taskId != null && eventBroadcaster != null) {
                eventBroadcaster.publish(taskId, "DIFF_UPDATED", Map.of(
                        "taskId", taskId,
                        "changedFile", changedPath,
                        "changedFiles", gitRepoStorage.listChangedFiles(workspaceRoot)
                ));
            }
        }
    }

    /**
     * 在内存中执行带行号窗口优先与 ±15 行 / 全文件唯一匹配回退的锚点代码替换。
     *
     * @param normOriginal LF 规范化后的原始文件全文
     * @param startLine    参考起始行号（1-based）
     * @param endLine      参考结束行号（1-based）
     * @param normExpected LF 规范化后的原片段锚点
     * @param normNew      LF 规范化后的新片段
     * @return 替换后的新文件全文；未匹配或存在多处歧义时返回 null
     */
    static String applyAnchoredReplacement(String normOriginal,
                                           int startLine,
                                           int endLine,
                                           String normExpected,
                                           String normNew) {
        // 收集全文中所有出现 normExpected 的字符起止偏移位置
        List<Integer> occurrences = findAllOccurrences(normOriginal, normExpected);
        if (occurrences.isEmpty()) {
            return null;
        }
        if (occurrences.size() == 1) {
            int idx = occurrences.getFirst();
            return normOriginal.substring(0, idx) + normNew + normOriginal.substring(idx + normExpected.length());
        }

        // 多处命中时优先寻找落在 [startLine - 15, endLine + 15] 容错窗口内的唯一匹配
        int safeStart = Math.max(1, startLine);
        int safeEnd = Math.max(safeStart, endLine);
        int winStart = Math.max(1, safeStart - ANCHOR_LINE_TOLERANCE);
        int winEnd = safeEnd + ANCHOR_LINE_TOLERANCE;
        List<Integer> inWindow = new ArrayList<>();
        for (int idx : occurrences) {
            int matchLine = countLinesUpTo(normOriginal, idx);
            if (matchLine >= winStart && matchLine <= winEnd) {
                inWindow.add(idx);
            }
        }
        if (inWindow.size() == 1) {
            int idx = inWindow.getFirst();
            return normOriginal.substring(0, idx) + normNew + normOriginal.substring(idx + normExpected.length());
        }
        // 若窗口内仍有多处命中，尝试精确命中 startLine 所在行
        List<Integer> exactLine = new ArrayList<>();
        for (int idx : inWindow) {
            if (countLinesUpTo(normOriginal, idx) == safeStart) {
                exactLine.add(idx);
            }
        }
        if (exactLine.size() == 1) {
            int idx = exactLine.getFirst();
            return normOriginal.substring(0, idx) + normNew + normOriginal.substring(idx + normExpected.length());
        }
        return null;
    }

    /**
     * 使用独立 JavaParser（JAVA_21 级别）对内存中的 Java 源码执行瞬时语法校验。
     *
     * @param javaContent 待校验 Java 源码全文
     * @return 语法合法返回 null；存在语法错误时返回带行号的错误描述
     */
    public static String validateJavaSyntax(String javaContent) {
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
        ParseResult<CompilationUnit> parsed = parser.parse(javaContent);
        if (parsed.isSuccessful() && parsed.getResult().isPresent()) {
            return null;
        }
        StringBuilder err = new StringBuilder();
        parsed.getProblems().stream().limit(5).forEach(problem -> {
            if (!err.isEmpty()) {
                err.append("; ");
            }
            err.append(problem.getVerboseMessage());
        });
        return err.isEmpty() ? "未知 Java 语法解析错误" : err.toString();
    }

    /**
     * 查找子串在目标字符串中所有非重叠出现的起始下标。
     *
     * @param haystack 原文
     * @param needle   待查子串
     * @return 全部起始下标列表
     */
    private static List<Integer> findAllOccurrences(String haystack, String needle) {
        List<Integer> positions = new ArrayList<>();
        int from = 0;
        while (true) {
            int idx = haystack.indexOf(needle, from);
            if (idx < 0) {
                break;
            }
            positions.add(idx);
            from = idx + 1;
        }
        return positions;
    }

    /**
     * 统计 LF 规范化文本中指定字符偏移量对应的 1-based 行号。
     *
     * @param text   LF 规范化全文
     * @param offset 字符偏移量
     * @return 1-based 行号
     */
    private static int countLinesUpTo(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * 判断相对路径是否命中忽略目录。
     *
     * @param normalizedRel 统一正斜杠相对路径
     * @return true 表示应忽略
     */
    private static boolean isIgnored(String normalizedRel) {
        for (String seg : normalizedRel.split("/")) {
            if (IGNORED_DIRS.contains(seg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 共享实现：列出任务工作区指定子目录下的非忽略文件路径清单。
     *
     * @param workspaceRoot 任务工作区根目录
     * @param directory     可选相对子目录
     * @return JSON 格式文件清单
     */
    private static String listFilesInternal(Path workspaceRoot, String directory) {
        Path base = (directory == null || directory.isBlank())
                ? workspaceRoot
                : WorkspacePathUtils.resolveSafePath(workspaceRoot, directory);
        if (!Files.exists(base)) {
            return JsonUtils.toJsonSafe(Map.of("error", "目录不存在: " + directory));
        }
        // 扫描到的有效工作区相对路径列表
        List<String> paths = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base)) {
            stream.filter(Files::isRegularFile)
                    .map(p -> workspaceRoot.relativize(p).toString().replace('\\', '/'))
                    .filter(p -> !isIgnored(p))
                    .sorted()
                    .limit(200)
                    .forEach(paths::add);
        } catch (IOException ex) {
            return JsonUtils.toJsonSafe(Map.of("error", "列出文件失败: " + ex.getMessage()));
        }
        return JsonUtils.toJsonSafe(Map.of("count", paths.size(), "files", paths));
    }

    /**
     * 共享实现：按 1-based 行号窗口安全读取任务工作区文件并附带行号前缀。
     *
     * @param workspaceRoot 任务工作区根目录
     * @param path          相对文件路径
     * @param startLine     可选起始行号
     * @param endLine       可选结束行号
     * @return JSON 格式代码窗口文本
     */
    private static String readFileInternal(Path workspaceRoot, String path, Integer startLine, Integer endLine) {
        Path target = WorkspacePathUtils.resolveSafePath(workspaceRoot, path);
        if (!Files.isRegularFile(target)) {
            return JsonUtils.toJsonSafe(Map.of("error", "文件不存在: " + path));
        }
        try {
            List<String> allLines = Files.readAllLines(target, StandardCharsets.UTF_8);
            int total = allLines.size();
            if (total == 0) {
                return JsonUtils.toJsonSafe(Map.of("path", path, "totalLines", 0, "content", ""));
            }
            int from = Math.max(1, startLine != null ? startLine : 1);
            int defaultEnd = Math.min(total, from + 120);
            int to = Math.min(total, endLine != null ? Math.max(from, endLine) : defaultEnd);
            if (to - from + 1 > MAX_READ_WINDOW_LINES) {
                to = from + MAX_READ_WINDOW_LINES - 1;
            }
            StringBuilder sb = new StringBuilder();
            for (int lineNo = from; lineNo <= to; lineNo++) {
                sb.append(lineNo).append(": ").append(allLines.get(lineNo - 1)).append('\n');
            }
            return JsonUtils.toJsonSafe(Map.of(
                    "path", workspaceRoot.relativize(target).toString().replace('\\', '/'),
                    "totalLines", total,
                    "startLine", from,
                    "endLine", to,
                    "content", sb.toString()
            ));
        } catch (IOException ex) {
            return JsonUtils.toJsonSafe(Map.of("error", "读取文件失败: " + ex.getMessage()));
        }
    }

    /**
     * 共享实现：在任务工作区全部可检索源码中执行大小写不敏感关键字搜索。
     *
     * @param workspaceRoot 任务工作区根目录
     * @param keyword       检索关键字
     * @param maxHits       最大命中行数
     * @return JSON 格式命中行列表
     */
    private static String searchCodeInternal(Path workspaceRoot, String keyword, Integer maxHits) {
        if (keyword == null || keyword.isBlank()) {
            return JsonUtils.toJsonSafe(Map.of("hits", List.of()));
        }
        String needle = keyword.trim().toLowerCase(Locale.ROOT);
        int limit = Math.min(Math.max(maxHits != null ? maxHits : 30, 1), 60);
        // 收集到的关键字命中行记录列表
        List<Map<String, Object>> hits = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(workspaceRoot)) {
            List<Path> files = stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String rel = workspaceRoot.relativize(p).toString().replace('\\', '/');
                        return !isIgnored(rel) && isSearchable(p);
                    })
                    .sorted()
                    .toList();
            for (Path file : files) {
                if (hits.size() >= limit) {
                    break;
                }
                String rel = workspaceRoot.relativize(file).toString().replace('\\', '/');
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (lines.get(i).toLowerCase(Locale.ROOT).contains(needle)) {
                        hits.add(Map.of(
                                "filePath", rel,
                                "lineNumber", i + 1,
                                "line", lines.get(i).trim()
                        ));
                        if (hits.size() >= limit) {
                            break;
                        }
                    }
                }
            }
        } catch (IOException ex) {
            return JsonUtils.toJsonSafe(Map.of("error", "搜索代码失败: " + ex.getMessage()));
        }
        return JsonUtils.toJsonSafe(Map.of("count", hits.size(), "hits", hits));
    }

    /**
     * 判断文件扩展名是否支持文本检索。
     *
     * @param file 文件路径
     * @return 是否可检索
     */
    private static boolean isSearchable(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : SEARCHABLE_EXTENSIONS) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }
}
