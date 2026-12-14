package com.sunnydoll.helix.pojo.model.result.repo;

import java.util.List;

/**
 * 仓库工作区文件树节点视图。
 *
 * @param name      当前文件或目录名称
 * @param path      相对于仓库根目录的路径（统一正斜杠）
 * @param directory 是否为目录节点
 * @param size      文件字节大小（目录固定为 0）
 * @param children  子节点列表（文件节点为空列表）
 */
public record FileTreeNodeResult(
        /** 当前文件或目录名称 */
        String name,
        /** 相对于仓库根目录的路径（统一正斜杠） */
        String path,
        /** 是否为目录节点 */
        boolean directory,
        /** 文件字节大小（目录固定为 0） */
        long size,
        /** 子节点列表（文件节点为空列表） */
        List<FileTreeNodeResult> children
) {
}
