package com.ainodes.platform.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Account + trusted-client quotas protect both known and unknown identities. Redis outage fails closed. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+15)
public class AuthAttemptFilter extends OncePerRequestFilter {
    private static final Set<String> ROUTES=Set.of("/api/auth/login","/api/auth/register","/api/auth/password/forgot","/api/auth/password/reset","/api/auth/reauthenticate");
    private static final DefaultRedisScript<Long> COUNT=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],ARGV[1]) end; return n",Long.class);
    private final StringRedisTemplate redis; private final ObjectMapper json; private final TrustedClientAddress addresses;
    public AuthAttemptFilter(StringRedisTemplate redis,ObjectMapper json,TrustedClientAddress addresses){this.redis=redis;this.json=json;this.addresses=addresses;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        if(!"POST".equals(request.getMethod())||!ROUTES.contains(request.getServletPath())){chain.doFilter(request,response);return;}
        byte[] bytes=request.getInputStream().readNBytes(8193);
        if(bytes.length>8192){error(response,413,"账户请求内容过大");return;}
        String identity;
        try { var body=json.readTree(bytes); identity=body==null?"":body.path("username").asText("").trim().toLowerCase(Locale.ROOT);
            if(identity.isEmpty())identity=body==null?"":body.path("token").asText("");
            if(identity.isEmpty())identity=Objects.toString(request.getHeader("Authorization"),"anonymous");
        } catch(Exception malformed){error(response,400,"请求格式无效");return;}
        String route=request.getServletPath().substring("/api/auth/".length());
        String accountKey="cowoker:auth-attempt:"+route+":identity:"+digest(identity);
        String ipKey="cowoker:auth-attempt:"+route+":client:"+digest(addresses.resolve(request));
        try{
            String failed=redis.opsForValue().get(accountKey+":failed");
            Long account=redis.execute(COUNT,List.of(accountKey),"600"),ip=redis.execute(COUNT,List.of(ipKey),"60");
            if(account==null||ip==null)throw new IllegalStateException("Missing limiter response");
            if(account>40||ip>120||failed!=null&&Long.parseLong(failed)>=10){response.setHeader("Retry-After","600");error(response,429,"账户操作过于频繁，请稍后再试");return;}
        }catch(Exception unavailable){error(response,503,"账户安全校验暂不可用，请稍后重试");return;}
        chain.doFilter(new ReplayedRequest(request,bytes),response);
        if(response.getStatus()>=400){try{redis.execute(COUNT,List.of(accountKey+":failed"),"600");}catch(Exception ignored){/* Subsequent authentication will fail closed while Redis is unavailable. */}}
    }
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception impossible){throw new IllegalStateException(impossible);}}
    private void error(HttpServletResponse response,int status,String message)throws IOException{response.setStatus(status);response.setContentType("application/json;charset=UTF-8");response.setHeader("Cache-Control","no-store");json.writeValue(response.getWriter(),Map.of("error",message));}
    private static final class ReplayedRequest extends HttpServletRequestWrapper{
        private final byte[] body;ReplayedRequest(HttpServletRequest request,byte[] body){super(request);this.body=body;}
        @Override public ServletInputStream getInputStream(){var stream=new ByteArrayInputStream(body);return new ServletInputStream(){public int read(){return stream.read();}public boolean isFinished(){return stream.available()==0;}public boolean isReady(){return true;}public void setReadListener(ReadListener listener){throw new UnsupportedOperationException("Only synchronous authentication requests supported");}};}
        @Override public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));}
    }
}
