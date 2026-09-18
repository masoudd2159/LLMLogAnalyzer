package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.evaluation.ClassificationResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BglTemplateValidationServiceTest {

    private final BglTemplateValidationService service = new BglTemplateValidationService();

    @Test
    void normalPredictionIsAdmittedWithoutGuardComparison() {
        BglTemplateValidationResult result = service.validateForCache(
                "data TLB error interrupt",
                "data TLB error interrupt",
                ClassificationResult.NORMAL
        );

        assertTrue(result.approved());
        assertEquals("APPROVED", result.status());
    }

    @Test
    void anomalyPredictionIsAdmittedWithoutGuardComparison() {
        BglTemplateValidationResult result = service.validateForCache(
                "ddr errors detected and corrected",
                "ddr errors detected and corrected",
                ClassificationResult.ANOMALY
        );

        assertTrue(result.approved());
        assertEquals("APPROVED", result.status());

    }

    @Test
    void invalidOrEmptyCanonicalTemplateIsRejected() {
        assertFalse(service.validateForCache("message", "template", ClassificationResult.INVALID).approved());
        assertFalse(service.validateForCache("message", "", ClassificationResult.NORMAL).approved());
    }

    @Test
    void validNonConflictingPredictionCanBeCached() {
        BglTemplateValidationResult result = service.validateForCache(
                "control stream closed unexpectedly",
                "control stream closed unexpectedly",
                ClassificationResult.ANOMALY
        );

        assertTrue(result.approved());
    }
}
