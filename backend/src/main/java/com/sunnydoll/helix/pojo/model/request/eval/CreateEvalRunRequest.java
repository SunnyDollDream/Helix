package com.sunnydoll.helix.pojo.model.request.eval;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 管理员触发批量基准评测对比实验或消融实验的请求参数。
 *
 * @param name           可选评测批次自定义名称（留空自动按模式与时间戳生成）
 * @param datasetPath    基准数据集文件名或相对路径（留空默认 {@code java-maintenance-bench.json}）
 * @param experimentMode 实验模式（{@code BASELINE_LLM} / {@code BASELINE_SINGLE_AGENT} / {@code ABLATION_*} / {@code OURS}）
 * @param modelPreset    可选模型档位预设（{@code PRO} / {@code FLASH}，留空读取系统默认）
 * @param repoId         可选目标代码仓库 ID（留空自动匹配最近已就绪的 {@code LOCAL_DEMO} 仓库）
 * @param maxCases       可选最大评测用例截断上限（如快速冒烟评测仅跑前 3 条，留空运行全部筛选用例）
 * @param caseIds        可选指定运行的用例 ID 白名单（留空表示按数据集顺序选取）
 */
public record CreateEvalRunRequest(
        /** 可选评测批次自定义名称 */
        String name,
        /** 基准评测数据集文件相对路径（默认 java-maintenance-bench.json） */
        String datasetPath,
        /** 实验模式枚举名（必填） */
        @NotBlank(message = "experimentMode 不能为空")
        String experimentMode,
        /** 可选模型档位预设（PRO / FLASH） */
        String modelPreset,
        /** 可选目标评测仓库 ID（留空自动匹配 LOCAL_DEMO） */
        Long repoId,
        /** 可选最大运行用例数上限 */
        Integer maxCases,
        /** 可选指定运行的用例编号白名单 */
        List<String> caseIds
) {
}
