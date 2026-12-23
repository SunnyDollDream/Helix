package com.sunnydoll.helix.pojo.model.result.index;

/**
 * Git 历史文件共变关联项视图（附带目标共变文件的演进热度指标）。
 *
 * @param relatedFile        与源查询文件在历史提交中共变的关联文件相对路径
 * @param cochangeCount      两者共同修改的历史次数
 * @param confidence         条件共变置信度 {@code P(relatedFile | sourceFile)}
 * @param targetCommitCount  关联文件的历史总提交次数
 * @param targetBugfixCount  关联文件的历史 Bugfix 提交次数
 * @param targetHotspotScore 关联文件的归一化演进热点评分
 */
public record GitCochangeItemResult(
        /** 关联共变文件相对路径 */
        String relatedFile,
        /** 两者共同修改的历史次数 */
        int cochangeCount,
        /** 条件共变置信度 P(relatedFile | sourceFile) */
        double confidence,
        /** 关联文件的历史总提交次数 */
        int targetCommitCount,
        /** 关联文件的历史 Bugfix 提交次数 */
        int targetBugfixCount,
        /** 关联文件的归一化演进热点评分 */
        double targetHotspotScore
) {
}
