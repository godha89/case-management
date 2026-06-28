package com.casemanagement.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

/**
 * Servlet filter that runs on every inbound request and seeds the MDC with
 * fields that appear on every subsequent log line produced during that request.
 *
 * Fields injected:
 *   correlationId – taken from X-Correlation-ID header or auto-generated.
 *                   Returned in the response header so callers can correlate.
 *   caseId        – extracted from the URI path when present (/cases/{caseId}/…)
 *   customerId    – extracted from X-Customer-ID header when supplied
 *   httpMethod    – GET / POST / PATCH / …
 *   requestUri    – the raw request path
 *
 * Micrometer Tracing additionally injects traceId and spanId into the MDC
 * automatically; those appear in logs alongside these fields.
 *
 * Because virtual threads are enabled, each request runs on its own carrier
 * thread — MDC state (which is ThreadLocal) is safe and isolated.
 */
@Slf4j
@Component
@Order(1)   // run before Spring Security or any other filter
public class CorrelationFilter implements Filter {

    private static final String CORRELATION_HEADER = "X-Correlation-ID";
    private static final String CUSTOMER_HEADER    = "X-Customer-ID";

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
        throws IOException, ServletException {

        HttpServletRequest  request  = (HttpServletRequest)  req;
        HttpServletResponse response = (HttpServletResponse) res;

        String correlationId = request.getHeader(CORRELATION_HEADER);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }

        String customerId = request.getHeader(CUSTOMER_HEADER);
        String caseId     = extractCaseId(request.getRequestURI());

        // ── Populate MDC ─────────────────────────────────────────────────────
        MDC.put("correlationId", correlationId);
        MDC.put("httpMethod",    request.getMethod());
        MDC.put("requestUri",    request.getRequestURI());
        if (customerId != null) MDC.put("customerId", customerId);
        if (caseId     != null) MDC.put("caseId",     caseId);

        // Echo the correlation ID back so API callers can trace their request
        response.setHeader(CORRELATION_HEADER, correlationId);

        long start = System.currentTimeMillis();
        try {
            chain.doFilter(req, res);
        } finally {
            long elapsed = System.currentTimeMillis() - start;
            MDC.put("httpStatus",   String.valueOf(response.getStatus()));
            MDC.put("elapsedMs",    String.valueOf(elapsed));

            log.info("Request completed");

            // Always clear MDC — critical with virtual threads where the
            // underlying carrier thread may be reused.
            MDC.clear();
        }
    }

    /**
     * Extracts caseId from URIs like /api/v1/cases/42/status → "42"
     */
    private String extractCaseId(String uri) {
        if (uri == null) return null;
        String[] parts = uri.split("/");
        for (int i = 0; i < parts.length - 1; i++) {
            if ("cases".equals(parts[i])) {
                String next = parts[i + 1];
                if (next.matches("\\d+")) return next;
            }
        }
        return null;
    }
}
