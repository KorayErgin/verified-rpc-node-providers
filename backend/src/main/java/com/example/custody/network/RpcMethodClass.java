package com.example.custody.network;

public enum RpcMethodClass {
    READ_STABLE(true, true),
    READ_VOLATILE(true, true),
    EXPENSIVE_READ(true, false),
    BROADCAST(false, false),
    SUBSCRIPTION(false, false),
    NODE_ADMIN(false, false),
    UNSUPPORTED(false, false);

    private final boolean readOnly;
    private final boolean failoverSafe;

    RpcMethodClass(boolean readOnly, boolean failoverSafe) {
        this.readOnly = readOnly;
        this.failoverSafe = failoverSafe;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public boolean isFailoverSafe() {
        return failoverSafe;
    }
}
