package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 仓库自学习业务关键词—代码标识符簇映射表实体（对应 {@code repo_keyword_mapping}）。
 */
@Data
@TableName("repo_keyword_mapping")
public class RepoKeywordMapping {

    /** 映射词簇主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 同义业务关键词 JSON 数组（长度>=2，单簇上限 15 个） */
    private String keywordsJson;

    /** 强相关代码标识符 JSON 数组（单簇上限 15 个） */
    private String identifiersJson;

    /** 词簇来源类型（AUTO_LEARNED / MANUAL） */
    private String sourceType;

    /** 最近一次贡献或验证该词簇的任务 ID（人工新建时可为 null） */
    private Long sourceTaskId;

    /** 检索阶段命中并注入的累计次数 */
    private Integer hitCount;

    /** 经沙箱验证通过或人工确认的累计次数 */
    private Integer verifiedCount;

    /** 记录创建时间 */
    private LocalDateTime createdAt;

    /** 记录最近更新时间 */
    private LocalDateTime updatedAt;
}
