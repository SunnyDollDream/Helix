package com.sunnydoll.helix.storage;

import com.sunnydoll.helix.annotation.RepoLock;
import com.sunnydoll.helix.annotation.RepoLock.LockType;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.model.result.index.GitBlameLineResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.util.WorkspacePathUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.DiffCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeCommand;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.api.PullCommand;
import org.eclipse.jgit.api.PushCommand;
import org.eclipse.jgit.api.ResetCommand;
import org.eclipse.jgit.blame.BlameResult;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.treewalk.AbstractTreeIterator;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.springframework.stereotype.Repository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 本地 Git 仓库物理存储访问层（对标 MyBatis Mapper，专门封装磁盘镜像目录与 JGit 原子操作）。
 * 所有读写方法均通过 {@link RepoLock} 声明式施加按 repoId 分段的最小临界区读写锁，确保 Service 层零锁侵入。
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class GitRepoStorage {

    /** 遍历目录树、源码快照与文件计数时忽略的元数据与构建产物目录集合 */
    private static final Set<String> IGNORED_DIRS = Set.of(".git", "target", "node_modules", ".idea", ".mvn", "build");
    /** 允许参与仓库全文关键字检索的源码与配置文件扩展名白名单 */
    private static final Set<String> SEARCHABLE_EXTENSIONS = Set.of(".java", ".xml", ".yml", ".yaml", ".properties", ".sql");
    /** 单文件只读预览与 AST 快照读取的体积上限（1MB） */
    private static final long MAX_READ_FILE_BYTES = 1024L * 1024L;
    /** 参与全文行级文本检索的单文件体积上限（512KB） */
    private static final long MAX_SEARCH_FILE_BYTES = 512L * 1024L;
    /** 演进挖掘时过滤大规模格式化/批量迁移提交的文件数阈值 */
    private static final int MAX_BULK_COMMIT_FILES = 30;
    /** 提取历史 Bugfix 精简 Unified Diff 的最大变更文件数上限 */
    private static final int MAX_BUGFIX_DIFF_FILES = 6;
    /** 单条历史 Bugfix 提交 Unified Diff 摘要截断字符上限 */
    private static final int MAX_BUGFIX_DIFF_CHARS = 1500;
    /** 单次 Git Blame 查询允许返回的最大代码行窗口长度 */
    private static final int MAX_BLAME_WINDOW_LINES = 200;
    /** 构建冲突消解双边意图时最多提取的上游基线领先提交条数 */
    private static final int MAX_UPSTREAM_INTENT_COMMITS = 15;
    /** 构建冲突消解上游提交上下文时的 Diff 摘要字符上限 */
    private static final int MAX_UPSTREAM_DIFF_CHARS = 2500;
    /** Helix 自动化提交与合并使用的默认 Git 作者名称 */
    private static final String HELIX_GIT_AUTHOR_NAME = "Helix Agent";
    /** Helix 自动化提交与合并使用的默认 Git 作者邮箱 */
    private static final String HELIX_GIT_AUTHOR_EMAIL = "agent@helix.local";
    /** 从 pom.xml 中提取 Java 编译版本号的正则表达式 */
    private static final Pattern JDK_VERSION_PATTERN = Pattern.compile(
            "<(?:java\\.version|maven\\.compiler\\.release|maven\\.compiler\\.source)>\\s*([^<\\s]+)\\s*</");

    private final HelixProperties properties;

    /**
     * 仓库基础静态探测结果（HEAD Commit、JDK 版本与有效源码文件数）。
     *
     * @param localBasePath  本地基础镜像目录绝对路径
     * @param headCommitHash 当前 HEAD 提交 SHA-1 哈希
     * @param jdkVersion     从 pom.xml 自动探测的目标 JDK 版本
     * @param fileCount      过滤忽略目录后的有效文件总数
     */
    public record RepoMirrorMetadata(
            /** 本地基础镜像目录绝对路径 */
            String localBasePath,
            /** 当前 HEAD 提交 SHA-1 哈希 */
            String headCommitHash,
            /** 从 pom.xml 自动探测的目标 JDK 版本 */
            String jdkVersion,
            /** 过滤忽略目录后的有效文件总数 */
            int fileCount
    ) {
    }

    /**
     * 内存快照中的单个 Java 源码文件。
     *
     * @param relativePath 仓库内规范化相对路径（统一正斜杠）
     * @param content      文件 UTF-8 源码内容
     */
    public record JavaSourceFile(
            /** 仓库内规范化相对路径（统一正斜杠） */
            String relativePath,
            /** 文件 UTF-8 源码内容 */
            String content
    ) {
    }

    /**
     * 在读锁保护下一次性采样的仓库源码内存快照，供后续 AST 解析在锁外无阻塞运行。
     *
     * @param headCommitHash 当前基线 HEAD 提交 SHA-1 哈希
     * @param pomXmlContent  根目录 pom.xml 原文内容
     * @param totalFileCount 过滤忽略目录后的全部常规文件总数
     * @param javaFiles      所有非忽略目录内的 Java 源码文件快照列表
     */
    public record RepoSourceSnapshot(
            /** 当前基线 HEAD 提交 SHA-1 哈希 */
            String headCommitHash,
            /** 根目录 pom.xml 原文内容 */
            String pomXmlContent,
            /** 过滤忽略目录后的全部常规文件总数 */
            int totalFileCount,
            /** 所有非忽略目录内的 Java 源码文件快照列表 */
            List<JavaSourceFile> javaFiles
    ) {
    }

    /**
     * 单次提交的 Diff 结构统计特征（供上层在不依赖提交信息规范时做缺陷修复结构启发式判定与注释降噪过滤）。
     *
     * @param parentCount           父提交数量（0 表示初始根提交，1 表示常规单亲提交）
     * @param modifiedMainJavaFiles 修改（MODIFY）已有主源码（非 src/test）Java 文件的数量
     * @param addedMainJavaFiles    新增（ADD）主源码（非 src/test）Java 文件的数量
     * @param touchedTestJavaFiles  新增或修改测试目录（src/test）Java 文件的数量
     * @param addedLines            Unified Diff 中新增总行数（不含 +++ 头）
     * @param deletedLines          Unified Diff 中删除总行数（不含 --- 头）
     * @param effectiveCodeLines    Unified Diff 中排除空行与纯注释行后的有效代码变更总行数
     */
    public record CommitDiffStats(
            /** 父提交数量（0 表示初始根提交，1 表示常规单亲提交） */
            int parentCount,
            /** 修改（MODIFY）已有主源码（非 src/test）Java 文件的数量 */
            int modifiedMainJavaFiles,
            /** 新增（ADD）主源码（非 src/test）Java 文件的数量 */
            int addedMainJavaFiles,
            /** 新增或修改测试目录（src/test）Java 文件的数量 */
            int touchedTestJavaFiles,
            /** Unified Diff 中新增总行数（不含 +++ 头） */
            int addedLines,
            /** Unified Diff 中删除总行数（不含 --- 头） */
            int deletedLines,
            /** Unified Diff 中排除空行与纯注释行后的有效代码变更总行数 */
            int effectiveCodeLines
    ) {
    }

    /**
     * JGit 历史扫描提取的单条有效非合并提交记录。
     *
     * @param commitHash         提交完整 SHA-1 哈希
     * @param author             提交作者名称
     * @param committedAt        提交本地时间
     * @param shortMessage       首行简短提交信息
     * @param fullMessage        完整提交说明
     * @param changedFiles       本次提交涉及的规范化变更文件路径列表
     * @param unifiedDiffSummary 文件数不超限时的精简 Unified Diff（超限时为 null）
     * @param diffStats          本次提交的 Diff 结构统计特征
     */
    public record CommitHistoryEntry(
            /** 提交完整 SHA-1 哈希 */
            String commitHash,
            /** 提交作者名称 */
            String author,
            /** 提交本地时间 */
            LocalDateTime committedAt,
            /** 首行简短提交信息 */
            String shortMessage,
            /** 完整提交说明 */
            String fullMessage,
            /** 本次提交涉及的规范化变更文件路径列表 */
            List<String> changedFiles,
            /** 文件数不超限时的精简 Unified Diff（超限时为 null） */
            String unifiedDiffSummary,
            /** 本次提交的 Diff 结构统计特征 */
            CommitDiffStats diffStats
    ) {
    }

    /**
     * 仓库文本关键字行级检索命中项。
     *
     * @param filePath    命中文件的仓库内相对路径
     * @param lineNumber  命中行号（1-based）
     * @param lineContent 裁剪后的命中行文本内容
     */
    public record TextSearchMatch(
            /** 命中文件的仓库内相对路径 */
            String filePath,
            /** 命中行号（1-based） */
            int lineNumber,
            /** 裁剪后的命中行文本内容 */
            String lineContent
    ) {
    }

    /**
     * 推送前基线合并预检执行结果。
     *
     * @param outcomeType       预检分类（{@code CLEAN} / {@code MERGED_CLEANLY} / {@code CONFLICT}）
     * @param baseAdvanced      远端基线分支是否相对当前任务分支产生了新提交
     * @param latestBaseCommit  最新远端基线提交 SHA-1 哈希
     * @param currentHeadCommit 预检后任务分支当前 HEAD 提交 SHA-1 哈希
     * @param conflictFiles     存在代码冲突的相对路径列表（无冲突时为空列表）
     */
    public record BaselineMergeOutcome(
            /** 预检分类（CLEAN / MERGED_CLEANLY / CONFLICT） */
            String outcomeType,
            /** 远端基线分支是否相对当前任务分支产生了新提交 */
            boolean baseAdvanced,
            /** 最新远端基线提交 SHA-1 哈希 */
            String latestBaseCommit,
            /** 预检后任务分支当前 HEAD 提交 SHA-1 哈希 */
            String currentHeadCommit,
            /** 存在代码冲突的相对路径列表 */
            List<String> conflictFiles
    ) {
    }

    /**
     * 智能冲突消解（{@code CONFLICT_RESOLVE}）独立子任务工作区初始化结果。
     *
     * @param workspaceDir           新创建的子任务隔离工作区根目录
     * @param latestBaseCommit       最新远端基线提交 SHA-1 哈希
     * @param sourceHeadCommit       源任务分支最新提交 SHA-1 哈希
     * @param conflictFiles          保留冲突标记的冲突文件相对路径列表
     * @param upstreamCommitsContext 远端基线领先提交的双边意图摘要文本
     */
    public record ConflictWorkspaceInitResult(
            /** 新创建的子任务隔离工作区根目录 */
            Path workspaceDir,
            /** 最新远端基线提交 SHA-1 哈希 */
            String latestBaseCommit,
            /** 源任务分支最新提交 SHA-1 哈希 */
            String sourceHeadCommit,
            /** 保留冲突标记的冲突文件相对路径列表 */
            List<String> conflictFiles,
            /** 远端基线领先提交的双边意图摘要文本 */
            String upstreamCommitsContext
    ) {
    }

    /**
     * 计算指定仓库在工作区中的本地基础镜像目录路径。
     *
     * @param repoId 仓库 ID
     * @return 规范化后的基础镜像目录路径
     */
    public Path resolveMirrorPath(Long repoId) {
        return Path.of(properties.getWorkspace().getWorkspacesDir())
                .toAbsolutePath().normalize()
                .resolve("repos")
                .resolve("repo-" + repoId);
    }

    /**
     * 写锁保护：复制内置演示靶场源码至基础镜像目录，通过 JGit 初始化包含多条历史提交的本地仓库并探测元数据。
     *
     * @param repoId 仓库 ID
     * @param branch 初始分支名
     * @return 镜像目录基础元数据
     */
    @RepoLock(LockType.WRITE)
    public RepoMirrorMetadata initLocalDemoMirror(Long repoId, String branch) {
        Path demoSource = Path.of(properties.getWorkspace().getDemoRepoDir()).toAbsolutePath().normalize();
        if (!Files.exists(demoSource.resolve("pom.xml"))) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "未找到内置演示靶场目录: " + demoSource);
        }
        Path targetDir = resolveMirrorPath(repoId);
        try {
            deleteDirectoryQuietly(targetDir);
            Files.createDirectories(targetDir);
            copyDirectory(demoSource, targetDir);

            try (Git git = Git.init().setDirectory(targetDir.toFile()).setInitialBranch(branch).call()) {
                // 刻意拆分 3 次历史提交与 2 名虚拟开发者，使内置演示靶场天生具备可演示的 Git 演化与共变历史
                PersonIdent devAlice = new PersonIdent("Alice", "alice@helix.local");
                PersonIdent devBob = new PersonIdent("Bob", "bob@helix.local");

                // Commit 1: 初始化项目结构与实体模型
                git.add().addFilepattern("pom.xml")
                        .addFilepattern(".demo-issues.json")
                        .addFilepattern("src/main/java/com/demo/mall/exception")
                        .addFilepattern("src/main/java/com/demo/mall/model")
                        .addFilepattern("src/main/java/com/demo/mall/repository")
                        .call();
                git.commit().setAuthor(devAlice).setCommitter(devAlice)
                        .setMessage("chore: init demo-mall-app project and core domain models").call();

                // Commit 2: 历史缺陷修复提交（供 Commit-as-Memory 与 Blame 演示）
                git.add().addFilepattern("src/main/java/com/demo/mall/service/UserService.java")
                        .addFilepattern("src/main/java/com/demo/mall/service/impl/UserServiceImpl.java")
                        .addFilepattern("src/test/java/com/demo/mall/service/UserServiceTest.java")
                        .call();
                git.commit().setAuthor(devBob).setCommitter(devBob)
                        .setMessage("fix(user): validate blank username with BusinessException(400)").call();

                // Commit 3: 订单与优惠券共变提交
                git.add().addFilepattern("src/main/java/com/demo/mall/service/CouponService.java")
                        .addFilepattern("src/main/java/com/demo/mall/service/impl/CouponServiceImpl.java")
                        .addFilepattern("src/main/java/com/demo/mall/service/OrderService.java")
                        .addFilepattern("src/main/java/com/demo/mall/service/impl/OrderServiceImpl.java")
                        .addFilepattern("src/main/java/com/demo/mall/controller/OrderController.java")
                        .addFilepattern("src/test/java/com/demo/mall/service/OrderServiceTest.java")
                        .call();
                git.commit().setAuthor(devAlice).setCommitter(devAlice)
                        .setMessage("feat(order): support coupon discount checkout and order detail query").call();
            }
            return inspectMirrorInternal(targetDir);
        } catch (HelixBaseException ex) {
            deleteDirectoryQuietly(targetDir);
            throw ex;
        } catch (Exception ex) {
            deleteDirectoryQuietly(targetDir);
            throw new HelixBaseException(ResultEnum.FAILURE, "初始化本地靶场仓库失败: " + ex.getMessage());
        }
    }

    /**
     * 写锁保护：从远程 Git 地址克隆仓库至本地基础镜像目录，校验 pom.xml 并探测元数据。
     *
     * @param repoId   仓库 ID
     * @param cloneUrl 标准 HTTPS 克隆地址
     * @param branch   目标分支
     * @param pat      可选访问令牌（私有库使用）
     * @return 镜像目录基础元数据
     */
    @RepoLock(LockType.WRITE)
    public RepoMirrorMetadata cloneRemoteMirror(Long repoId, String cloneUrl, String branch, String pat) {
        Path targetDir = resolveMirrorPath(repoId);
        try {
            deleteDirectoryQuietly(targetDir);
            Files.createDirectories(targetDir.getParent());
            CloneCommand cmd = Git.cloneRepository()
                    .setURI(cloneUrl)
                    .setDirectory(targetDir.toFile())
                    .setBranch(branch);
            if (pat != null && !pat.isBlank()) {
                cmd.setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", pat));
            }
            try (Git ignored = cmd.call()) {
                log.info("Cloned remote repo {} (branch={}) to {}", cloneUrl, branch, targetDir);
            }
            return inspectMirrorInternal(targetDir);
        } catch (HelixBaseException ex) {
            deleteDirectoryQuietly(targetDir);
            throw ex;
        } catch (Exception ex) {
            deleteDirectoryQuietly(targetDir);
            throw new HelixBaseException(ResultEnum.FAILURE, "克隆远程仓库失败: " + ex.getMessage());
        }
    }

    /**
     * 写锁保护：删除本地基础镜像目录（退出且无其他等待线程后锁条目由切面自动回收）。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录路径
     */
    @RepoLock(LockType.WRITE)
    public void deleteMirror(Long repoId, Path mirrorDir) {
        deleteDirectoryQuietly(mirrorDir);
    }

    /**
     * 读锁保护：递归扫描并返回过滤无效目录（.git、target 等）后的仓库文件树。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录路径
     * @return 目录子节点列表
     */
    @RepoLock(LockType.READ)
    public List<FileTreeNodeResult> listFileTree(Long repoId, Path mirrorDir) {
        return buildTree(mirrorDir, mirrorDir);
    }

    /**
     * 读锁保护：经路径安全护栏校验后读取指定相对路径文件的 UTF-8 内容与总行数。
     *
     * @param repoId       仓库 ID
     * @param mirrorDir    本地镜像目录路径
     * @param relativePath 相对文件路径
     * @return 文件内容与行数结果
     */
    @RepoLock(LockType.READ)
    public FileContentResult readFile(Long repoId, Path mirrorDir, String relativePath) {
        Path target = WorkspacePathUtils.resolveSafePath(mirrorDir, relativePath);
        if (!Files.exists(target) || Files.isDirectory(target)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "文件不存在: " + relativePath);
        }
        try {
            if (Files.size(target) > MAX_READ_FILE_BYTES) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "文件体积超过 1MB 只读预览上限");
            }
            String content = Files.readString(target, StandardCharsets.UTF_8);
            // 使用 \\R 同时兼容 LF 与 CRLF，limit=-1 保留末尾空行以准确反映编辑器总行数
            int lines = content.isEmpty() ? 0 : content.split("\\R", -1).length;
            String normalizedRel = mirrorDir.toAbsolutePath().normalize().relativize(target).toString().replace('\\', '/');
            return new FileContentResult(normalizedRel, content, lines);
        } catch (IOException ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "读取文件失败: " + ex.getMessage());
        }
    }

    /**
     * 写锁保护：对远端镜像仓库执行 {@code git pull} 同步最新基线提交；离线本地演示仓库无 origin 时直接返回当前 HEAD。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录路径
     * @param branch    目标基线分支名
     * @param pat       可选访问令牌（私有库使用）
     * @return 同步后的最新 HEAD Commit SHA-1 哈希
     */
    @RepoLock(LockType.WRITE)
    public String syncRemoteMirror(Long repoId, Path mirrorDir, String branch, String pat) {
        try (Git git = Git.open(mirrorDir.toFile())) {
            String remoteUrl = git.getRepository().getConfig().getString("remote", "origin", "url");
            if (remoteUrl == null || remoteUrl.isBlank()) {
                return readHeadCommitHash(mirrorDir);
            }
            PullCommand pull = git.pull()
                    .setRemote("origin")
                    .setRemoteBranchName(branch);
            if (pat != null && !pat.isBlank()) {
                pull.setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", pat));
            }
            pull.call();
            return readHeadCommitHash(mirrorDir);
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "拉取远端仓库最新基线失败: " + ex.getMessage());
        }
    }

    /**
     * 读锁保护：一次性读取根目录 {@code pom.xml} 与全部有效 {@code .java} 源码内容到内存快照，便于锁外执行 AST 解析与向量化。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录路径
     * @return 仓库源码内存快照
     */
    @RepoLock(LockType.READ)
    public RepoSourceSnapshot snapshotRepoSources(Long repoId, Path mirrorDir) {
        Path normalizedRoot = mirrorDir.toAbsolutePath().normalize();
        Path pomPath = normalizedRoot.resolve("pom.xml");
        if (!Files.exists(pomPath)) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "目标仓库根目录缺少 pom.xml，仅支持 Java Maven 项目");
        }
        try {
            String pomXml = Files.readString(pomPath, StandardCharsets.UTF_8);
            // 读锁内采集到的全部有效 Java 源码内存快照列表
            List<JavaSourceFile> javaFiles = new ArrayList<>();
            // 仓库内排除忽略目录后的常规文件总数
            int totalFiles = 0;
            try (Stream<Path> stream = Files.walk(normalizedRoot)) {
                List<Path> regularFiles = stream
                        .filter(Files::isRegularFile)
                        .filter(p -> !isUnderIgnoredDir(normalizedRoot, p))
                        .sorted()
                        .toList();
                totalFiles = regularFiles.size();
                for (Path file : regularFiles) {
                    String name = file.getFileName().toString();
                    if (name.endsWith(".java") && safeFileSize(file) <= MAX_READ_FILE_BYTES) {
                        String rel = normalizedRoot.relativize(file).toString().replace('\\', '/');
                        javaFiles.add(new JavaSourceFile(rel, Files.readString(file, StandardCharsets.UTF_8)));
                    }
                }
            }
            return new RepoSourceSnapshot(readHeadCommitHash(normalizedRoot), pomXml, totalFiles, javaFiles);
        } catch (IOException ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "读取仓库源码快照失败: " + ex.getMessage());
        }
    }

    /**
     * 读锁保护：通过 JGit {@link RevWalk} 扫描最近 N 次提交历史，自动过滤合并提交与超大规模格式化提交，
     * 并在单次 Diff 扫描中同步采集变更文件列表、结构统计特征及小范围提交的精简 Unified Diff。
     *
     * @param repoId     仓库 ID
     * @param mirrorDir  本地镜像目录路径
     * @param maxCommits 最大扫描提交数
     * @return 按时间由新到旧排列的有效提交历史列表
     */
    @RepoLock(LockType.READ)
    public List<CommitHistoryEntry> scanCommitHistory(Long repoId, Path mirrorDir, int maxCommits) {
        int safeLimit = Math.max(maxCommits, 1);
        try (Git git = Git.open(mirrorDir.toFile())) {
            org.eclipse.jgit.lib.Repository repository = git.getRepository();
            ObjectId headId = repository.resolve("HEAD");
            if (headId == null) {
                return List.of();
            }
            // 收集到的有效非合并历史提交条目列表（按时间由新到旧）
            List<CommitHistoryEntry> entries = new ArrayList<>();
            try (RevWalk revWalk = new RevWalk(repository);
                 ObjectReader reader = repository.newObjectReader()) {
                revWalk.markStart(revWalk.parseCommit(headId));
                // 已遍历的原始 Commit 总数计数器（用于受控截断扫描深度）
                int visited = 0;
                for (RevCommit commit : revWalk) {
                    if (visited >= safeLimit) {
                        break;
                    }
                    visited++;
                    // 排除 Merge Commit，避免将多分支聚合噪声计入文件共变图与热点统计
                    if (commit.getParentCount() > 1) {
                        continue;
                    }
                    CommitDiffAnalysis analysis = analyzeCommitDiff(repository, reader, commit);
                    // 跳过空提交及一次性改动超过 30 个文件的大规模格式化/迁移提交
                    if (analysis.changedFiles().isEmpty() || analysis.changedFiles().size() > MAX_BULK_COMMIT_FILES) {
                        continue;
                    }
                    String fullMsg = commit.getFullMessage() != null ? commit.getFullMessage().trim() : "";
                    String shortMsg = commit.getShortMessage() != null ? commit.getShortMessage().trim() : "";
                    String author = commit.getAuthorIdent() != null ? commit.getAuthorIdent().getName() : "unknown";
                    // JGit RevCommit.getCommitTime() 返回 Unix 纪元秒而非毫秒
                    LocalDateTime committedAt = Instant.ofEpochSecond(commit.getCommitTime())
                            .atZone(ZoneId.systemDefault())
                            .toLocalDateTime();
                    entries.add(new CommitHistoryEntry(
                            commit.getName(),
                            author,
                            committedAt,
                            shortMsg,
                            fullMsg,
                            analysis.changedFiles(),
                            analysis.unifiedDiffSummary(),
                            analysis.diffStats()));
                }
            }
            return entries;
        } catch (Exception ex) {
            log.warn("扫描仓库 {} Git 提交历史失败: {}", repoId, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 读锁保护：对仓库内指定文件的行区间执行 {@code git blame}，并合并相邻且归属同一提交的连续代码段。
     *
     * @param repoId       仓库 ID
     * @param mirrorDir    本地镜像目录路径
     * @param relativePath 仓库内相对路径
     * @param startLine    起始行号（1-based，含）
     * @param endLine      结束行号（1-based，含）
     * @return 按行号升序合并后的 Blame 提交归属段落列表
     */
    @RepoLock(LockType.READ)
    public List<GitBlameLineResult> blameLineRange(Long repoId, Path mirrorDir, String relativePath, int startLine, int endLine) {
        Path normalizedRoot = mirrorDir.toAbsolutePath().normalize();
        Path target = WorkspacePathUtils.resolveSafePath(normalizedRoot, relativePath);
        if (!Files.exists(target) || Files.isDirectory(target)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "文件不存在: " + relativePath);
        }
        String normalizedRel = normalizedRoot.relativize(target).toString().replace('\\', '/');
        try (Git git = Git.open(normalizedRoot.toFile())) {
            BlameResult blame = git.blame().setFilePath(normalizedRel).call();
            if (blame == null || blame.getResultContents() == null || blame.getResultContents().size() == 0) {
                return List.of();
            }
            RawText rawText = blame.getResultContents();
            int totalLines = rawText.size();
            int safeStart = Math.max(1, Math.min(startLine, totalLines));
            int safeEnd = Math.max(safeStart, Math.min(endLine, totalLines));
            if (safeEnd - safeStart + 1 > MAX_BLAME_WINDOW_LINES) {
                safeEnd = safeStart + MAX_BLAME_WINDOW_LINES - 1;
            }

            // 将相邻且归属同一个 Commit 的代码行归并为紧凑段落，减少返回冗余
            // 合并后的 Blame 连续代码段结果列表
            List<GitBlameLineResult> segments = new ArrayList<>();
            // 当前正在归并的连续段起始行号（1-based）
            int segStart = safeStart;
            // 当前连续段归属的 Git Commit 对象
            RevCommit segCommit = blame.getSourceCommit(safeStart - 1);
            // 当前连续段累计拼接的源码预览缓冲（上限 400 字符）
            StringBuilder preview = new StringBuilder();
            for (int line = safeStart; line <= safeEnd; line++) {
                RevCommit current = blame.getSourceCommit(line - 1);
                String currentHash = current != null ? current.getName() : "UNCOMMITTED";
                String segHash = segCommit != null ? segCommit.getName() : "UNCOMMITTED";
                if (line > safeStart && !Objects.equals(currentHash, segHash)) {
                    segments.add(buildBlameSegment(segStart, line - 1, segCommit, preview.toString()));
                    segStart = line;
                    segCommit = current;
                    preview.setLength(0);
                }
                if (preview.length() < 400) {
                    if (!preview.isEmpty()) {
                        preview.append('\n');
                    }
                    preview.append(line).append(": ").append(rawText.getString(line - 1));
                }
            }
            segments.add(buildBlameSegment(segStart, safeEnd, segCommit, preview.toString()));
            return segments;
        } catch (HelixBaseException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "执行 Git Blame 失败: " + ex.getMessage());
        }
    }

    /**
     * 读锁保护：在仓库的非忽略源码与配置文件中按关键词执行大小写不敏感的逐行全文检索。
     *
     * @param repoId    仓库 ID
     * @param mirrorDir 本地镜像目录路径
     * @param keywords  待检索的关键词列表（小写）
     * @param maxHits   最大命中行数上限
     * @return 命中的文件行列表
     */
    @RepoLock(LockType.READ)
    public List<TextSearchMatch> searchTextInMirror(Long repoId, Path mirrorDir, List<String> keywords, int maxHits) {
        if (keywords == null || keywords.isEmpty() || maxHits <= 0) {
            return List.of();
        }
        Path normalizedRoot = mirrorDir.toAbsolutePath().normalize();
        if (!Files.exists(normalizedRoot)) {
            return List.of();
        }
        // 关键词逐行全文检索命中结果列表（受 maxHits 截断）
        List<TextSearchMatch> matches = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(normalizedRoot)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !isUnderIgnoredDir(normalizedRoot, p))
                    .filter(this::isSearchableFile)
                    .filter(p -> safeFileSize(p) <= MAX_SEARCH_FILE_BYTES)
                    .sorted()
                    .toList();
            for (Path file : files) {
                if (matches.size() >= maxHits) {
                    break;
                }
                String rel = normalizedRoot.relativize(file).toString().replace('\\', '/');
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size() && matches.size() < maxHits; i++) {
                    String lower = lines.get(i).toLowerCase(Locale.ROOT);
                    for (String kw : keywords) {
                        if (lower.contains(kw)) {
                            String trimmed = lines.get(i).trim();
                            if (trimmed.length() > 200) {
                                trimmed = trimmed.substring(0, 200) + "...";
                            }
                            matches.add(new TextSearchMatch(rel, i + 1, trimmed));
                            break;
                        }
                    }
                }
            }
        } catch (IOException ex) {
            log.warn("仓库 {} 全文文本检索异常: {}", repoId, ex.getMessage());
        }
        return matches;
    }

    /**
     * 读锁保护：安全读取指定文件在行区间 {@code [startLine, endLine]} 的源码预览并按最大字符数裁剪。
     *
     * @param repoId       仓库 ID
     * @param mirrorDir    本地镜像目录路径
     * @param relativePath 仓库内相对路径
     * @param startLine    起始行号（1-based）
     * @param endLine      结束行号（1-based）
     * @param maxChars     最大返回字符数
     * @return 裁剪后的代码片段（读取失败返回空串）
     */
    @RepoLock(LockType.READ)
    public String readLineWindow(Long repoId, Path mirrorDir, String relativePath, int startLine, int endLine, int maxChars) {
        try {
            Path target = WorkspacePathUtils.resolveSafePath(mirrorDir, relativePath);
            if (!Files.exists(target) || Files.isDirectory(target)) {
                return "";
            }
            List<String> lines = Files.readAllLines(target, StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return "";
            }
            int from = Math.max(1, Math.min(startLine, lines.size()));
            int to = Math.max(from, Math.min(endLine, lines.size()));
            StringBuilder sb = new StringBuilder();
            for (int line = from; line <= to; line++) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(lines.get(line - 1));
                if (sb.length() >= maxChars) {
                    return sb.substring(0, maxChars) + "\n...";
                }
            }
            return sb.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    /**
     * 校验镜像根目录是否包含 {@code pom.xml}（确保为 Java Maven 项目），并汇总基础静态元数据。
     *
     * @param mirrorDir 本地镜像目录
     * @return 镜像基础元数据
     */
    private RepoMirrorMetadata inspectMirrorInternal(Path mirrorDir) {
        Path pomPath = mirrorDir.resolve("pom.xml");
        if (!Files.exists(pomPath)) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "目标仓库根目录缺少 pom.xml，仅支持 Java Maven 项目");
        }
        return new RepoMirrorMetadata(
                mirrorDir.toString(),
                readHeadCommitHash(mirrorDir),
                detectJdkVersion(pomPath),
                countSourceFiles(mirrorDir)
        );
    }

    /**
     * 打开本地 Git 仓库读取当前 {@code HEAD} 提交的完整 SHA-1 哈希值，读取失败时返回 null。
     *
     * @param repoDir 仓库目录
     * @return HEAD Commit SHA-1 或 null
     */
    private String readHeadCommitHash(Path repoDir) {
        try (Git git = Git.open(repoDir.toFile())) {
            ObjectId head = git.getRepository().resolve("HEAD");
            return head != null ? head.getName() : null;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 从 {@code pom.xml} 中正则匹配 JDK 编译版本声明，未匹配或读取失败时默认回退为 {@code 17}。
     *
     * @param pomPath pom.xml 文件路径
     * @return JDK 版本字符串
     */
    private String detectJdkVersion(Path pomPath) {
        try {
            String xml = Files.readString(pomPath, StandardCharsets.UTF_8);
            Matcher m = JDK_VERSION_PATTERN.matcher(xml);
            return m.find() ? m.group(1) : "17";
        } catch (Exception ex) {
            return "17";
        }
    }

    /**
     * 统计仓库内排除忽略目录（如 {@code .git}、{@code target}）后的常规文件数量。
     *
     * @param root 仓库根目录
     * @return 有效文件总数
     */
    private int countSourceFiles(Path root) {
        try (Stream<Path> stream = Files.walk(root)) {
            return (int) stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !isUnderIgnoredDir(root, p))
                    .count();
        } catch (IOException ex) {
            return 0;
        }
    }

    /**
     * 递归构建指定目录的只读文件树，过滤构建/元数据目录并按“目录优先、名称不区分大小写字典序”排序。
     *
     * @param root       仓库根目录（用于计算统一相对路径）
     * @param currentDir 当前遍历目录
     * @return 当前目录下的子节点列表
     */
    private List<FileTreeNodeResult> buildTree(Path root, Path currentDir) {
        if (!Files.exists(currentDir) || !Files.isDirectory(currentDir)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(currentDir)) {
            return entries
                    .filter(p -> !IGNORED_DIRS.contains(p.getFileName().toString()))
                    // 目录排在文件之前（false < true），同类型再按文件名忽略大小写排序
                    .sorted(Comparator
                            .comparing((Path p) -> !Files.isDirectory(p))
                            .thenComparing(p -> p.getFileName().toString().toLowerCase()))
                    .map(p -> {
                        boolean dir = Files.isDirectory(p);
                        String rel = root.relativize(p).toString().replace('\\', '/');
                        long size = dir ? 0L : safeFileSize(p);
                        List<FileTreeNodeResult> children = dir ? buildTree(root, p) : List.of();
                        return new FileTreeNodeResult(p.getFileName().toString(), rel, dir, size, children);
                    })
                    .toList();
        } catch (IOException ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "读取仓库目录树失败: " + ex.getMessage());
        }
    }

    /**
     * 判断给定文件是否位于任意受忽略目录（如 {@code .git}、{@code target}）的子路径下。
     *
     * @param root 仓库根目录
     * @param file 待检查文件路径
     * @return 若任一父级目录名命中忽略集合则返回 true
     */
    private boolean isUnderIgnoredDir(Path root, Path file) {
        Path rel = root.relativize(file);
        for (Path part : rel) {
            if (IGNORED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 安全读取文件字节大小，发生 IO 异常时返回 0 避免中断目录树构建。
     *
     * @param path 目标文件路径
     * @return 文件字节数
     */
    private long safeFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ex) {
            return 0L;
        }
    }

    /**
     * 递归复制源目录内容至目标目录，自动跳过 {@code IGNORED_DIRS} 中定义的构建与元数据子目录。
     *
     * @param source 源目录
     * @param target 目标目录
     * @throws IOException 文件复制失败时抛出
     */
    private void copyDirectory(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                String name = dir.getFileName() != null ? dir.getFileName().toString() : "";
                if (!dir.equals(source) && IGNORED_DIRS.contains(name)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(target.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.copy(file, target.resolve(source.relativize(file)), StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * 静默递归删除指定目录及其全部内容（删除失败仅记录告警日志不向外抛异常）。
     *
     * @param dir 待删除目录路径
     */
    private void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    // Windows 下 Git 对象库（.git/objects）文件通常带有只读属性，删除前需先恢复可写标志
                    file.toFile().setWritable(true);
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            log.warn("清理目录失败: {}, err={}", dir, ex.getMessage());
        }
    }

    /**
     * 单次扫描提交与父树（或根提交空树）的 Diff：提取变更文件、主/测源码文件变动统计，并对 {@code <= 6} 文件的小范围提交格式化精简 Unified Diff 与增删行数。
     *
     * @param repository JGit 仓库实例
     * @param reader     对象读取器
     * @param commit     目标提交
     * @return 单次提交 Diff 解析结果
     * @throws IOException 树对比或 Diff 格式化异常
     */
    private CommitDiffAnalysis analyzeCommitDiff(org.eclipse.jgit.lib.Repository repository,
                                                 ObjectReader reader,
                                                 RevCommit commit) throws IOException {
        AbstractTreeIterator oldTree = buildParentTreeIterator(reader, commit);
        CanonicalTreeParser newTree = new CanonicalTreeParser();
        newTree.reset(reader, commit.getTree().getId());

        // 本次提交涉及的去重有序变更文件相对路径集合
        Set<String> files = new LinkedHashSet<>();
        // 修改已有主源码 Java 文件数
        int modifiedMainJavaFiles = 0;
        // 新增主源码 Java 文件数
        int addedMainJavaFiles = 0;
        // 新增或修改测试目录 Java 文件数
        int touchedTestJavaFiles = 0;
        // 保留的有效 DiffEntry 列表，供小范围提交直接复用格式化 Unified Diff（避免二次扫树）
        List<DiffEntry> validEntries = new ArrayList<>();

        try (DiffFormatter scanner = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
            scanner.setRepository(repository);
            scanner.setDetectRenames(true);
            for (DiffEntry entry : scanner.scan(oldTree, newTree)) {
                String path = entry.getChangeType() == DiffEntry.ChangeType.DELETE
                        ? entry.getOldPath()
                        : entry.getNewPath();
                if (path == null || path.isBlank() || DiffEntry.DEV_NULL.equals(path)) {
                    continue;
                }
                String normalized = path.replace('\\', '/');
                if (isIgnoredRelPath(normalized)) {
                    continue;
                }
                files.add(normalized);
                validEntries.add(entry);
                if (normalized.endsWith(".java")) {
                    boolean testJava = isTestJavaPath(normalized);
                    if (testJava) {
                        if (entry.getChangeType() == DiffEntry.ChangeType.ADD
                                || entry.getChangeType() == DiffEntry.ChangeType.MODIFY) {
                            touchedTestJavaFiles++;
                        }
                    } else if (entry.getChangeType() == DiffEntry.ChangeType.MODIFY) {
                        modifiedMainJavaFiles++;
                    } else if (entry.getChangeType() == DiffEntry.ChangeType.ADD) {
                        addedMainJavaFiles++;
                    }
                }
            }
        }

        // 仅对文件数 <= MAX_BUGFIX_DIFF_FILES 的小范围提交生成 Unified Diff 并统计精确增删行数
        String diffSummary = null;
        // 新增总行数（不含 +++ 头）
        int addedLines = 0;
        // 删除总行数（不含 --- 头）
        int deletedLines = 0;
        // 排除空行与纯注释行后的有效代码变更总行数（基于未截断完整 Diff 计算，用于注释降噪）
        int effectiveCodeLines = 0;
        if (!files.isEmpty() && files.size() <= MAX_BUGFIX_DIFF_FILES) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (DiffFormatter formatter = new DiffFormatter(out)) {
                formatter.setRepository(repository);
                formatter.setContext(2);
                formatter.format(validEntries);
            }
            String fullDiff = out.toString(StandardCharsets.UTF_8);
            for (String line : fullDiff.split("\\R")) {
                if (line.startsWith("+") && !line.startsWith("+++")) {
                    addedLines++;
                    if (!isCommentOrBlankDiffLine(line.substring(1).trim())) {
                        effectiveCodeLines++;
                    }
                } else if (line.startsWith("-") && !line.startsWith("---")) {
                    deletedLines++;
                    if (!isCommentOrBlankDiffLine(line.substring(1).trim())) {
                        effectiveCodeLines++;
                    }
                }
            }
            diffSummary = fullDiff.length() > MAX_BUGFIX_DIFF_CHARS
                    ? fullDiff.substring(0, MAX_BUGFIX_DIFF_CHARS) + "\n... [truncated]"
                    : fullDiff;
        }

        CommitDiffStats stats = new CommitDiffStats(
                commit.getParentCount(),
                modifiedMainJavaFiles,
                addedMainJavaFiles,
                touchedTestJavaFiles,
                addedLines,
                deletedLines,
                effectiveCodeLines
        );
        return new CommitDiffAnalysis(new ArrayList<>(files), diffSummary, stats);
    }

    /**
     * 判断去除 Diff 增删前缀及首尾空白后的代码行是否为空行或纯注释行。
     *
     * @param trimmed 去除前导 {@code +}/{@code -} 及首尾空白后的行文本
     * @return 若为空行或纯注释行返回 true
     */
    private boolean isCommentOrBlankDiffLine(String trimmed) {
        return trimmed.isEmpty()
                || trimmed.startsWith("//")
                || trimmed.startsWith("/*")
                || trimmed.startsWith("*")
                || trimmed.startsWith("*/");
    }

    /**
     * 判断规范化后的相对路径是否指向测试源码目录（{@code src/test}）下的 Java 文件。
     *
     * @param normalizedPath 统一正斜杠的相对路径
     * @return 若为测试 Java 文件返回 true
     */
    private boolean isTestJavaPath(String normalizedPath) {
        return normalizedPath.endsWith(".java")
                && (normalizedPath.startsWith("src/test/") || normalizedPath.contains("/src/test/"));
    }

    /**
     * 单次提交 Diff 解析内部汇总结构（用于减少方法返回参数个数）。
     *
     * @param changedFiles       本次提交涉及的去重有序变更文件列表
     * @param unifiedDiffSummary 小范围提交的精简 Unified Diff（超限时为 null）
     * @param diffStats          本次提交的结构统计特征
     */
    private record CommitDiffAnalysis(
            /** 本次提交涉及的去重有序变更文件列表 */
            List<String> changedFiles,
            /** 小范围提交的精简 Unified Diff（超限时为 null） */
            String unifiedDiffSummary,
            /** 本次提交的结构统计特征 */
            CommitDiffStats diffStats
    ) {
    }

    /**
     * 构造提交的父树迭代器：对于无父提交的初始根提交返回 {@link EmptyTreeIterator}，保证首提交文件也被纳入统计。
     *
     * @param reader 对象读取器
     * @param commit 目标提交
     * @return 父提交对应的树迭代器
     * @throws IOException 读取父树对象失败时抛出
     */
    private AbstractTreeIterator buildParentTreeIterator(ObjectReader reader, RevCommit commit) throws IOException {
        if (commit.getParentCount() == 0) {
            return new EmptyTreeIterator();
        }
        CanonicalTreeParser parentTree = new CanonicalTreeParser();
        parentTree.reset(reader, commit.getParent(0).getTree().getId());
        return parentTree;
    }

    /**
     * 判断规范化后的相对路径是否包含受忽略目录段（如 {@code .git}、{@code target}）。
     *
     * @param normalizedPath 统一正斜杠的相对路径
     * @return 若命中忽略目录返回 true
     */
    private boolean isIgnoredRelPath(String normalizedPath) {
        for (String part : normalizedPath.split("/")) {
            if (IGNORED_DIRS.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 将连续行区间的 Blame 提交元数据封装为 {@link GitBlameLineResult} 段落视图。
     *
     * @param startLine 起始行号（1-based）
     * @param endLine   结束行号（1-based）
     * @param commit    归属提交对象（未提交修改时可能为 null）
     * @param preview   对应代码预览文本
     * @return Blame 段落视图
     */
    private GitBlameLineResult buildBlameSegment(int startLine, int endLine, RevCommit commit, String preview) {
        if (commit == null) {
            return new GitBlameLineResult(startLine, endLine, "UNCOMMITTED", "local", null, "工作区未提交变更", preview);
        }
        String author = commit.getAuthorIdent() != null ? commit.getAuthorIdent().getName() : "unknown";
        LocalDateTime committedAt = Instant.ofEpochSecond(commit.getCommitTime())
                .atZone(ZoneId.systemDefault())
                .toLocalDateTime();
        String msg = commit.getShortMessage() != null ? commit.getShortMessage().trim() : "";
        return new GitBlameLineResult(startLine, endLine, commit.getName(), author, committedAt, msg, preview);
    }

    /**
     * 读锁保护：从仓库基础镜像克隆独立任务工作副本，并在工作区内切出隔离任务分支。
     *
     * @param repoId           仓库 ID（供 {@code @RepoLock(READ)} 施加读锁保护镜像目录）
     * @param mirrorDir        基础镜像目录路径
     * @param baseBranch       基线分支名称
     * @param taskBranch       待创建并检出的隔离任务分支名（如 {@code agent/issue-1-task-42}）
     * @param workspaceRelPath 任务工作区相对路径（如 {@code task-42}）
     * @return 任务隔离工作区绝对路径
     */
    @RepoLock(LockType.READ)
    public Path createTaskWorkspace(Long repoId,
                                    Path mirrorDir,
                                    String baseBranch,
                                    String taskBranch,
                                    String workspaceRelPath) {
        Path workspacesRoot = Path.of(properties.getWorkspace().getWorkspacesDir()).toAbsolutePath().normalize();
        Path taskDir = workspacesRoot.resolve(workspaceRelPath).normalize();
        if (!taskDir.startsWith(workspacesRoot)) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "非法任务工作区路径: " + workspaceRelPath);
        }
        deleteDirectoryQuietly(taskDir);
        try {
            Files.createDirectories(taskDir.getParent());
            String sourceUri = mirrorDir.toAbsolutePath().normalize().toUri().toString();
            try (Git git = Git.cloneRepository()
                    .setURI(sourceUri)
                    .setDirectory(taskDir.toFile())
                    .setBranch(baseBranch)
                    .call()) {
                // 在独立工作副本中新建并切换到任务隔离分支，严禁直接修改基线分支
                git.checkout()
                        .setCreateBranch(true)
                        .setName(taskBranch)
                        .call();
            }
            return taskDir;
        } catch (Exception ex) {
            deleteDirectoryQuietly(taskDir);
            throw new HelixBaseException(ResultEnum.FAILURE, "创建任务隔离工作区失败: " + ex.getMessage());
        }
    }

    /**
     * 解析指定任务相对路径对应的绝对工作区目录。
     *
     * @param workspaceRelPath 任务工作区相对路径（如 {@code task-42}）
     * @return 规范化后的任务工作区根目录
     */
    public Path resolveTaskWorkspaceDir(String workspaceRelPath) {
        Path workspacesRoot = Path.of(properties.getWorkspace().getWorkspacesDir()).toAbsolutePath().normalize();
        Path resolved = workspacesRoot.resolve(workspaceRelPath).normalize();
        if (!resolved.startsWith(workspacesRoot)) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "非法任务工作区路径: " + workspaceRelPath);
        }
        return resolved;
    }

    /**
     * 计算任务隔离工作区相对于 HEAD 的完整 Unified Git Diff（包含未暂存修改与新增未跟踪文件）。
     *
     * @param workspaceDir 任务工作区根目录
     * @return Unified Diff 文本（无变更时返回空字符串）
     */
    public String computeWorkingDiff(Path workspaceDir) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            return "";
        }
        try (Git git = Git.open(workspaceDir.toFile())) {
            StringBuilder diffBuilder = new StringBuilder();

            // 1. 显式以 HEAD^{tree} 为旧树调用 JGit DiffCommand 对比工作区，兼顾常规修改与 MERGING 状态
            ByteArrayOutputStream trackedOut = new ByteArrayOutputStream();
            DiffCommand diffCmd = git.diff()
                    .setOutputStream(trackedOut)
                    .setContextLines(3);
            ObjectId headTreeId = git.getRepository().resolve("HEAD^{tree}");
            if (headTreeId != null) {
                CanonicalTreeParser headTree = new CanonicalTreeParser();
                try (ObjectReader reader = git.getRepository().newObjectReader()) {
                    headTree.reset(reader, headTreeId);
                }
                diffCmd.setOldTree(headTree);
            }
            diffCmd.call();
            String trackedDiff = trackedOut.toString(StandardCharsets.UTF_8);
            if (!trackedDiff.isBlank()) {
                diffBuilder.append(trackedDiff);
            }

            // 2. 补充新增但尚未 git add 的未跟踪文件（跳过 target/ 等构建产物）
            appendUntrackedFilesDiff(workspaceDir, git, diffBuilder);
            return diffBuilder.toString();
        } catch (Exception ex) {
            log.warn("计算任务工作区 Diff 失败: {}, err={}", workspaceDir, ex.getMessage());
            return "";
        }
    }

    /**
     * 计算任务隔离工作区相对于目标基线（自动适配未提交修改、已提交任务分支及合并基线后状态）的净 Unified Git Diff。
     *
     * @param workspaceDir 任务工作区根目录
     * @param baseBranch   目标基线分支名称
     * @return 任务净变更 Unified Diff 文本（无变更时返回空字符串）
     */
    public String computeTaskNetDiff(Path workspaceDir, String baseBranch) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            return "";
        }
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.lib.Repository repository = git.getRepository();
            ObjectId baseCommitId = resolveNetDiffBaseCommit(repository, baseBranch);
            if (baseCommitId == null) {
                return computeWorkingDiff(workspaceDir);
            }
            // 聚合已追踪变更与未跟踪新文件的净 Diff 输出缓冲
            StringBuilder diffBuilder = new StringBuilder();
            ByteArrayOutputStream trackedOut = new ByteArrayOutputStream();
            try (RevWalk revWalk = new RevWalk(repository);
                 ObjectReader reader = repository.newObjectReader()) {
                RevCommit baseCommit = revWalk.parseCommit(baseCommitId);
                CanonicalTreeParser baseTree = new CanonicalTreeParser();
                baseTree.reset(reader, baseCommit.getTree().getId());
                git.diff()
                        .setOldTree(baseTree)
                        .setOutputStream(trackedOut)
                        .setContextLines(3)
                        .call();
            }
            String trackedDiff = trackedOut.toString(StandardCharsets.UTF_8);
            if (!trackedDiff.isBlank()) {
                diffBuilder.append(trackedDiff);
            }
            appendUntrackedFilesDiff(workspaceDir, git, diffBuilder);
            return diffBuilder.toString();
        } catch (Exception ex) {
            log.warn("计算任务净 Diff 失败，回退工作区 Diff: {}, err={}", workspaceDir, ex.getMessage());
            return computeWorkingDiff(workspaceDir);
        }
    }

    /**
     * 列出任务隔离工作区相对于目标基线的全部净变更文件相对路径列表（合并已提交变更与工作区未提交/冲突文件）。
     *
     * @param workspaceDir 任务工作区根目录
     * @param baseBranch   目标基线分支名称
     * @return 去重排序后的净变更文件路径列表
     */
    public List<String> listTaskNetChangedFiles(Path workspaceDir, String baseBranch) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            return List.of();
        }
        // 汇总已提交差异文件与工作区未提交文件的有序去重集合
        TreeSet<String> netFiles = new TreeSet<>(listChangedFiles(workspaceDir));
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.lib.Repository repository = git.getRepository();
            ObjectId baseCommitId = resolveNetDiffBaseCommit(repository, baseBranch);
            ObjectId headId = repository.resolve("HEAD");
            if (baseCommitId != null && headId != null && !baseCommitId.equals(headId)) {
                try (RevWalk revWalk = new RevWalk(repository);
                     ObjectReader reader = repository.newObjectReader();
                     DiffFormatter scanner = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
                    CanonicalTreeParser oldTree = new CanonicalTreeParser();
                    oldTree.reset(reader, revWalk.parseCommit(baseCommitId).getTree().getId());
                    CanonicalTreeParser newTree = new CanonicalTreeParser();
                    newTree.reset(reader, revWalk.parseCommit(headId).getTree().getId());
                    scanner.setRepository(repository);
                    for (DiffEntry entry : scanner.scan(oldTree, newTree)) {
                        String path = entry.getChangeType() == DiffEntry.ChangeType.DELETE
                                ? entry.getOldPath()
                                : entry.getNewPath();
                        if (path != null && !path.isBlank() && !DiffEntry.DEV_NULL.equals(path)) {
                            String normalized = path.replace('\\', '/');
                            if (!isIgnoredRelPath(normalized)) {
                                netFiles.add(normalized);
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("计算任务净变更文件列表异常: {}, err={}", workspaceDir, ex.getMessage());
        }
        return new ArrayList<>(netFiles);
    }

    /**
     * 列出任务隔离工作区中当前已修改、新增、删除或处于合并冲突态的规范化相对路径列表（自动排除 {@code target/} 等构建目录）。
     *
     * @param workspaceDir 任务工作区根目录
     * @return 去重排序后的变更文件路径列表
     */
    public List<String> listChangedFiles(Path workspaceDir) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            return List.of();
        }
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.api.Status status = git.status().call();
            // 去重并按字典序保存全部工作区变更与未解决冲突文件路径
            TreeSet<String> changed = new TreeSet<>();
            changed.addAll(status.getModified());
            changed.addAll(status.getChanged());
            changed.addAll(status.getAdded());
            changed.addAll(status.getRemoved());
            changed.addAll(status.getMissing());
            changed.addAll(status.getUntracked());
            changed.addAll(status.getConflicting());
            return changed.stream()
                    .map(p -> p.replace('\\', '/'))
                    .filter(p -> !isIgnoredRelPath(p))
                    .toList();
        } catch (Exception ex) {
            log.warn("读取工作区变更文件列表失败: {}, err={}", workspaceDir, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 扫描任务隔离工作区中的非忽略文本文件，检测是否残留未清除的 Git 合并冲突标记（{@code <<<<<<< } / {@code >>>>>>> }）。
     *
     * @param workspaceDir 任务工作区根目录
     * @return 仍包含残留冲突标记的相对路径列表（无残留返回空列表）
     */
    public List<String> findResidualConflictMarkerFiles(Path workspaceDir) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            return List.of();
        }
        Path normalizedRoot = workspaceDir.toAbsolutePath().normalize();
        // 检测到残留冲突标记的文件相对路径有序列表
        List<String> offending = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(normalizedRoot)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> !isUnderIgnoredDir(normalizedRoot, p))
                    .filter(p -> safeFileSize(p) <= MAX_READ_FILE_BYTES)
                    .sorted()
                    .toList();
            for (Path file : files) {
                try {
                    List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                    boolean hasMarker = lines.stream().anyMatch(
                            line -> line.startsWith("<<<<<<< ") || line.startsWith(">>>>>>> "));
                    if (hasMarker) {
                        offending.add(normalizedRoot.relativize(file).toString().replace('\\', '/'));
                    }
                } catch (IOException ignored) {
                    // 跳过非 UTF-8 二进制资源文件
                }
            }
        } catch (IOException ex) {
            log.warn("扫描工作区残留冲突标记失败: {}, err={}", workspaceDir, ex.getMessage());
        }
        return offending;
    }

    /**
     * 若任务工作区存在未提交变更或待收尾的合并态（{@code MERGE_HEAD}），自动暂存非忽略文件并在当前任务分支创建规范提交。
     *
     * @param workspaceDir  任务工作区根目录
     * @param commitMessage Git 提交说明文本
     * @return 提交后的当前 HEAD SHA-1 哈希
     */
    public String commitTaskWorkingChangesIfNeeded(Path workspaceDir, String commitMessage) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "任务隔离工作区目录不存在");
        }
        String safeMessage = (commitMessage != null && !commitMessage.isBlank())
                ? commitMessage.trim()
                : "chore: save helix task working changes";
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.lib.Repository repository = git.getRepository();
            ensureLocalGitIdentity(repository);

            List<String> changedFiles = listChangedFiles(workspaceDir);
            for (String relPath : changedFiles) {
                Path target = WorkspacePathUtils.resolveSafePath(workspaceDir, relPath);
                if (Files.exists(target)) {
                    git.add().addFilepattern(relPath).call();
                } else {
                    git.rm().setCached(true).addFilepattern(relPath).call();
                }
            }

            org.eclipse.jgit.api.Status status = git.status().call();
            boolean hasStagedChanges = !status.getAdded().isEmpty()
                    || !status.getChanged().isEmpty()
                    || !status.getRemoved().isEmpty();
            List<ObjectId> mergeHeads = repository.readMergeHeads();
            boolean inMergeState = mergeHeads != null && !mergeHeads.isEmpty();

            if (hasStagedChanges || inMergeState) {
                PersonIdent helixIdent = new PersonIdent(HELIX_GIT_AUTHOR_NAME, HELIX_GIT_AUTHOR_EMAIL);
                git.commit()
                        .setAuthor(helixIdent)
                        .setCommitter(helixIdent)
                        .setMessage(safeMessage)
                        .call();
            }
            ObjectId head = repository.resolve("HEAD");
            return head != null ? head.getName() : "";
        } catch (HelixBaseException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "提交任务分支变更失败: " + ex.getMessage());
        }
    }

    /**
     * 读锁保护：拉取镜像最新基线分支并在任务工作区执行三方合并预检；无冲突时自动完成合入，存在冲突时立即回滚工作区至合并前提交并返回冲突文件清单。
     *
     * @param repoId        仓库 ID（供 {@code @RepoLock(READ)} 保护基础镜像目录读取）
     * @param workspaceDir  任务隔离工作区根目录
     * @param baseBranch    基线分支名称
     * @param commitMessage 预检前若工作区有未提交变更所使用的提交说明
     * @return 基线合并预检结果（CLEAN / MERGED_CLEANLY / CONFLICT）
     */
    @RepoLock(LockType.READ)
    public BaselineMergeOutcome inspectAndTryMergeBaseline(Long repoId,
                                                           Path workspaceDir,
                                                           String baseBranch,
                                                           String commitMessage) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "任务隔离工作区不存在，无法执行合并预检");
        }
        String preMergeHash = commitTaskWorkingChangesIfNeeded(workspaceDir, commitMessage);
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.lib.Repository repository = git.getRepository();
            ensureLocalGitIdentity(repository);

            // 从本地基础镜像（任务工作区的 origin）拉取最新基线提交引用
            git.fetch().setRemote("origin").call();

            ObjectId preMergeHead = repository.resolve("HEAD");
            ObjectId remoteBaseId = repository.resolve("refs/remotes/origin/" + baseBranch);
            if (remoteBaseId == null || preMergeHead == null) {
                return new BaselineMergeOutcome("CLEAN", false, preMergeHash, preMergeHash, List.of());
            }

            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit remoteBaseCommit = revWalk.parseCommit(remoteBaseId);
                RevCommit headCommit = revWalk.parseCommit(preMergeHead);
                if (revWalk.isMergedInto(remoteBaseCommit, headCommit)) {
                    return new BaselineMergeOutcome(
                            "CLEAN", false, remoteBaseId.getName(), preMergeHead.getName(), List.of());
                }
            }

            // 远端基线已有领先提交，尝试无快进三方合并
            MergeResult mergeResult = git.merge()
                    .include(remoteBaseId)
                    .setCommit(true)
                    .setFastForward(MergeCommand.FastForwardMode.NO_FF)
                    .setMessage("chore(merge): sync latest origin/" + baseBranch)
                    .call();

            if (mergeResult.getMergeStatus().isSuccessful()) {
                String newHead = mergeResult.getNewHead() != null
                        ? mergeResult.getNewHead().getName()
                        : readHeadCommitHash(workspaceDir);
                return new BaselineMergeOutcome(
                        "MERGED_CLEANLY", true, remoteBaseId.getName(), newHead, List.of());
            }

            // 检测到冲突或合并失败：收集冲突文件清单并立刻中止合并，硬回滚回合并前干净提交
            List<String> conflictFiles = extractConflictFiles(mergeResult);
            abortAndResetHard(git, preMergeHead);
            return new BaselineMergeOutcome(
                    "CONFLICT", true, remoteBaseId.getName(), preMergeHead.getName(), conflictFiles);
        } catch (HelixBaseException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "执行远端基线合并预检失败: " + ex.getMessage());
        }
    }

    /**
     * 读锁保护：基于源任务分支与最新镜像基线创建 {@code CONFLICT_RESOLVE} 独立子任务工作区，
     * 执行 {@code git merge --no-commit origin/<baseBranch>} 保留标准冲突标记，并提取远端基线领先提交意图摘要（不修改源任务工作区）。
     *
     * @param repoId                仓库 ID（供 {@code @RepoLock(READ)} 保护基础镜像目录读取）
     * @param mirrorDir             基础镜像目录路径
     * @param sourceWorkspaceDir    源任务隔离工作区目录
     * @param baseBranch            目标基线分支名称
     * @param childTaskBranch       新创建的冲突消解子任务分支名
     * @param childWorkspaceRelPath 子任务隔离工作区相对路径（如 {@code task-99}）
     * @param sourceCommitMessage   源任务存在未提交修改时使用的规范提交说明
     * @return 子任务工作区路径、冲突文件清单与上游领先提交意图摘要
     */
    @RepoLock(LockType.READ)
    public ConflictWorkspaceInitResult createConflictResolveWorkspace(Long repoId,
                                                                      Path mirrorDir,
                                                                      Path sourceWorkspaceDir,
                                                                      String baseBranch,
                                                                      String childTaskBranch,
                                                                      String childWorkspaceRelPath,
                                                                      String sourceCommitMessage) {
        if (sourceWorkspaceDir == null || !Files.isDirectory(sourceWorkspaceDir)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "源任务工作区不存在，无法发起冲突消解");
        }
        // 确保源任务工作区修改已提交在其源分支上，以便子任务只读 fetch 而不破坏源工作区
        String sourceHeadHash = commitTaskWorkingChangesIfNeeded(sourceWorkspaceDir, sourceCommitMessage);

        Path childTaskDir = resolveTaskWorkspaceDir(childWorkspaceRelPath);
        deleteDirectoryQuietly(childTaskDir);
        try {
            Files.createDirectories(childTaskDir.getParent());
            String mirrorUri = mirrorDir.toAbsolutePath().normalize().toUri().toString();
            String sourceUri = sourceWorkspaceDir.toAbsolutePath().normalize().toUri().toString();

            try (Git git = Git.cloneRepository()
                    .setURI(mirrorUri)
                    .setDirectory(childTaskDir.toFile())
                    .setBranch(baseBranch)
                    .call()) {
                org.eclipse.jgit.lib.Repository repository = git.getRepository();
                ensureLocalGitIdentity(repository);

                // 从源任务工作区只读 fetch 其 HEAD 到子任务独立分支并检出
                git.fetch()
                        .setRemote(sourceUri)
                        .setRefSpecs(new RefSpec("HEAD:refs/heads/" + childTaskBranch))
                        .call();
                git.checkout()
                        .setName(childTaskBranch)
                        .call();

                ObjectId headId = repository.resolve("HEAD");
                ObjectId remoteBaseId = repository.resolve("refs/remotes/origin/" + baseBranch);
                if (headId == null || remoteBaseId == null) {
                    throw new HelixBaseException(ResultEnum.FAILURE, "无法解析冲突消解工作区的分支引用");
                }

                // 提取远端基线领先于源任务分支的提交说明与精简 Diff，用于构造双边意图上下文
                String upstreamContext = buildUpstreamLeadingCommitsSummary(repository, remoteBaseId, headId);

                // 执行 --no-commit 合并以在工作区保留冲突文件标记（<<<<<<< / ======= / >>>>>>>）
                MergeResult mergeResult = git.merge()
                        .include(remoteBaseId)
                        .setCommit(false)
                        .setFastForward(MergeCommand.FastForwardMode.NO_FF)
                        .call();

                if (mergeResult.getMergeStatus().isSuccessful()) {
                    throw new HelixBaseException(ResultEnum.INVALID_PARAM,
                            "当前任务分支与最新远端基线不存在代码冲突，请直接使用合并预检（check-merge）自动合入重验");
                }

                List<String> conflictFiles = extractConflictFiles(mergeResult);
                if (conflictFiles.isEmpty()) {
                    throw new HelixBaseException(ResultEnum.FAILURE,
                            "合并预演失败但未识别到具体冲突文件（状态：" + mergeResult.getMergeStatus() + "）");
                }

                return new ConflictWorkspaceInitResult(
                        childTaskDir,
                        remoteBaseId.getName(),
                        sourceHeadHash,
                        conflictFiles,
                        upstreamContext);
            }
        } catch (HelixBaseException ex) {
            deleteDirectoryQuietly(childTaskDir);
            throw ex;
        } catch (Exception ex) {
            deleteDirectoryQuietly(childTaskDir);
            throw new HelixBaseException(ResultEnum.FAILURE, "初始化冲突消解子任务工作区失败: " + ex.getMessage());
        }
    }

    /**
     * 将任务隔离工作区中的指定隔离分支推送至远端 Git 仓库（支持 HTTPS PAT 认证及本地测试裸仓 URI）。
     *
     * @param workspaceDir 任务工作区根目录
     * @param remoteUrl    目标远端仓库地址（严禁推送至基线主分支）
     * @param taskBranch   隔离任务分支名称
     * @param pat          可选访问令牌（HTTPS 推送认证使用）
     */
    public void pushTaskBranch(Path workspaceDir, String remoteUrl, String taskBranch, String pat) {
        if (workspaceDir == null || !Files.isDirectory(workspaceDir)) {
            throw new HelixBaseException(ResultEnum.NOT_FOUND, "任务隔离工作区不存在，无法推送分支");
        }
        if (remoteUrl == null || remoteUrl.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "远端仓库推送地址为空");
        }
        try (Git git = Git.open(workspaceDir.toFile())) {
            PushCommand pushCmd = git.push()
                    .setRemote(remoteUrl)
                    .setRefSpecs(new RefSpec("refs/heads/" + taskBranch + ":refs/heads/" + taskBranch));
            if (pat != null && !pat.isBlank() && (remoteUrl.startsWith("http://") || remoteUrl.startsWith("https://"))) {
                pushCmd.setCredentialsProvider(new UsernamePasswordCredentialsProvider("x-access-token", pat));
            }
            Iterable<PushResult> results = pushCmd.call();
            for (PushResult result : results) {
                for (RemoteRefUpdate update : result.getRemoteUpdates()) {
                    RemoteRefUpdate.Status st = update.getStatus();
                    if (st != RemoteRefUpdate.Status.OK && st != RemoteRefUpdate.Status.UP_TO_DATE) {
                        String detail = update.getMessage() != null ? update.getMessage() : st.name();
                        throw new HelixBaseException(ResultEnum.FAILURE, "推送任务分支失败: " + detail);
                    }
                }
            }
        } catch (HelixBaseException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "推送任务分支至远端失败: " + ex.getMessage());
        }
    }

    /**
     * 补充工作区中尚未被 Git 追踪的新增文件（自动排除 {@code target/} 等构建目录）为标准 Unified Diff 片段。
     *
     * @param workspaceDir 任务工作区根目录
     * @param git          已打开的 JGit 实例
     * @param diffBuilder  Diff 输出拼接缓冲
     * @throws Exception 读取状态或文件失败时抛出
     */
    private void appendUntrackedFilesDiff(Path workspaceDir, Git git, StringBuilder diffBuilder) throws Exception {
        Set<String> untracked = git.status().call().getUntracked();
        List<String> sortedUntracked = untracked.stream()
                .map(p -> p.replace('\\', '/'))
                .filter(p -> !isIgnoredRelPath(p))
                .sorted()
                .toList();
        for (String relPath : sortedUntracked) {
            Path file = WorkspacePathUtils.resolveSafePath(workspaceDir, relPath);
            if (!Files.isRegularFile(file) || safeFileSize(file) > MAX_READ_FILE_BYTES) {
                continue;
            }
            String content = Files.readString(file, StandardCharsets.UTF_8);
            String[] lines = content.isEmpty() ? new String[0] : content.split("\\R", -1);
            if (!diffBuilder.isEmpty() && diffBuilder.charAt(diffBuilder.length() - 1) != '\n') {
                diffBuilder.append('\n');
            }
            diffBuilder.append("diff --git a/").append(relPath).append(" b/").append(relPath).append('\n')
                    .append("new file mode 100644\n")
                    .append("--- /dev/null\n")
                    .append("+++ b/").append(relPath).append('\n')
                    .append("@@ -0,0 +1,").append(lines.length).append(" @@\n");
            for (String line : lines) {
                diffBuilder.append('+').append(line).append('\n');
            }
        }
    }

    /**
     * 计算任务净 Diff 的对比基准提交：
     * 1) 处于 {@code MERGING} 态时以 {@code MERGE_HEAD}（最新远端基线）为基准；
     * 2) {@code origin/<baseBranch>} 已合入 HEAD 时以 {@code origin/<baseBranch>} 为基准；
     * 3) 否则以 {@code merge-base(HEAD, origin/<baseBranch>)} 为基准（无远端引用时回退 HEAD）。
     *
     * @param repository JGit 仓库实例
     * @param baseBranch 目标基线分支名
     * @return 基准提交 ObjectId（解析失败时返回 null）
     */
    private ObjectId resolveNetDiffBaseCommit(org.eclipse.jgit.lib.Repository repository, String baseBranch) {
        try {
            List<ObjectId> mergeHeads = repository.readMergeHeads();
            if (mergeHeads != null && !mergeHeads.isEmpty()) {
                return mergeHeads.getFirst();
            }
            ObjectId headId = repository.resolve("HEAD");
            if (headId == null) {
                return null;
            }
            ObjectId originBaseId = (baseBranch != null && !baseBranch.isBlank())
                    ? repository.resolve("refs/remotes/origin/" + baseBranch)
                    : null;
            if (originBaseId == null) {
                return headId;
            }
            try (RevWalk revWalk = new RevWalk(repository)) {
                RevCommit headCommit = revWalk.parseCommit(headId);
                RevCommit originCommit = revWalk.parseCommit(originBaseId);
                if (revWalk.isMergedInto(originCommit, headCommit)) {
                    return originBaseId;
                }
            }
            try (RevWalk mergeBaseWalk = new RevWalk(repository)) {
                mergeBaseWalk.setRevFilter(RevFilter.MERGE_BASE);
                mergeBaseWalk.markStart(mergeBaseWalk.parseCommit(headId));
                mergeBaseWalk.markStart(mergeBaseWalk.parseCommit(originBaseId));
                RevCommit base = mergeBaseWalk.next();
                return base != null ? base.getId() : headId;
            }
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * 确保目标本地 Git 仓库已配置确定性的提交者姓名与邮箱，防止 JGit 合并提交在无全局 gitconfig 的容器中失败。
     *
     * @param repository JGit 仓库实例
     * @throws IOException 保存配置失败时抛出
     */
    private void ensureLocalGitIdentity(org.eclipse.jgit.lib.Repository repository) throws IOException {
        StoredConfig config = repository.getConfig();
        if (config.getString("user", null, "name") == null) {
            config.setString("user", null, "name", HELIX_GIT_AUTHOR_NAME);
        }
        if (config.getString("user", null, "email") == null) {
            config.setString("user", null, "email", HELIX_GIT_AUTHOR_EMAIL);
        }
        config.save();
    }

    /**
     * 从 JGit {@link MergeResult} 中提取去重排序后的冲突或阻断文件路径列表。
     *
     * @param mergeResult JGit 合并执行结果
     * @return 规范化后的冲突文件路径列表
     */
    private List<String> extractConflictFiles(MergeResult mergeResult) {
        // 去重有序汇总冲突与失败路径集合
        TreeSet<String> files = new TreeSet<>();
        if (mergeResult.getConflicts() != null) {
            for (String path : mergeResult.getConflicts().keySet()) {
                files.add(path.replace('\\', '/'));
            }
        }
        if (mergeResult.getFailingPaths() != null) {
            for (String path : mergeResult.getFailingPaths().keySet()) {
                files.add(path.replace('\\', '/'));
            }
        }
        return new ArrayList<>(files);
    }

    /**
     * 彻底中止未完成的冲突合并状态并将索引与工作区硬回滚至指定干净提交。
     *
     * @param git         JGit 实例
     * @param resetTarget 回滚目标提交 ID
     */
    private void abortAndResetHard(Git git, ObjectId resetTarget) {
        try {
            org.eclipse.jgit.lib.Repository repo = git.getRepository();
            repo.writeMergeCommitMsg(null);
            repo.writeMergeHeads(null);
            git.reset()
                    .setMode(ResetCommand.ResetType.HARD)
                    .setRef(resetTarget.getName())
                    .call();
        } catch (Exception ex) {
            log.warn("回滚冲突合并工作区失败: {}", ex.getMessage());
        }
    }

    /**
     * 遍历远端基线领先于源任务分支的提交历史（最多 {@value #MAX_UPSTREAM_INTENT_COMMITS} 条），组装双边意图上下文摘要。
     *
     * @param repository   子任务 JGit 仓库实例
     * @param remoteBaseId 远端基线最新提交 ID
     * @param sourceHeadId 源任务分支当前 HEAD 提交 ID
     * @return Markdown 格式的上游领先提交意图与精简 Diff 摘要
     */
    private String buildUpstreamLeadingCommitsSummary(org.eclipse.jgit.lib.Repository repository,
                                                      ObjectId remoteBaseId,
                                                      ObjectId sourceHeadId) {
        StringBuilder sb = new StringBuilder();
        // 已累计写入的 Diff 摘要字符数计数器（用于受控截断）
        int diffBudgetUsed = 0;
        // 已遍历的上游领先提交计数
        int commitCount = 0;
        try (RevWalk revWalk = new RevWalk(repository);
             ObjectReader reader = repository.newObjectReader()) {
            revWalk.markStart(revWalk.parseCommit(remoteBaseId));
            revWalk.markUninteresting(revWalk.parseCommit(sourceHeadId));
            for (RevCommit commit : revWalk) {
                if (commitCount >= MAX_UPSTREAM_INTENT_COMMITS) {
                    break;
                }
                commitCount++;
                String shortSha = commit.getName().substring(0, Math.min(8, commit.getName().length()));
                String author = commit.getAuthorIdent() != null ? commit.getAuthorIdent().getName() : "unknown";
                String msg = commit.getFullMessage() != null ? commit.getFullMessage().trim() : "";
                CommitDiffAnalysis analysis = analyzeCommitDiff(repository, reader, commit);
                sb.append("- `").append(shortSha).append("` (").append(author).append("): ")
                        .append(msg.replace("\n", " ")).append("\n");
                if (!analysis.changedFiles().isEmpty()) {
                    sb.append("  变更文件: ").append(String.join(", ", analysis.changedFiles())).append("\n");
                }
                if (analysis.unifiedDiffSummary() != null && !analysis.unifiedDiffSummary().isBlank()
                        && diffBudgetUsed < MAX_UPSTREAM_DIFF_CHARS) {
                    int remaining = MAX_UPSTREAM_DIFF_CHARS - diffBudgetUsed;
                    String snippet = analysis.unifiedDiffSummary().length() > remaining
                            ? analysis.unifiedDiffSummary().substring(0, remaining) + "\n...[truncated]"
                            : analysis.unifiedDiffSummary();
                    diffBudgetUsed += snippet.length();
                    sb.append("```diff\n").append(snippet).append("\n```\n");
                }
            }
        } catch (Exception ex) {
            log.warn("提取远端基线领先提交意图失败: {}", ex.getMessage());
        }
        return sb.isEmpty() ? "（未能提取远端基线领先提交记录）" : sb.toString();
    }

    /**
     * 将任务隔离工作区中的单个文件恢复至 HEAD 基线状态（若为新增未跟踪文件则直接删除）。
     *
     * @param workspaceDir 任务工作区根目录
     * @param relativePath 目标文件相对路径
     * @return 回滚结果说明文本
     */
    public String revertFileInWorkspace(Path workspaceDir, String relativePath) {
        Path target = WorkspacePathUtils.resolveSafePath(workspaceDir, relativePath);
        String normalizedRel = workspaceDir.toAbsolutePath().normalize()
                .relativize(target).toString().replace('\\', '/');
        try (Git git = Git.open(workspaceDir.toFile())) {
            org.eclipse.jgit.api.Status status = git.status().call();
            if (status.getUntracked().contains(normalizedRel)) {
                Files.deleteIfExists(target);
                return "已删除未跟踪的新增文件: " + normalizedRel;
            }
            git.checkout()
                    .setStartPoint("HEAD")
                    .addPath(normalizedRel)
                    .call();
            return "已回滚文件至 HEAD 基线版本: " + normalizedRel;
        } catch (Exception ex) {
            throw new HelixBaseException(ResultEnum.FAILURE, "回滚文件失败: " + ex.getMessage());
        }
    }

    /**
     * 清理任务隔离工作区目录（用于测试或废弃任务回收）。
     *
     * @param workspaceDir 任务工作区根目录
     */
    public void deleteTaskWorkspace(Path workspaceDir) {
        deleteDirectoryQuietly(workspaceDir);
    }

    /**
     * 判断文件扩展名是否属于允许全文检索的源码或配置文件类型。
     *
     * @param path 目标文件路径
     * @return 是否可参与全文检索
     */
    private boolean isSearchableFile(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : SEARCHABLE_EXTENSIONS) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }
}
