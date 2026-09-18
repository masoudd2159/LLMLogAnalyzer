package masoud.dabbaghi.llmloganalyzer.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptGeneratorTest {

    @Test
    void bothExperimentPathsUseExactlyTheSamePromptAndVersion() {
        PromptSpec hybrid = PromptGenerator.finalBglPrompt(true);
        PromptSpec promptOnly = PromptGenerator.finalBglPrompt(false);

        assertEquals(hybrid.prompt(), promptOnly.prompt());
        assertEquals(hybrid.version(), promptOnly.version());
        assertEquals(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT, hybrid.prompt());
        assertEquals(PromptGenerator.SHARED_PROMPT_VERSION, hybrid.version());
        assertEquals(hybrid, PromptGenerator.finalBglPrompt());
    }

    @Test
    void sharedPromptContainsNoModelDatasetOrRuleGuardSpecificKnowledge() {
        String prompt = PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT;

        assertFalse(prompt.contains("BGL"));
        assertFalse(prompt.contains("Blue Gene"));
        assertFalse(prompt.contains("Qwen"));
        assertFalse(prompt.contains("Rule Guard"));
        assertFalse(prompt.contains("machine check interrupt"));
        assertFalse(prompt.contains("data storage interrupt"));
        assertFalse(prompt.contains("No child processes"));
        assertFalse(prompt.contains("Bad file descriptor"));
        assertFalse(prompt.contains("Block device required"));
    }

    @Test
    void exposesExactlyTwoThesisExperimentsAndNoLegacyOutputInstruction() {
        assertEquals(2, PromptGenerator.bglPromptExperiments().size());
        for (PromptSpec prompt : PromptGenerator.bglPromptExperiments()) {
            assertTrue(prompt.prompt().contains("\"prediction\":\"normal|anomaly\""));
            assertFalse(prompt.prompt().matches("(?is).*return\\s+[01]\\b.*"));
            assertFalse(prompt.prompt().contains("\"label\""));
        }
    }
}
