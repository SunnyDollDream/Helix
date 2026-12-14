package com.sunnydoll.helix.pojo.model.resultEnum;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 统一业务响应状态码枚举（同步映射对应 HTTP 状态码）。
 */
@Getter
@RequiredArgsConstructor
public enum ResultEnum {
    /** 请求正常 */
    SUCCESS("00000", HttpStatus.OK, "请求正常"),
    /** 系统内部或通用失败 */
    FAILURE("A1000", HttpStatus.INTERNAL_SERVER_ERROR, "请求失败"),
    /** 请求参数不合法 */
    INVALID_PARAM("C0100", HttpStatus.BAD_REQUEST, "无效的参数"),
    /** 目标资源不存在 */
    NOT_FOUND("C0404", HttpStatus.NOT_FOUND, "资源不存在"),
    /** 资源冲突（如用户名重复） */
    CONFLICT("C0408", HttpStatus.CONFLICT, "资源冲突"),
    /** 同仓库同 Issue 已存在运行中任务（防撞车拦截） */
    ISSUE_TASK_RUNNING("C0409", HttpStatus.CONFLICT, "该 Issue 已有运行中的任务"),
    /** 推送前合并预检发现与最新基线存在代码冲突 */
    MERGE_CONFLICT("C0410", HttpStatus.CONFLICT, "任务分支与最新远端基线存在合并冲突"),
    /** 成员当日已结算 Token 达到上限 */
    QUOTA_EXCEEDED("C0429", HttpStatus.TOO_MANY_REQUESTS, "今日 Token 额度已用完，请联系管理员重置"),
    /** 认证失败或 JWT 已过期 */
    TOKEN_WRONG("D0400", HttpStatus.UNAUTHORIZED, "认证失败或 Token 已过期"),
    /** 未登录或缺少认证令牌 */
    TOKEN_NULL("D0500", HttpStatus.UNAUTHORIZED, "未登录或 Token 不存在"),
    /** 当前角色无权限执行该操作 */
    PERMISSION_DENIED("D0403", HttpStatus.FORBIDDEN, "无权限执行该操作");

    /** 业务状态码字符串 */
    private final String code;

    /** 映射的 HTTP 响应状态码 */
    private final HttpStatus httpStatus;

    /** 默认中文提示信息 */
    private final String message;
}
