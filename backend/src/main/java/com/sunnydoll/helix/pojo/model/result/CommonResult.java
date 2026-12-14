package com.sunnydoll.helix.pojo.model.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * REST 接口统一响应封装体（在 Service 层构造，Controller 层直接透传返回）。
 *
 * @param <T> 业务数据载荷类型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CommonResult<T> implements Serializable {

    /** 业务状态码（"00000" 表示成功，其余定义见 {@link ResultEnum}） */
    private String code;

    /** 响应提示信息 */
    private String message;

    /** 响应业务数据（为 null 时序列化自动省略） */
    private T data;

    /**
     * 构造无载荷的成功响应。
     *
     * @param <T> 载荷类型
     * @return 成功响应对象
     */
    public static <T> CommonResult<T> success() {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), ResultEnum.SUCCESS.getMessage(), null);
    }

    /**
     * 构造携带业务数据的成功响应。
     *
     * @param data 业务数据
     * @param <T>  载荷类型
     * @return 成功响应对象
     */
    public static <T> CommonResult<T> success(T data) {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), ResultEnum.SUCCESS.getMessage(), data);
    }

    /**
     * 构造携带自定义提示与业务数据的成功响应。
     *
     * @param message 自定义提示语
     * @param data    业务数据
     * @param <T>     载荷类型
     * @return 成功响应对象
     */
    public static <T> CommonResult<T> success(String message, T data) {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), message, data);
    }

    /**
     * 构造携带自定义提示与附加数据的失败响应。
     *
     * @param resultEnum 业务错误枚举
     * @param message    自定义错误提示（为空时回退枚举默认提示）
     * @param data       附加错误上下文数据（如冲突任务 ID、超额用量明细）
     * @param <T>        载荷类型
     * @return 失败响应对象
     */
    public static <T> CommonResult<T> fail(ResultEnum resultEnum, String message, T data) {
        String msg = (message != null && !message.isBlank()) ? message : resultEnum.getMessage();
        return new CommonResult<>(resultEnum.getCode(), msg, data);
    }

    /**
     * 构造携带自定义提示的失败响应。
     *
     * @param resultEnum 业务错误枚举
     * @param message    错误提示语
     * @param <T>        载荷类型
     * @return 失败响应对象
     */
    public static <T> CommonResult<T> fail(ResultEnum resultEnum, String message) {
        return fail(resultEnum, message, null);
    }

    /**
     * 使用错误枚举默认提示构造失败响应。
     *
     * @param resultEnum 业务错误枚举
     * @param <T>        载荷类型
     * @return 失败响应对象
     */
    public static <T> CommonResult<T> fail(ResultEnum resultEnum) {
        return fail(resultEnum, resultEnum.getMessage(), null);
    }
}
