package kr.co.mate.mate_api.global.exception;

import lombok.Getter;

@Getter
public class MateException extends RuntimeException {
    private final ErrorCode errorCode;

    public MateException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public MateException(ErrorCode errorCode, String detail) {
        super(detail);
        this.errorCode = errorCode;
    }
}
