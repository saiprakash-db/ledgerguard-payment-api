package com.ledgerguard.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CorrelationIdFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationIdFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = RequestCorrelation.normalizeOrCreate(request.getHeader(RequestCorrelation.HEADER));
        String previous = MDC.get(RequestCorrelation.LOG_FIELD);
        MDC.put(RequestCorrelation.LOG_FIELD, id);
        response.setHeader(RequestCorrelation.HEADER, id);

        boolean escaped = true;
        try {
            chain.doFilter(request, response);
            escaped = false;
        } finally {
            LOG.atInfo()
                    .addKeyValue("http_method", request.getMethod())
                    .addKeyValue("http_status", escaped && !response.isCommitted() ? 500 : response.getStatus())
                    .log("HTTP request completed");
            if (previous == null) {
                MDC.remove(RequestCorrelation.LOG_FIELD);
            } else {
                MDC.put(RequestCorrelation.LOG_FIELD, previous);
            }
        }
    }
}
