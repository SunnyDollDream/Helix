package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Git 提交历史文件有向共变关系实体（对应 {@code code_git_cochange} 表）。
 */
@Data
@TableName("code_git_cochange")
public class CodeGitCochange {

    /** 共变记录主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 源变更文件相对路径（条件概率分母侧 A） */
    private String fileA;

    /** 伴随共变文件相对路径（条件概率目标侧 B） */
    private String fileB;

    /** A 与 B 在同一次提交中共同变更的历史次数 */
    private Integer cochangeCount;

    /** 条件共变置信度 {@code P(B|A) = cochangeCount / commitCount(A)} */
    private BigDecimal confidence;
}
