package com.sunnydoll.helix.pojo.model.result.eval;

import java.util.List;
import java.util.Map;

/**
 * 可用基准评测数据集文件元信息响应视图（供前端 {@code /eval} 评测页下拉展示）。
 *
 * @param datasetPath    数据集相对路径（如 {@code java-maintenance-bench.json}）
 * @param caseCount      包含的评测用例总数
 * @param categoryCounts 按缺陷/任务类别统计的用例分布（类别名 -> 数量）
 * @param sampleCaseIds  前若干条代表性用例编号列表
 */
public record EvalDatasetInfoResult(
        /** 数据集相对路径 */
        String datasetPath,
        /** 包含的评测用例总数 */
        int caseCount,
        /** 各类别用例数量分布（类别名 -> 用例数） */
        Map<String, Integer> categoryCounts,
        /** 代表性用例编号样例列表 */
        List<String> sampleCaseIds
) {
}
