package com.casemanagement.aspect;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Cross-cutting concern: logs entry, exit, elapsed time, and exceptions for
 * every public method in the service layer without polluting business logic.
 *
 * Produces structured log lines like:
 * {
 *   "message": "SERVICE EXIT",
 *   "method":  "CaseServiceImpl.createCase",
 *   "elapsedMs": 12,
 *   "correlationId": "abc-123",
 *   "traceId": "4bf92f3577b34da6"   ← from Micrometer Tracing via MDC
 * }
 *
 * Error lines additionally include "errorType" and "errorMessage" fields.
 */
@Slf4j
@Aspect
@Component
public class LoggingAspect {

    @Around("execution(* com.casemanagement.service..*(..))")
    public Object logServiceCall(ProceedingJoinPoint pjp) throws Throwable {

        MethodSignature sig        = (MethodSignature) pjp.getSignature();
        String          methodName = sig.getDeclaringType().getSimpleName()
                                     + "." + sig.getName();

        MDC.put("serviceMethod", methodName);
        log.debug("SERVICE ENTRY  → {}", methodName);

        long start = System.nanoTime();
        try {
            Object result = pjp.proceed();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            MDC.put("serviceElapsedMs", String.valueOf(elapsedMs));
            log.info("SERVICE EXIT   ← {} ({}ms)", methodName, elapsedMs);
            return result;

        } catch (Exception ex) {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            MDC.put("serviceElapsedMs", String.valueOf(elapsedMs));
            MDC.put("errorType",        ex.getClass().getSimpleName());
            MDC.put("errorMessage",     ex.getMessage());

            // Log at WARN for expected business errors, ERROR for unexpected ones
            if (isExpectedBusinessException(ex)) {
                log.warn("SERVICE ERROR  ← {} ({}ms) [{}]: {}",
                    methodName, elapsedMs, ex.getClass().getSimpleName(), ex.getMessage());
            } else {
                log.error("SERVICE ERROR  ← {} ({}ms) [{}]: {}",
                    methodName, elapsedMs, ex.getClass().getSimpleName(), ex.getMessage(), ex);
            }
            throw ex;

        } finally {
            MDC.remove("serviceMethod");
            MDC.remove("serviceElapsedMs");
            MDC.remove("errorType");
            MDC.remove("errorMessage");
        }
    }

    private boolean isExpectedBusinessException(Exception ex) {
        String pkg = ex.getClass().getPackageName();
        return pkg.startsWith("com.casemanagement.exception")
            || ex instanceof IllegalArgumentException
            || ex instanceof SecurityException;
    }
}
