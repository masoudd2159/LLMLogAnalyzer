package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.evaluation.BglDecisionSource;
import masoud.dabbaghi.llmloganalyzer.evaluation.ClassificationResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BglTemplateClassificationCacheTest {

    @Test
    void canonicalGuardDecisionRetainsRuleProvenanceOnCacheReuse() {
        String normalized = BglTemplateExtractor.normalizeMessage("job finished with exit code 17");
        BglTemplateGuard.GuardResult guard = BglTemplateGuard.classify(normalized).orElseThrow();
        BglTemplateClassificationCache cache = new BglTemplateClassificationCache();
        cache.putIfCacheable(new BglCachedClassification("key", normalized, guard.prediction(),
                BglDecisionSource.TEMPLATE_GUARD, guard.matchedTemplatePattern(), "v-test",
                "TEMPLATE_GUARD:" + guard.matchedTemplatePattern(), true, true, "APPROVED", "guard"));

        BglCachedClassification reused = cache.find("key").orElseThrow();
        assertEquals(BglDecisionSource.TEMPLATE_GUARD, reused.getOriginalDecisionSource());
        assertEquals("ANOMALY_NON_ZERO_EXIT_CODE", reused.getMatchedTemplatePattern());
    }

    @Test
    void resetForRunRemovesAndVerifiesStateFromPreviousRun() {
        BglTemplateClassificationCache cache = new BglTemplateClassificationCache();
        cache.putIfCacheable(new BglCachedClassification(
                "key",
                "template",
                ClassificationResult.NORMAL,
                BglDecisionSource.LLM,
                null,
                "v-test",
                "{\"prediction\":\"normal\",\"confidence\":0.9,\"reason\":\"Routine event.\",\"category\":\"diagnostic\"}",
                true,
                true,
                "APPROVED",
                "test"
        ));

        assertEquals(1, cache.size());
        cache.resetForRun();

        assertEquals(0, cache.size());
        assertTrue(cache.find("key").isEmpty());
    }
}
