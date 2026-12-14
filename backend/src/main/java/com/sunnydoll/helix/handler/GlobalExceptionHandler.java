package com.sunnydoll.helix.handler;

import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局 REST 异常拦截处理器：将业务异常、参数校验异常、安全异常与未知异常统一转换为标准 {@link CommonResult} 响应。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理主动抛出的业务异常，按枚举定义的 HTTP 状态码与业务码返回响应（可附带额外详情 data）。
     *
     * @param ex 业务异常实例
     * @return 标准错误响应实体
     */
    @ExceptionHandler(HelixBaseException.class)
    public ResponseEntity<CommonResult<Object>> handleBusiness(HelixBaseException ex) {
        ResultEnum resultEnum = ex.getCode();
        return ResponseEntity.status(resultEnum.getHttpStatus())
                .body(CommonResult.fail(resultEnum, ex.getMessage(), ex.getData()));
    }

    /**
     * 处理 Jakarta Bean Validation 请求体参数校验失败异常，拼接所有字段错误明细。
     *
     * @param ex 参数校验异常
     * @return HTTP 400 标准错误响应实体
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<CommonResult<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(ResultEnum.INVALID_PARAM.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.INVALID_PARAM, msg));
    }

    /**
     * 处理 Spring Security 认证失败异常，映射为令牌错误状态码。
     *
     * @param ex 认证异常
     * @return HTTP 401 标准错误响应实体
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<CommonResult<Void>> handleAuth(AuthenticationException ex) {
        return ResponseEntity.status(ResultEnum.TOKEN_WRONG.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.TOKEN_WRONG, ex.getMessage()));
    }

    /**
     * 处理方法级鉴权（如 {@code @PreAuthorize}）拒绝访问异常。
     *
     * @param ex 权限不足异常
     * @return HTTP 403 标准错误响应实体
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<CommonResult<Void>> handleDenied(AccessDeniedException ex) {
        return ResponseEntity.status(ResultEnum.PERMISSION_DENIED.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.PERMISSION_DENIED));
    }

    /**
     * 兜底拦截未预期的服务端异常，记录完整堆栈并对外隐藏内部细节。
     *
     * @param ex 未捕获异常
     * @return HTTP 500 标准错误响应实体
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<CommonResult<Void>> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(ResultEnum.FAILURE.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.FAILURE, "系统内部异常，请查看服务日志"));
    }

    /**
     * 将单个字段校验错误格式化为 {@code field: message} 可读文本。
     *
     * @param err 字段校验错误对象
     * @return 格式化后的错误文案
     */
    private String formatFieldError(FieldError err) {
        return err.getField() + ": " + (err.getDefaultMessage() != null ? err.getDefaultMessage() : "invalid");
    }
}
