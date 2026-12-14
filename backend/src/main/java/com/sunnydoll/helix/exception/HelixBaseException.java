package com.sunnydoll.helix.exception;

import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.Getter;

/**
 * 平台统一业务异常基类：携带标准业务错误枚举 {@link ResultEnum} 与可选扩展数据载荷，由 {@code GlobalExceptionHandler} 捕获并序列化返回。
 */
@Getter
public class HelixBaseException extends RuntimeException {

    /** 业务状态码与对应 HTTP 状态码枚举 */
    private final ResultEnum code;
    /** 可选错误扩展载荷（如超额时的用量明细、合并冲突文件列表等） */
    private final Object data;

    /**
     * 使用默认系统失败状态码构造业务异常。
     *
     * @param message 错误提示信息
     */
    public HelixBaseException(String message) {
        this(ResultEnum.FAILURE, message, null);
    }

    /**
     * 按业务状态码及其默认文案构造业务异常。
     *
     * @param code 业务状态码枚举
     */
    public HelixBaseException(ResultEnum code) {
        this(code, code.getMessage(), null);
    }

    /**
     * 按业务状态码与自定义文案构造业务异常。
     *
     * @param code    业务状态码枚举
     * @param message 自定义错误提示信息
     */
    public HelixBaseException(ResultEnum code, String message) {
        this(code, message, null);
    }

    /**
     * 按业务状态码、自定义文案与附加数据载荷构造业务异常。
     *
     * @param code    业务状态码枚举
     * @param message 自定义错误提示信息
     * @param data    附加错误详情载荷（可为 null）
     */
    public HelixBaseException(ResultEnum code, String message, Object data) {
        super(message);
        this.code = code;
        this.data = data;
    }
}
