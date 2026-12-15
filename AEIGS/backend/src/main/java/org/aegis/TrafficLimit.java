package org.aegis;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class TrafficLimit extends OncePerRequestFilter {
    private final Map<String,Integer> counters=new HashMap<>();
    private long minute;
    private synchronized boolean allow(String address,boolean registration) {
        long current=System.currentTimeMillis()/60000;
        if(current!=minute) {counters.clear();minute=current;}
        String key=(registration?"register:":"api:")+address;
        if(!counters.containsKey(key) && counters.size()>=20000) return false;
        return counters.merge(key,1,Integer::sum)<=(registration?8:240);
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        if(request.getRequestURI().startsWith("/v1/") && !allow(request.getRemoteAddr(),request.getRequestURI().equals("/v1/devices"))) {
            response.setStatus(429); response.setHeader("Retry-After","60");
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"title\":\"Rate limit reached\",\"status\":429}");
            return;
        }
        chain.doFilter(request,response);
    }
}
