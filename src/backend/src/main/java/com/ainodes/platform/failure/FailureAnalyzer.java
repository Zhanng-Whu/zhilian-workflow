package com.ainodes.platform.failure;

import org.springframework.web.client.RestClientResponseException;

/**
 * 把底层异常翻译成「人能看懂的故障原因」。
 * 会先解开嵌套的 cause 链找到真正的根因，再按常见类别归类，给出可操作的提示。
 */
public final class FailureAnalyzer {

    private FailureAnalyzer() {}

    public static String describe(Throwable t) {
        if (t == null) return "未知错误";
        Throwable root = FailureRootCause.unwrap(t);
        String cls = root.getClass().getName();
        String msg = root.getMessage() == null ? "" : root.getMessage();
        String hay = (cls + " " + msg).toLowerCase();

        // HTTP 响应类错误（模型 Provider 返回 4xx/5xx）
        if (root instanceof RestClientResponseException re) {
            int code = re.getStatusCode().value();
            String body = FailureText.truncate(re.getResponseBodyAsString(), 300);
            if (code == 401 || code == 403)
                return "模型 API 鉴权失败（HTTP " + code + "）：请检查 AI_PROVIDER_API_KEY 是否有效且有权访问当前模型。" + FailureText.suffix(body);
            if (code == 429)
                return "触发限流（HTTP 429）：请求过于频繁或额度耗尽，请稍后重试。" + FailureText.suffix(body);
            if (code == 400)
                return "请求被拒绝（HTTP 400）：模型名或参数有误，请检查 AI Provider 的模型配置。" + FailureText.suffix(body);
            if (code == 404)
                return "接口/模型不存在（HTTP 404）：请检查模型名与接口地址。" + FailureText.suffix(body);
            if (code >= 500)
                return "模型服务端错误（HTTP " + code + "）：服务暂时不可用，请稍后重试。" + FailureText.suffix(body);
            return "模型接口返回 HTTP " + code + "。" + FailureText.suffix(body);
        }

        // TLS / 证书
        if (hay.contains("pkix") || hay.contains("certificate") || cls.contains("ssl") || cls.contains("CertPath"))
            return "TLS 证书校验失败：本地代理拦截了 HTTPS 流量。可设置 ai.provider.insecure-tls=true，或把代理 CA 导入 JVM 信任库。";

        // 超时
        if (root instanceof java.net.SocketTimeoutException || hay.contains("timed out") || hay.contains("timeout"))
            return "请求超时：模型接口长时间无响应或网络不通，可适当调大 ai.provider.timeout-ms 或检查网络。";

        // DNS / 连接
        if (root instanceof java.net.UnknownHostException)
            return "DNS 解析失败：无法解析模型 Provider 地址，请检查 ai.provider.base-url 和网络。";
        if (root instanceof java.net.ConnectException || hay.contains("connection refused") || hay.contains("connect timed out"))
            return "网络连接失败：无法连接到模型 Provider，请检查接口地址、网关状态和容器网络。";

        // 文件 / 权限
        if (root instanceof java.nio.file.AccessDeniedException)
            return "工作区文件权限不足：" + msg + "（容器内以 root 创建的文件，宿主机后端无权写入）。";
        if (root instanceof java.nio.file.NoSuchFileException)
            return "文件不存在：" + msg;
        if (cls.contains("ResourceAccessException"))
            return "网络访问异常：" + FailureText.truncate(msg, 300);

        // 兜底：根因类名 + 摘要
        String simple = root.getClass().getSimpleName();
        return simple + (msg.isBlank() ? "" : "：" + FailureText.truncate(msg, 400));
    }
}
