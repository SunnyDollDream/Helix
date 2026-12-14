package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunnydoll.helix.pojo.model.resultEnum.RoleEnum;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统用户账号与每日 Token 额度持久化实体（对应 {@code sys_user} 表）。
 */
@Data
@TableName("sys_user")
public class SysUser {

    /** 主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录用户名（唯一） */
    private String username;

    /** BCrypt 加密后的密码哈希 */
    private String passwordHash;

    /** 团队协作展示昵称 */
    private String nickname;

    /** 用户角色编码（ADMIN / MEMBER） */
    private String role;

    /** 账号启用状态（true 启用，false 禁用） */
    private Boolean enabled;

    /** 成员每日 Token 额度上限（-1 表示不限） */
    private Long dailyTokenLimit;

    /** 管理员最近一次手动重置今日额度的时间戳（统计起点取 max(今日0点, 本字段)） */
    private LocalDateTime quotaResetAt;

    /** 创建该账号的管理员 ID（系统引导创建的初始 Admin 为 null） */
    private Long createdBy;

    /** 账号创建时间 */
    private LocalDateTime createdAt;

    /** 账号最近更新时间 */
    private LocalDateTime updatedAt;

    /**
     * 判断当前用户是否为系统管理员角色。
     *
     * @return true 表示 ADMIN 角色
     */
    public boolean isAdmin() {
        return RoleEnum.ADMIN.name().equalsIgnoreCase(this.role);
    }
}
