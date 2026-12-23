package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Git 文件演进热度与历史缺陷统计实体（对应 {@code code_file_evolution} 表）。
 */
@Data
@TableName("code_file_evolution")
public class CodeFileEvolution {

    /** 演进记录主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 文件相对路径（统一正斜杠） */
    private String filePath;

    /** 扫描窗口内的历史总提交次数 */
    private Integer commitCount;

    /** 命中缺陷修复规则的历史 Bugfix 提交次数 */
    private Integer bugfixCount;

    /** 归一化演进热点评分（0.0000 ~ 1.0000，综合变更频次与修复频次） */
    private BigDecimal hotspotScore;

    /** 最近一次修改该文件的 Commit SHA-1 哈希 */
    private String lastCommitHash;

    /** 最近一次修改该文件的提交说明摘要 */
    private String lastCommitMsg;

    /** 最近一次修改该文件的提交时间 */
    private LocalDateTime lastModifiedAt;
}
