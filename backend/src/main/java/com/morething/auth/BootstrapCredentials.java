package com.morething.auth;

import java.nio.charset.StandardCharsets;

public final class BootstrapCredentials {
    private BootstrapCredentials() {}

    public static String problem(String username, String password) {
        if (username == null || !username.matches("[A-Za-z0-9_.-]{3,64}")) {
            return "MORETHING_BOOTSTRAP_USERNAME 必须为 3–64 位英文字母、数字、点、下划线或连字符";
        }
        if (password == null || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return "MORETHING_BOOTSTRAP_PASSWORD 必须至少 12 个字符且不超过 72 个 UTF-8 字节";
        }
        return null;
    }
}
