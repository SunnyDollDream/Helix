package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 全局运行时配置键值持久化实体（对应 {@code app_settings} 表）。
 */
@Data
@TableName("app_settings")
public class AppSetting {

    /** 配置键名（主键） */
    @TableId
    private String settingKey;

    /** 配置值（若 encrypted=true 则存储 AES-GCM 密文） */
    private String settingValue;

    /** 是否为加密存储的敏感配置（如 GitHub PAT） */
    private Boolean encrypted;

    /** 配置项中文说明 */
    private String description;

    /** 最近修改该配置的管理员 ID */
    private Long updatedBy;

    /** 最近更新时间 */
    private LocalDateTime updatedAt;
}
