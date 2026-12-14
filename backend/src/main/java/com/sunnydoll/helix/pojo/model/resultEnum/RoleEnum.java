package com.sunnydoll.helix.pojo.model.resultEnum;

/**
 * 系统用户角色枚举。
 */
public enum RoleEnum {
    /** 系统管理员：负责账号/额度管理、仓库导入删除、全局配置与批量评测 */
    ADMIN,
    /** 团队协作者：可浏览仓库与 Issue、发起维护任务、协作留言与操作自有任务 */
    MEMBER
}
