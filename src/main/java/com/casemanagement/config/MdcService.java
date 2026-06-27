package com.casemanagement.config;

import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Helper that enriches the MDC with business-domain fields so every log line
 * emitted inside a case operation carries caseId, customerId, and journeyName
 * without each method having to set them manually.
 *
 * Usage in service:
 *
 *   return mdc.withCase(caseId, customerId, journeyName,
 *       () -> { ... do real work ... });
 */
@Component
public class MdcService {

    private static final String MDC_CASE_ID      = "caseId";
    private static final String MDC_CUSTOMER_ID  = "customerId";
    private static final String MDC_JOURNEY      = "journeyName";

    /**
     * Runs {@code block} with caseId, customerId, and journeyName in the MDC,
     * then removes those keys regardless of whether the block throws.
     */
    public <T> T withCase(Long caseId, String customerId, String journeyName,
                          Supplier<T> block) {
        try {
            if (caseId     != null) MDC.put(MDC_CASE_ID,     caseId.toString());
            if (customerId != null) MDC.put(MDC_CUSTOMER_ID, customerId);
            if (journeyName!= null) MDC.put(MDC_JOURNEY,     journeyName);
            return block.get();
        } finally {
            MDC.remove(MDC_CASE_ID);
            MDC.remove(MDC_CUSTOMER_ID);
            MDC.remove(MDC_JOURNEY);
        }
    }

    public void withCase(Long caseId, String customerId, String journeyName, Runnable block) {
        withCase(caseId, customerId, journeyName, () -> { block.run(); return null; });
    }
}
