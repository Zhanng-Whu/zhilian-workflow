package com.ainodes.modules.integration.xiaohongshu.application;

/** Applies only to read-only sync jobs, never publication or reply writes. */
public final class XiaohongshuReadFailurePolicy {
    private XiaohongshuReadFailurePolicy() {}
    public static boolean retryable(Throwable error) {
        java.util.Set<Throwable> seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for(Throwable cause=error;cause!=null&&seen.add(cause);cause=cause.getCause()) {
            if(cause instanceof TransientReadFailure || cause instanceof org.springframework.web.client.ResourceAccessException
                    || cause instanceof java.net.SocketTimeoutException || cause instanceof java.net.ConnectException
                    || cause instanceof java.net.UnknownHostException) return true;
            if(cause instanceof org.springframework.web.client.HttpStatusCodeException http) {
                int status=http.getStatusCode().value();return status==408||status>=500;
            }
        }
        return false;
    }
    public static long retrySeconds(int failures) { return failures==1?5:failures==2?15:0; }
    public static final class TransientReadFailure extends RuntimeException {
        public TransientReadFailure(String message) { super(message); }
    }
}
