package com.ainodes.modules.scheduling.engine;

import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

public final class ProviderRetryPolicy {
    private ProviderRetryPolicy() {}
    public static final class Failed extends RuntimeException {
        public Failed(String code, Throwable cause) { super("模型请求结束："+code+"；自动尝试已停止，可查看运行记录后重新发起",cause); }
    }
    public static String code(Throwable error) {
        for(Throwable e=error;e!=null;e=e.getCause()) {
            if(e instanceof HttpStatusCodeException http) {
                int status=http.getStatusCode().value();
                if(status==429)return "RATE_LIMITED";
                if(status==401 || status==403)return "AUTHORIZATION_DENIED";
                if(status==408 || status==502 || status==503 || status==504)return "PROVIDER_UNAVAILABLE";
                return "PROVIDER_HTTP_"+status;
            }
            if(e instanceof ResourceAccessException) return "CONNECTION_ERROR";
            if(e.getCause()==e)break;
        }
        return "NON_RETRYABLE";
    }
    public static boolean retryable(Throwable error) {
        return java.util.Set.of("RATE_LIMITED","PROVIDER_UNAVAILABLE","CONNECTION_ERROR").contains(code(error));
    }
    public static boolean finalFailure(Throwable error) {
        for(Throwable e=error;e!=null;e=e.getCause()) {
            if(e instanceof Failed || e instanceof ExecutionAttemptService.Exhausted || e instanceof SecurityException || e instanceof IllegalArgumentException) return true;
            if(e.getCause()==e)break;
        }
        return false;
    }
}
