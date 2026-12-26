package com.sunnydoll.helix.pojo.model.result.glossary;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 仓库业务关键词—代码标识符映射词簇视图。
 *
 * @param id            词簇主键 ID
 * @param repoId        所属仓库 ID
 * @param keywords      同义业务关键词列表
 * @param identifiers   强相关代码标识符列表
 * @param sourceType    来源类型（{@code AUTO_LEARNED} / {@code MANUAL}）
 * @param sourceTaskId  最近一次贡献或验证该词簇的任务 ID
 * @param hitCount      检索命中并注入的累计次数
 * @param verifiedCount 经沙箱验证通过或人工确认的累计次数
 * @param createdAt     创建时间
 * @param updatedAt     最近更新时间
 */
public record KeywordMappingResult(
        /** 词簇主键 ID */
        Long id,
        /** 所属仓库 ID */
        Long repoId,
        /** 同义业务关键词列表 */
        List<String> keywords,
        /** 强相关代码标识符列表 */
        List<String> identifiers,
        /** 来源类型（AUTO_LEARNED / MANUAL） */
        String sourceType,
        /** 最近一次贡献或验证该词簇的任务 ID */
        Long sourceTaskId,
        /** 检索命中并注入的累计次数 */
        int hitCount,
        /** 经沙箱验证通过或人工确认的累计次数 */
        int verifiedCount,
        /** 创建时间 */
        LocalDateTime createdAt,
        /** 最近更新时间 */
        LocalDateTime updatedAt
) {
}
