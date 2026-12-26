package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 单条基准评测用例执行结果实体（映射 {@code eval_case_result} 表）。
 */
@Data
@TableName("eval_case_result")
public class EvalCaseResult {

    /** 用例结果主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属评测批次 ID */
    private Long evalRunId;

    /** 基准用例编号（如 BENCH-001） */
    private String caseId;

    /** 本用例对应的维护任务 ID（可用于回放全链路 Trace） */
    private Long taskId;

    /** 真实缺陷文件是否命中检索/诊断 Top-5 候选文件 */
    private Boolean fileHitTop5;

    /** 沙箱编译校验是否通过 */
    private Boolean compilePassed;

    /** 沙箱单元测试是否全部通过 */
    private Boolean testsPassed;

    /** 本用例最终是否达到 COMPLETED 完成态 */
    private Boolean taskCompleted;

    /** 测试失败触发的额外自动修复轮次（首轮即通过为 0） */
    private Integer repairRounds;

    /** 本用例消耗的累计总 Token 数 */
    private Long totalTokens;

    /** 本用例端到端执行耗时（毫秒） */
    private Long durationMs;

    /** 详细评测归因 JSON（含命中 Top-5 文件、变更文件及异常信息） */
    private String detailJson;
}
