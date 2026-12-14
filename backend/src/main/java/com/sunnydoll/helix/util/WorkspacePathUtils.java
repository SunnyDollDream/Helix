package com.sunnydoll.helix.util;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;

import java.nio.file.Path;

/**
 * 工作区路径安全护栏静态工具类，防止目录穿越（../）与越权读写 .git 目录。
 */
public final class WorkspacePathUtils {

    private WorkspacePathUtils() {
    }

    /**
     * 将相对路径解析到指定工作区根目录下，并严格校验不得越出根目录或访问 {@code .git} 目录。
     *
     * @param workspaceRoot 工作区根目录
     * @param relativePath  待访问的相对路径
     * @return 校验通过的规范化绝对路径
     */
    public static Path resolveSafePath(Path workspaceRoot, String relativePath) {
        if (workspaceRoot == null) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "工作区根目录不能为空");
        }
        if (relativePath == null || relativePath.isBlank()) {
            throw new HelixBaseException(ResultEnum.INVALID_PARAM, "文件路径不能为空");
        }
        // 统一将 Windows 反斜杠替换为正斜杠，并剥离前导斜杠防止被当作绝对路径覆盖根目录
        String cleaned = relativePath.replace('\\', '/').trim();
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        // normalize() 会折叠所有 ".." 与 "." 段，随后用 startsWith 判定是否逃逸出工作区根目录
        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(cleaned).normalize();
        if (!resolved.startsWith(normalizedRoot)) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "非法路径访问（禁止目录穿越）: " + relativePath);
        }
        // 禁止读取或篡改 .git 内部元数据（如 config 中可能含凭证或 hooks 脚本）
        Path rel = normalizedRoot.relativize(resolved);
        if (rel.getNameCount() > 0 && ".git".equals(rel.getName(0).toString())) {
            throw new HelixBaseException(ResultEnum.PERMISSION_DENIED, "禁止直接访问 .git 元数据目录");
        }
        return resolved;
    }
}
