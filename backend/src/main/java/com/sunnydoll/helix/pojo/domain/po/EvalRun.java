package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 开源基准评测运行批次实体（映射 {@code eval_run} 表）。
 */
@Data
@TableName("eval_run")
public class EvalRun {

    /** 评测批次主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 评测批次名称 */
    private String name;

    /** 使用的基准评测集相对路径（位于 benchmarks 目录下） */
    private String datasetPath;

    /** 实验模式（BASELINE_LLM / BASELINE_SINGLE_AGENT / ABLATION_* / OURS） */
    private String experimentMode;

    /** 使用的模型档位预设（PRO / FLASH） */
    private String modelPreset;

    /** 批次执行状态（RUNNING / COMPLETED / FAILED） */
    private String status;

    /** 本批次计划评测的用例总数 */
    private Integer totalCases;

    /** 当前已完成评测的用例数量 */
    private Integer completedCases;

    /** 聚合评测指标 JSON（序列化自 EvalSummaryMetrics） */
    private String summaryJson;

    /** 触发本批次评测的管理员用户 ID */
    private Long triggeredBy;

    /** 评测开始时间 */
    private LocalDateTime startedAt;

    /** 评测结束时间 */
    private LocalDateTime finishedAt;
}
