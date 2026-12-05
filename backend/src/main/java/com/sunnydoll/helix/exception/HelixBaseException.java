package com.sunnydoll.helix.exception;

import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import lombok.Getter;

@Getter
public class HelixBaseException extends RuntimeException {

    private final ResultEnum code;
    private final Object data;

    public HelixBaseException(String message) {
        this(ResultEnum.FAILURE, message, null);
    }

    public HelixBaseException(ResultEnum code) {
        this(code, code.getMessage(), null);
    }

    public HelixBaseException(ResultEnum code, String message) {
        this(code, message, null);
    }

    public HelixBaseException(ResultEnum code, String message, Object data) {
        super(message);
        this.code = code;
        this.data = data;
    }
}
