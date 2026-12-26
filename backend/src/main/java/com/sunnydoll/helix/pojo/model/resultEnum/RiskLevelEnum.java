package com.sunnydoll.helix.pojo.model.resultEnum;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 演进感知风险门禁评定的修改风险等级枚举。
 */
@Getter
@RequiredArgsConstructor
public enum RiskLevelEnum {
    /** 低风险（自动放行进入实施闭环） */
    LOW("低风险"),
    /** 中风险（自动放行进入实施闭环） */
    MEDIUM("中风险"),
    /** 高风险（挂起至 WAITING_CONFIRMATION 等待人工审批） */
    HIGH("高风险");

    /** 风险等级中文描述 */
    private final String label;
}
