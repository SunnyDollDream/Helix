package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 每轮修改/修复产生的代码补丁与沙箱验证快照表实体（对应 {@code task_patch_snapshot}）。
 */
@Data
@TableName("task_patch_snapshot")
public class TaskPatchSnapshot {

    /** 快照主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联维护任务 ID */
    private Long taskId;

    /** 修改/修复轮次编号（从 1 开始） */
    private Integer roundNo;

    /** 本轮工作区产出的 Unified Git Diff 全文 */
    private String diffContent;

    /** 本轮涉及修改的文件路径 JSON 数组 */
    private String changedFilesJson;

    /** 本轮 Maven 编译快检是否通过 */
    private Boolean compilePassed;

    /** 本轮执行的总测试用例数 */
    private Integer testsRun;

    /** 本轮通过的测试用例数 */
    private Integer testsPassed;

    /** 本轮失败或出错的测试用例数 */
    private Integer testsFailed;

    /** 结构化 VerificationReport JSON */
    private String testReportJson;

    /** 沙箱终端日志尾部裁剪文本 */
    private String sandboxLogTail;

    /** 快照创建时间 */
    private LocalDateTime createdAt;
}
