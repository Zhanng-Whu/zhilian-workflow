package com.ainodes.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.InetAddress;
import java.util.*;

/** Only a configured proxy may contribute forwarding headers; walk the chain from the server. */
@Component
public class TrustedClientAddress {
    private final List<String> proxies;
    public TrustedClientAddress(@Value("${web.trusted-proxies:}") String configured) {
        proxies=Arrays.stream(configured.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        for (String range:proxies) if (!validRange(range)) throw new IllegalArgumentException("可信代理配置须为IP或CIDR");
    }
    public String resolve(HttpServletRequest request) {
        String current=request.getRemoteAddr();
        String forwarded=request.getHeader("X-Forwarded-For");
        if (!trusted(current) || forwarded==null || forwarded.length()>2048) return current;
        String[] chain=forwarded.split(",");
        for (int i=chain.length-1; i>=0 && trusted(current); i--) {
            String candidate=chain[i].trim(); if (address(candidate)==null) break; current=candidate;
        }
        return current;
    }
    private boolean trusted(String address) { return proxies.stream().anyMatch(range -> contains(range,address)); }
    private static byte[] address(String value) {
        if(value==null || !value.matches("[0-9a-fA-F:.]+") || (!value.contains(":")&&!value.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) return null;
        try { return InetAddress.getByName(value).getAddress(); } catch(Exception ignored) { return null; }
    }
    private static boolean validRange(String range) {
        try { String[] pieces=range.split("/",-1); byte[] base=address(pieces[0]); return base!=null && pieces.length<=2 && (pieces.length==1 || Integer.parseInt(pieces[1])>=0 && Integer.parseInt(pieces[1])<=base.length*8); }
        catch(Exception ignored) { return false; }
    }
    private static boolean contains(String range,String candidate) {
        String[] pieces=range.split("/"); byte[] base=address(pieces[0]), value=address(candidate);
        if(base==null || value==null || base.length!=value.length) return false;
        int bits=pieces.length==1?base.length*8:Integer.parseInt(pieces[1]);
        for(int i=0;i<base.length;i++){ int width=Math.min(8,Math.max(0,bits-i*8)),mask=(0xff << (8-width))&0xff; if((base[i]&mask)!=(value[i]&mask))return false; }
        return true;
    }
}
