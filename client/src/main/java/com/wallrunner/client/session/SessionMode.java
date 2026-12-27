package com.wallrunner.client.session;

public enum SessionMode {
    SINGLE("single"),
    DEDICATED("dedicated"),
    RELAY_HOST("relay_host"),
    RELAY_GUEST("relay_guest");

    private final String rendererKey;

    SessionMode(String rendererKey) {
        this.rendererKey = rendererKey;
    }

    public String rendererKey() {
        return rendererKey;
    }
}
