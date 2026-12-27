package com.wallrunner.protocol;

/** 协议解析/校验异常：code 用于诊断，safeMessage 可安全返回给客户端。 */
public class ProtocolException extends RuntimeException {
    public static final String MESSAGE_TOO_LARGE = "MESSAGE_TOO_LARGE";
    public static final String INVALID_JSON = "INVALID_JSON";
    public static final String UNKNOWN_TYPE = "UNKNOWN_TYPE";
    public static final String MISSING_FIELD = "MISSING_FIELD";
    public static final String INVALID_FIELD = "INVALID_FIELD";
    public static final String LIMIT_EXCEEDED = "LIMIT_EXCEEDED";
    public static final String UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";

    private final String code;

    public ProtocolException(String code, String safeMessage) {
        super(safeMessage);
        this.code = code;
    }

    public ProtocolException(String code, String safeMessage, Throwable cause) {
        super(safeMessage, cause);
        this.code = code;
    }

    public String code() { return code; }
    public String safeMessage() { return getMessage(); }
}
