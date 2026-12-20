package com.morething.auth;

import java.nio.charset.StandardCharsets;

public final class BootstrapCredentials {
    private BootstrapCredentials() {}

    public static String problem(String username, String password) {
        if (username == null || !username.matches("[A-Za-z0-9_.-]{3,64}")) {
            return "MORETHING_BOOTSTRAP_USERNAME 必须为 3–64 位英文字母、数字、点、下划线或连字符";
        }
        if (!validPassword(password)) {
            return "MORETHING_BOOTSTRAP_PASSWORD 不能全为空白，必须至少 6 个字符且不超过 72 个 UTF-8 字节";
        }
        return null;
    }

    static boolean validPassword(String password) {
        return password != null && !password.isBlank() && password.codePointCount(0, password.length()) >= 6
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
