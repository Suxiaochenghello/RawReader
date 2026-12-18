package com.rawreader.core.util;

public class RrpException extends Exception {
    private final int code;

    public RrpException(String message) {
        this(0, message);
    }

    public RrpException(int code, String message) {
        super(message);
        this.code = code;
    }

    public RrpException(String message, Throwable cause) {
        super(message, cause);
        this.code = 0;
    }

    public int getCode() {
        return code;
    }
}
