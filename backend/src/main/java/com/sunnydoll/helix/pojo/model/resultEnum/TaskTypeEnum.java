package com.sunnydoll.helix.pojo.model.resultEnum;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 维护任务类型枚举。
 */
@Getter
@RequiredArgsConstructor
public enum TaskTypeEnum {
    /** 仅定位根因与影响链，不修改代码 */
    DIAGNOSE_ONLY("仅定位根因"),
    /** 单元测试生成或修复 */
    TEST_GEN("单元测试生成"),
    /** 缺陷自动定位、修复与沙箱验证闭环 */
    AUTO_REPAIR("缺陷自动修复"),
    /** 多分支合并冲突智能消解子任务 */
    CONFLICT_RESOLVE("合并冲突智能消解");

    /** 任务类型中文名称 */
    private final String label;
}
