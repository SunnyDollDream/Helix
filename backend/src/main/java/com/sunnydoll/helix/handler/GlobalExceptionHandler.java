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

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(HelixBaseException.class)
    public ResponseEntity<CommonResult<Object>> handleBusiness(HelixBaseException ex) {
        ResultEnum resultEnum = ex.getCode();
        return ResponseEntity.status(resultEnum.getHttpStatus())
                .body(CommonResult.fail(resultEnum, ex.getMessage(), ex.getData()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<CommonResult<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(ResultEnum.INVALID_PARAM.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.INVALID_PARAM, msg));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<CommonResult<Void>> handleAuth(AuthenticationException ex) {
        return ResponseEntity.status(ResultEnum.TOKEN_WRONG.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.TOKEN_WRONG, ex.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<CommonResult<Void>> handleDenied(AccessDeniedException ex) {
        return ResponseEntity.status(ResultEnum.PERMISSION_DENIED.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.PERMISSION_DENIED));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<CommonResult<Void>> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(ResultEnum.FAILURE.getHttpStatus())
                .body(CommonResult.fail(ResultEnum.FAILURE, "系统内部异常，请查看服务日志"));
    }

    private String formatFieldError(FieldError err) {
        return err.getField() + ": " + (err.getDefaultMessage() != null ? err.getDefaultMessage() : "invalid");
    }
}
