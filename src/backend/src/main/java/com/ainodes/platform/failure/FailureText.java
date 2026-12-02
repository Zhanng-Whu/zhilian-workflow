package com.ainodes.platform.failure;

final class FailureText {

    private FailureText() {}

    static String suffix(String body) {
        return body == null || body.isBlank() ? "" : "（返回：" + body + "）";
    }

    static String truncate(String s, int max) {
        if (s == null) return "";
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
