package com.sunnydoll.helix.storage;

import com.sunnydoll.helix.annotation.RepoLock;
import com.sunnydoll.helix.annotation.RepoLock.LockType;
import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.model.result.repo.FileContentResult;
import com.sunnydoll.helix.pojo.model.result.repo.FileTreeNodeResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.util.WorkspacePathUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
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

    private static final Set<String> IGNORED_DIRS = Set.of(".git", "target", "node_modules", ".idea", ".mvn", "build");
    private static final long MAX_READ_FILE_BYTES = 1024L * 1024L; // 1MB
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
}
