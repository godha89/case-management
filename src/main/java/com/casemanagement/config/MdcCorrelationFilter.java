package com.casemanagement.config;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

/**
 * Servlet filter that runs on every request and populates the MDC
 * (Mapped Diagnostic Context) with correlation fields.
 *
 * Because these values are in the MDC, Logback automatically includes them in
 * every log line emitted anywhere in the call stack for that request —
 * controllers, services, repositories, even Hibernate.
 *
 * The fields are also written back as response headers so callers can
 * correlate their client logs with server logs.
 *
 * Field precedence for X-Request-Id:
 *   1. Header sent by caller (upstream gateway / load balancer)
 *   2. Header sent by client
 *   3. Generated UUID (fallback)
 */
@Slf4j
@Component
@Order(1)   // run before everything else
public class MdcCorrelationFilter implements Filter {

    private static final String REQUEST_ID_HEADER   = "X-Request-Id";
    private static final String TRACE_ID_HEADER     = "X-Trace-Id";

    private static final String MDC_REQUEST_ID   = "requestId";
    private static final String MDC_TRACE_ID     = "traceId";
    // caseId and customerId are injected by the service layer (see MdcService)

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
        throws IOException, ServletException {

        HttpServletRequest  request  = (HttpServletRequest)  req;
        HttpServletResponse response = (HttpServletResponse) res;

        String requestId = resolveRequestId(request);
        // traceId may already be set by Micrometer Tracing (Brave/OTEL).
        // We only set it if not already present.
        String traceId = request.getHeader(TRACE_ID_HEADER);

        try {
            MDC.put(MDC_REQUEST_ID, requestId);
            if (traceId != null) MDC.put(MDC_TRACE_ID, traceId);

            // Pass correlation ID back in the response so clients can log it too
            response.setHeader(REQUEST_ID_HEADER, requestId);

            long start = System.currentTimeMillis();
            chain.doFilter(req, res);
            long elapsed = System.currentTimeMillis() - start;

            log.info("HTTP {} {} → {} in {}ms",
                request.getMethod(),
                request.getRequestURI(),
                response.getStatus(),
                elapsed);

        } finally {
            // CRITICAL: always clear MDC after request.
            // Virtual threads are pooled by the JVM; stale MDC values from a
            // previous request would leak into the next one if not cleared.
            MDC.clear();
        }
    }

    private String resolveRequestId(HttpServletRequest request) {
        String id = request.getHeader(REQUEST_ID_HEADER);
        return (id != null && !id.isBlank()) ? id : UUID.randomUUID().toString();
    }
}
