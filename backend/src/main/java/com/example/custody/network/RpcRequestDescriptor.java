package com.example.custody.network;

import java.util.List;

public record RpcRequestDescriptor(
        List<String> methods,
        RpcMethodClass methodClass,
        boolean batch,
        boolean requiresArchive,
        boolean requiresDebug,
        boolean requiresWebSocket) {

    public String methodLabel() {
        return batch ? "batch:" + String.join(",", methods) : methods.get(0);
    }
}
