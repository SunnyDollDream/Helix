package com.sunnydoll.helix.pojo.model.result.repo;

/**
 * 仓库单文件内容读取视图。
 *
 * @param path       仓库内相对路径（统一正斜杠）
 * @param content    文件 UTF-8 文本内容
 * @param totalLines 文件总行数
 */
public record FileContentResult(
        /** 仓库内相对路径（统一正斜杠） */
        String path,
        /** 文件 UTF-8 文本内容 */
        String content,
        /** 文件总行数 */
        int totalLines
) {
}
