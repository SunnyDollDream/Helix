package com.sunnydoll.helix.pojo.model.request.repo;

import jakarta.validation.constraints.NotBlank;

/**
 * 导入代码仓库请求体。
 *
 * @param repoUrl      仓库 Git Clone 地址，导入内置演示靶场时传 {@code LOCAL_DEMO}
 * @param name         可选自定义仓库展示名称（留空时从地址自动解析）
 * @param branch       可选默认分支名（留空时自动检测远端或本地默认分支）
 * @param platformType 可选托管平台类型（{@code LOCAL_DEMO} / {@code GITHUB} / {@code GITEE} / {@code GITLAB}，留空自动推断）
 */
public record ImportRepoRequest(
        /** 仓库 Git Clone 地址，导入内置演示靶场时传 LOCAL_DEMO */
        @NotBlank(message = "仓库地址不能为空（导入内置靶场请传 LOCAL_DEMO）") String repoUrl,
        /** 可选自定义仓库展示名称（留空时从地址自动解析） */
        String name,
        /** 可选默认分支名（留空时自动检测远端或本地默认分支） */
        String branch,
        /** 可选托管平台类型（LOCAL_DEMO / GITHUB / GITEE / GITLAB，留空自动推断） */
        String platformType
) {
}
