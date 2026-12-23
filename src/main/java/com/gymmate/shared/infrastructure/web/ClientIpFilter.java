package com.gymmate.shared.infrastructure.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Makes {@code request.getRemoteAddr()} the visitor's own address, for rate limits and audit logs.
 *
 * <p>Production traffic goes visitor, Cloudflare, reverse proxy, this app. Tomcat has already
 * stepped back over the reverse proxy ({@code server.forward-headers-strategy=native}), which
 * leaves Cloudflare's address. Cloudflare always overwrites {@code CF-Connecting-IP} with the
 * visitor's address, so it is believed only when the request came from Cloudflare: anyone who
 * reaches the server directly could write whatever they like in it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClientIpFilter extends OncePerRequestFilter {

    static final String VISITOR_HEADER = "CF-Connecting-IP";

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F.]*:[0-9a-fA-F:.]*");

    private final List<IpAddressMatcher> cloudflare;

    public ClientIpFilter(@Value("${app.security.cloudflare-ranges:}") String[] cloudflareRanges) {
        this.cloudflare = Arrays.stream(cloudflareRanges).map(String::strip).filter(r -> !r.isEmpty())
                .map(IpAddressMatcher::new).toList();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String visitor = visitorBehindCloudflare(request);
        chain.doFilter(visitor == null ? request : new HttpServletRequestWrapper(request) {
            @Override
            public String getRemoteAddr() {
                return visitor;
            }

            @Override
            public String getRemoteHost() {
                return visitor;
            }
        }, response);
    }

    private String visitorBehindCloudflare(HttpServletRequest request) {
        String header = request.getHeader(VISITOR_HEADER);
        InetAddress peer = parse(request.getRemoteAddr());
        if (header == null || peer == null
                || cloudflare.stream().noneMatch(range -> range.matches(peer.getHostAddress()))) {
            return null;
        }
        InetAddress visitor = parse(header.strip());
        return visitor == null ? null : visitor.getHostAddress();
    }

    /** An IP address literal, or null. Never looks a name up in DNS. */
    private static InetAddress parse(String address) {
        if (address == null || !(IPV4.matcher(address).matches() || IPV6.matcher(address).matches())) {
            return null;
        }
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
