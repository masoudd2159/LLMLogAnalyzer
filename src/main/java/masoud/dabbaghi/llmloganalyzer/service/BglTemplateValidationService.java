package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.evaluation.ClassificationResult;
import org.springframework.stereotype.Service;

/**
 * Shared, experiment-mode-independent cache-admission validation for LLM results.
 * The deterministic Rule Guard is intentionally not consulted here.
 */
@Service
public class BglTemplateValidationService {

    public static final String CACHE_POLICY_VERSION = "VALID_LLM_TEMPLATE_CACHE_V1";

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public BglTemplateValidationResult validateForCache(
            String rawMessage,
            String normalizedTemplate,
            ClassificationResult prediction
    ) {
        if (prediction == null || prediction == ClassificationResult.INVALID) {
            return BglTemplateValidationResult.invalid(
                    "Output is not a valid normal/anomaly classification."
            );
        }

        if (isBlank(normalizedTemplate)) {
            return BglTemplateValidationResult.suspicious(
                    "Empty normalized system-log template; result was not cached."
            );
        }

        return BglTemplateValidationResult.approved(
                "Valid binary LLM prediction for a non-empty canonical template."
        );
    }
}
