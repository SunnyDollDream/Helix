package com.sunnydoll.helix.pojo.model.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CommonResult<T> implements Serializable {

    private String code;
    private String message;
    private T data;

    public static <T> CommonResult<T> success() {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), ResultEnum.SUCCESS.getMessage(), null);
    }

    public static <T> CommonResult<T> success(T data) {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), ResultEnum.SUCCESS.getMessage(), data);
    }

    public static <T> CommonResult<T> success(String message, T data) {
        return new CommonResult<>(ResultEnum.SUCCESS.getCode(), message, data);
    }

    public static <T> CommonResult<T> fail(ResultEnum resultEnum, String message, T data) {
        String msg = (message != null && !message.isBlank()) ? message : resultEnum.getMessage();
        return new CommonResult<>(resultEnum.getCode(), msg, data);
    }

    public static <T> CommonResult<T> fail(ResultEnum resultEnum, String message) {
        return fail(resultEnum, message, null);
    }

    public static <T> CommonResult<T> fail(ResultEnum resultEnum) {
        return fail(resultEnum, resultEnum.getMessage(), null);
    }
}
