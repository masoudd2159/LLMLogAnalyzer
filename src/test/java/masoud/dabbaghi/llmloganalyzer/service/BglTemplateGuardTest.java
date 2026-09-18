package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.evaluation.ClassificationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class BglTemplateGuardTest {

    @Test
    void sameCanonicalTemplateAlwaysGetsSameGuardDecision() {
        String first = BglTemplateExtractor.normalizeMessage("job finished with exit code 17");
        String second = BglTemplateExtractor.normalizeMessage("job finished with exit code 99");
        assertEquals(first, second);
        assertEquals(BglTemplateGuard.classify(first), BglTemplateGuard.classify(second));
        assertEquals("ANOMALY_NON_ZERO_EXIT_CODE",
                BglTemplateGuard.classify(first).orElseThrow().matchedTemplatePattern());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "machine check status register: 0x81000000",
            "machine check status register: <HEX>",
            "machine check enable..............1",
            "machine check enable..............<NUM>",
            "i-cache parity error..............0",
            "i-cache parity error..............<NUM>",
            "imprecise machine check...........1",
            "imprecise machine check...........<NON_ZERO>",
            "capture first EDRAM parity error address..0",
            "capture first EDRAM parity error address..<NUM>"
    })
    void shouldClassifyKnownDiagnosticFieldsAsNormal(String message) {
        BglTemplateGuard.GuardResult result = BglTemplateGuard.classify(message).orElseThrow();

        assertEquals(ClassificationResult.NORMAL, result.prediction());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "machine check interrupt",
            "data storage interrupt",
            "data TLB error interrupt",
            "DDR machine check register: 0x1234",
            "kernel panic"
    })
    void shouldPreserveExplicitAnomalies(String message) {
        BglTemplateGuard.GuardResult result = BglTemplateGuard.classify(message).orElseThrow();

        assertEquals(ClassificationResult.ANOMALY, result.prediction());
    }

    @Test
    void shouldApproveCacheWhenPredictionAgreesWithKnownRule() {
        BglTemplateValidationService service = new BglTemplateValidationService();

        BglTemplateValidationResult result = service.validateForCache(
                "machine check enable..............1",
                "machine check enable..............<NUM>",
                ClassificationResult.NORMAL
        );

        assertTrue(result.approved());
        assertEquals("APPROVED", result.status());
    }

    @Test
    void llmCacheAdmissionDoesNotConsultKnownRule() {
        BglTemplateValidationService service = new BglTemplateValidationService();

        BglTemplateValidationResult result = service.validateForCache(
                "machine check status register: 0x81000000",
                "machine check status register: <HEX>",
                ClassificationResult.ANOMALY
        );

        assertTrue(result.approved());
    }

    @Test
    void llmCacheAdmissionDoesNotUseSensitiveTerms() {
        BglTemplateValidationService service = new BglTemplateValidationService();

        BglTemplateValidationResult result = service.validateForCache(
                "unknown L2 parity error diagnostic state abc",
                "unknown l2 parity error diagnostic state <HEX>",
                ClassificationResult.ANOMALY
        );

        assertTrue(result.approved());
    }

    @Test
    void shouldClassifyNodeMapBlockDeviceRequiredAsNormal() {
        String message = "ciod: Error creating node map from file /tmp/xyzt.map: Block device required";

        BglTemplateGuard.GuardResult result = BglTemplateGuard.classify(message).orElseThrow();

        assertEquals(ClassificationResult.NORMAL, result.prediction());
        assertEquals("NORMAL_NODE_MAP_BLOCK_DEVICE_REQUIRED", result.matchedTemplatePattern());
    }

    @Test
    void guardClassificationDoesNotControlLlmCacheAdmission() {
        BglTemplateValidationService service = new BglTemplateValidationService();

        BglTemplateValidationResult result = service.validateForCache(
                "ciod: Error creating node map from file /tmp/xyzt.map: Block device required",
                "ciod: Error creating node map from file <PATH>: Block device required",
                ClassificationResult.ANOMALY
        );

        assertTrue(result.approved());
    }
}
