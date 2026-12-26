package com.sunnydoll.helix.pojo.model.request.glossary;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 仓库关键词—代码标识符映射词簇新增或编辑请求体。
 *
 * @param keywords    同义业务关键词列表（每词至少 2 个字符，如 {@code ["围栏", "栅栏", "边界"]}）
 * @param identifiers 强相关代码标识符列表（如 {@code ["Fence", "Distance", "isPointInPolygon"]}）
 */
public record SaveGlossaryMappingRequest(
        /** 同义业务关键词列表（每词至少 2 个字符） */
        @NotEmpty(message = "同义业务关键词列表不能为空")
        List<String> keywords,
        /** 强相关代码标识符列表 */
        @NotEmpty(message = "候选代码标识符列表不能为空")
        List<String> identifiers
) {
}
