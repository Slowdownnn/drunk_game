package com.tipsy.engine.common;

public class TipsyException extends RuntimeException {

    private final ErrorCode errorCode;

    public TipsyException(ErrorCode errorCode) {
        super(errorCode.defaultMessage());
        this.errorCode = errorCode;
    }

    public TipsyException(ErrorCode errorCode, String customMessage) {
        super(customMessage == null || customMessage.isBlank() ? errorCode.defaultMessage() : customMessage);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }
}
