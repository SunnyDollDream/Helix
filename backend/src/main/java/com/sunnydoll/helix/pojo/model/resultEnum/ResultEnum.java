package com.sunnydoll.helix.pojo.model.resultEnum;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ResultEnum {
    SUCCESS("00000", HttpStatus.OK, "请求正常"),
    FAILURE("A1000", HttpStatus.INTERNAL_SERVER_ERROR, "请求失败"),
    INVALID_PARAM("C0100", HttpStatus.BAD_REQUEST, "无效的参数"),
    NOT_FOUND("C0404", HttpStatus.NOT_FOUND, "资源不存在"),
    CONFLICT("C0408", HttpStatus.CONFLICT, "资源冲突"),
    ISSUE_TASK_RUNNING("C0409", HttpStatus.CONFLICT, "该 Issue 已有运行中的任务"),
    QUOTA_EXCEEDED("C0429", HttpStatus.TOO_MANY_REQUESTS, "今日 Token 额度已用完，请联系管理员重置"),
    TOKEN_WRONG("D0400", HttpStatus.UNAUTHORIZED, "认证失败或 Token 已过期"),
    TOKEN_NULL("D0500", HttpStatus.UNAUTHORIZED, "未登录或 Token 不存在"),
    PERMISSION_DENIED("D0403", HttpStatus.FORBIDDEN, "无权限执行该操作");

    private final String code;
    private final HttpStatus httpStatus;
    private final String message;
}
