package com.example.custody.network;

public class RpcTransportException extends RuntimeException {
    private final String code;

    public RpcTransportException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
