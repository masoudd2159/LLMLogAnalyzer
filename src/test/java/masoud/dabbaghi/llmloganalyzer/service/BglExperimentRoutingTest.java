package masoud.dabbaghi.llmloganalyzer.service;

import masoud.dabbaghi.llmloganalyzer.config.OllamaProperties;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglEvaluationScope;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRun;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentMode;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRunRepository;
import masoud.dabbaghi.llmloganalyzer.evaluation.LogEvaluationRepository;
import masoud.dabbaghi.llmloganalyzer.evaluation.LogEvaluation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BglExperimentRoutingTest {

    @TempDir
    Path tempDirectory;

    @Test
    void officialRunRejectsMetadataFreeTemplateKeys() {
        BglParser parser = new BglParser(mock(CallModelAi.class), mock(LogEvaluationRepository.class),
                mock(BglExperimentRunRepository.class), new TrackingCache(), new BglTemplateLabelCollisionDetector(),
                new BglTemplateValidationService(), officialProperties());
        configure(parser, tempDirectory.resolve("unused.log"));
        ReflectionTestUtils.setField(parser, "officialThesisRun", true);
        ReflectionTestUtils.setField(parser, "guardEnabled", false);
        ReflectionTestUtils.setField(parser, "databaseName", "prompt_only");
        ReflectionTestUtils.setField(parser, "methodOrder", 2);
        ReflectionTestUtils.setField(parser, "includeMetadata", false);
        assertThrows(IllegalStateException.class, () -> ReflectionTestUtils.invokeMethod(
                parser, "validateModeConfiguration", BglExperimentMode.PROMPT_ONLY));
    }

    @Test
    void promptOnlyCallsLlmWhileHybridRoutesTheSameKnownPatternThroughGuardAndResetsCache() throws Exception {
        Path dataset = tempDirectory.resolve("BGL.log");
        Files.writeString(dataset,
                "SECRET_ANOMALY_LABEL 1117838570 2005.06.03 R02-M1-N0-C:J12-U11 "
                        + "2005-06-03-15.42.50.363779 R02-M1-N0-C:J12-U11 "
                        + "RAS KERNEL FATAL data storage interrupt\n");

        CallModelAi model = mock(CallModelAi.class);
        LogEvaluationRepository evaluations = mock(LogEvaluationRepository.class);
        BglExperimentRunRepository runs = mock(BglExperimentRunRepository.class);
        TrackingCache cache = new TrackingCache();
        List<LogEvaluation> stored = new ArrayList<>();
        BglParser parser = new BglParser(
                model,
                evaluations,
                runs,
                cache,
                new BglTemplateLabelCollisionDetector(),
                new BglTemplateValidationService(),
                officialProperties()
        );
        configure(parser, dataset);
        ReflectionTestUtils.setField(parser, "evaluationScope", BglEvaluationScope.FULL_DATASET);
        ReflectionTestUtils.setField(parser, "fullDatasetLineCount", 1L);
        ReflectionTestUtils.setField(parser, "officialThesisRun", true);
        ReflectionTestUtils.setField(parser, "recordLimitExplicit", false);

        when(model.resolveModelVersion(true)).thenReturn(OllamaProperties.OFFICIAL_MODEL_DIGEST);
        when(model.classifyWithOllama(anyString(), anyString())).thenReturn(
                ModelClassificationResponse.valid(
                        "anomaly",
                        0.99,
                        "Explicit operational failure.",
                        "storage",
                        "{\"prediction\":\"anomaly\",\"confidence\":0.99,\"reason\":\"Explicit operational failure.\",\"category\":\"storage\"}"
                )
        );
        when(runs.save(any(BglExperimentRun.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(evaluations.saveAll(any())).thenAnswer(invocation -> {
            ((Iterable<LogEvaluation>) invocation.getArgument(0)).forEach(stored::add);
            return invocation.getArgument(0);
        });

        ReflectionTestUtils.setField(parser, "guardEnabled", false);
        ReflectionTestUtils.setField(parser, "experimentBatchId", "batch-test");
        ReflectionTestUtils.setField(parser, "databaseName", "prompt_only");
        ReflectionTestUtils.setField(parser, "methodOrder", 2);
        BglExperimentRun promptOnly = parser.logParser();

        assertEquals("PROMPT_ONLY_LLM", promptOnly.getClassificationMode());
        assertFalse(promptOnly.isTemplateGuardEnabled());
        assertEquals(1, promptOnly.getDirectLlmCalls());
        assertEquals(0, promptOnly.getDirectGuardDecisions());
        assertEquals("batch-test", promptOnly.getExperimentBatchId());
        assertEquals("prompt_only", promptOnly.getDatabaseName());
        assertEquals(2, promptOnly.getMethodOrder());
        assertEquals(BglEvaluationScope.FULL_DATASET, promptOnly.getEvaluationScope());
        assertTrue(promptOnly.isOfficialThesisRun());
        assertEquals(1, promptOnly.getFullDatasetLineCount());
        assertEquals(1, promptOnly.getRawLineCount());
        assertEquals(1, promptOnly.getParsedLineCount());
        assertEquals(100.0, promptOnly.getEvaluationCoveragePercentage());
        assertEquals(1, cache.size());
        assertEquals(1L, stored.get(0).getRecordIndex());
        assertEquals("RAS", stored.get(0).getBglCategory());
        assertEquals("KERNEL", stored.get(0).getBglComponent());
        assertEquals("FATAL", stored.get(0).getBglSeverity());

        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> systemPrompt = ArgumentCaptor.forClass(String.class);
        verify(model).classifyWithOllama(input.capture(), systemPrompt.capture());
        assertFalse(input.getValue().contains("SECRET_ANOMALY_LABEL"));
        assertTrue(input.getValue().contains("data storage interrupt"));
        assertEquals(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT, systemPrompt.getValue());

        ReflectionTestUtils.setField(parser, "guardEnabled", true);
        ReflectionTestUtils.setField(parser, "databaseName", "hybrid");
        ReflectionTestUtils.setField(parser, "methodOrder", 1);
        BglExperimentRun hybrid = parser.logParser();

        assertEquals("HYBRID_GUARD_AND_LLM", hybrid.getClassificationMode());
        assertTrue(hybrid.isTemplateGuardEnabled());
        assertEquals(0, hybrid.getDirectLlmCalls());
        assertEquals(1, hybrid.getDirectGuardDecisions());
        assertEquals("batch-test", hybrid.getExperimentBatchId());
        assertEquals("hybrid", hybrid.getDatabaseName());
        assertEquals(1, hybrid.getMethodOrder());
        assertEquals(BglEvaluationScope.FULL_DATASET, hybrid.getEvaluationScope());
        assertTrue(hybrid.isOfficialThesisRun());
        assertEquals(promptOnly.getFullDatasetLineCount(), hybrid.getFullDatasetLineCount());
        assertEquals(promptOnly.getRawLineCount(), hybrid.getRawLineCount());
        assertEquals(promptOnly.getParsedLineCount(), hybrid.getParsedLineCount());
        assertEquals(2, cache.resetCount);
        assertEquals(promptOnly.getModelName(), hybrid.getModelName());
        assertEquals(promptOnly.getModelVersion(), hybrid.getModelVersion());
        assertEquals(promptOnly.getTemperature(), hybrid.getTemperature());
        assertEquals(promptOnly.getTopP(), hybrid.getTopP());
        assertEquals(promptOnly.getSeed(), hybrid.getSeed());
        assertEquals(promptOnly.getNumCtx(), hybrid.getNumCtx());
        assertEquals(promptOnly.getFormat(), hybrid.getFormat());
        assertEquals(promptOnly.isThinkingEnabled(), hybrid.isThinkingEnabled());
        assertEquals(promptOnly.getPromptVersion(), hybrid.getPromptVersion());
        assertEquals(promptOnly.getPrompt(), hybrid.getPrompt());
        assertEquals(promptOnly.getPromptSha256(), hybrid.getPromptSha256());
        assertEquals(BglTemplateExtractor.NORMALIZATION_VERSION, hybrid.getNormalizationVersion());
        assertEquals(BglTemplateExtractor.MODEL_INPUT_SCHEMA_VERSION, hybrid.getModelInputSchemaVersion());
        assertEquals(BglTemplateExtractor.TEMPLATE_KEY_VERSION, hybrid.getTemplateKeyVersion());
        assertEquals(BglTemplateValidationService.CACHE_POLICY_VERSION, hybrid.getCachePolicyVersion());
        assertEquals(BglTemplateGuard.GUARD_VERSION, hybrid.getGuardVersion());
        verify(model, times(1)).classifyWithOllama(anyString(), anyString());
    }

    @Test
    void bothPathsPassTheExactSharedPromptWhenBothReachTheLlm() throws Exception {
        Path dataset = tempDirectory.resolve("BGL-shared-prompt.log");
        Files.writeString(dataset,
                "- 1117838570 2005.06.03 R02-M1-N0-C:J12-U11 "
                        + "2005-06-03-15.42.50.363779 R02-M1-N0-C:J12-U11 "
                        + "RAS KERNEL INFO unrecognized subsystem status signal\n");

        CallModelAi model = mock(CallModelAi.class);
        LogEvaluationRepository evaluations = mock(LogEvaluationRepository.class);
        BglExperimentRunRepository runs = mock(BglExperimentRunRepository.class);
        BglParser parser = new BglParser(
                model,
                evaluations,
                runs,
                new TrackingCache(),
                new BglTemplateLabelCollisionDetector(),
                new BglTemplateValidationService(),
                officialProperties()
        );
        configure(parser, dataset);
        ReflectionTestUtils.setField(parser, "evaluationScope", BglEvaluationScope.FULL_DATASET);
        ReflectionTestUtils.setField(parser, "fullDatasetLineCount", 1L);
        ReflectionTestUtils.setField(parser, "officialThesisRun", true);
        ReflectionTestUtils.setField(parser, "recordLimitExplicit", false);
        ReflectionTestUtils.setField(parser, "experimentBatchId", "batch-shared-prompt");

        when(model.resolveModelVersion(true)).thenReturn(OllamaProperties.OFFICIAL_MODEL_DIGEST);
        when(model.classifyWithOllama(anyString(), anyString())).thenReturn(
                ModelClassificationResponse.valid(
                        "normal",
                        0.9,
                        "The record reports a status signal without failure evidence.",
                        "diagnostic",
                        "{\"prediction\":\"normal\",\"confidence\":0.9,\"reason\":\"The record reports a status signal without failure evidence.\",\"category\":\"diagnostic\"}"
                )
        );
        when(runs.save(any(BglExperimentRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ReflectionTestUtils.setField(parser, "guardEnabled", false);
        ReflectionTestUtils.setField(parser, "databaseName", "prompt_only");
        ReflectionTestUtils.setField(parser, "methodOrder", 2);
        BglExperimentRun promptOnly = parser.logParser();

        ReflectionTestUtils.setField(parser, "guardEnabled", true);
        ReflectionTestUtils.setField(parser, "databaseName", "hybrid");
        ReflectionTestUtils.setField(parser, "methodOrder", 1);
        BglExperimentRun hybrid = parser.logParser();

        assertEquals(1, promptOnly.getDirectLlmCalls());
        assertEquals(1, hybrid.getDirectLlmCalls());
        assertEquals(0, hybrid.getDirectGuardDecisions());
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(model, times(2)).classifyWithOllama(anyString(), prompts.capture());
        assertEquals(List.of(
                PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT,
                PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT
        ), prompts.getAllValues());
        assertEquals(promptOnly.getPrompt(), hybrid.getPrompt());
        assertEquals(promptOnly.getPromptVersion(), hybrid.getPromptVersion());
    }

    @Test
    void maxRecordsStopsInputAndLabelCollisionRemainsAuditOnly() throws Exception {
        Path dataset = tempDirectory.resolve("BGL-capped.log");
        String sharedRecord = "1117838570 2005.06.03 R02-M1-N0-C:J12-U11 "
                + "2005-06-03-15.42.50.363779 R02-M1-N0-C:J12-U11 "
                + "RAS KERNEL INFO routine diagnostic status\n";
        Files.writeString(dataset,
                "- " + sharedRecord
                        + "CONFLICTING_HIDDEN_LABEL " + sharedRecord
                        + "- 1117838571 2005.06.03 R02-M1-N0-C:J12-U11 "
                        + "2005-06-03-15.42.51.363779 R02-M1-N0-C:J12-U11 "
                        + "RAS KERNEL INFO third record must not be parsed\n");

        CallModelAi model = mock(CallModelAi.class);
        LogEvaluationRepository evaluations = mock(LogEvaluationRepository.class);
        BglExperimentRunRepository runs = mock(BglExperimentRunRepository.class);
        TrackingCache cache = new TrackingCache();
        BglTemplateLabelCollisionDetector detector = new BglTemplateLabelCollisionDetector();
        BglParser parser = new BglParser(
                model,
                evaluations,
                runs,
                cache,
                detector,
                new BglTemplateValidationService(),
                officialProperties()
        );
        configure(parser, dataset);
        ReflectionTestUtils.setField(parser, "maxRecords", 2L);
        ReflectionTestUtils.setField(parser, "evaluationScope", BglEvaluationScope.LIMITED_FIRST_N);
        ReflectionTestUtils.setField(parser, "fullDatasetLineCount", 3L);
        ReflectionTestUtils.setField(parser, "officialThesisRun", false);
        ReflectionTestUtils.setField(parser, "recordLimitExplicit", true);
        ReflectionTestUtils.setField(parser, "guardEnabled", false);

        when(model.resolveModelVersion(false)).thenReturn("sha256:test-model");
        when(model.classifyWithOllama(anyString(), anyString())).thenReturn(
                ModelClassificationResponse.valid(
                        "normal",
                        0.95,
                        "Routine diagnostic status.",
                        "diagnostic",
                        "{\"prediction\":\"normal\",\"confidence\":0.95,\"reason\":\"Routine diagnostic status.\",\"category\":\"diagnostic\"}"
                )
        );
        when(runs.save(any(BglExperimentRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        BglExperimentRun run = parser.logParser();

        assertEquals(2, run.getMaxRecords());
        assertEquals(2, run.getRawLineCount());
        assertEquals(2, run.getParsedLineCount());
        assertEquals(BglEvaluationScope.LIMITED_FIRST_N, run.getEvaluationScope());
        assertFalse(run.isOfficialThesisRun());
        assertEquals(200.0 / 3.0, run.getEvaluationCoveragePercentage(), 1e-12);
        assertEquals(1, run.getDirectLlmCalls());
        assertEquals(1, run.getTotalCacheHits());
        assertEquals(1, run.getObservedTemplateCount());
        assertEquals(1, run.getTemplateLabelConflictCount());
        assertEquals(1, cache.size());
        verify(model, times(1)).classifyWithOllama(anyString(), anyString());
    }

    private void configure(BglParser parser, Path dataset) {
        ReflectionTestUtils.setField(parser, "bglPath", dataset.toString());
        ReflectionTestUtils.setField(parser, "maxRecords", 1L);
        ReflectionTestUtils.setField(parser, "cacheEnabled", true);
        ReflectionTestUtils.setField(parser, "validateBeforeCache", true);
        ReflectionTestUtils.setField(parser, "includeMetadata", true);
        ReflectionTestUtils.setField(parser, "gitCommit", "test-commit");
        ReflectionTestUtils.setField(parser, "worktreeClean", true);
        ReflectionTestUtils.setField(parser, "persistenceBatchSize", 1000);
    }

    private OllamaProperties officialProperties() {
        OllamaProperties properties = new OllamaProperties();
        properties.setModelName("qwen3.5:35b");
        properties.setExpectedDigest(OllamaProperties.OFFICIAL_MODEL_DIGEST);
        properties.setFormat("json");
        properties.setThinking(false);
        properties.getOptions().setTemperature(0.0);
        properties.getOptions().setTopP(0.9);
        properties.getOptions().setRepeatPenalty(1.0);
        properties.getOptions().setSeed(42);
        properties.getOptions().setNumCtx(8192);
        properties.getOptions().setNumPredict(160);
        properties.getTimeouts().setConnect(Duration.ofSeconds(10));
        properties.getTimeouts().setResponse(Duration.ofMinutes(15));
        properties.getRetry().setMaxAttempts(3);
        properties.getRetry().setInitialBackoff(Duration.ofSeconds(1));
        properties.getRetry().setMaxBackoff(Duration.ofSeconds(5));
        return properties;
    }

    private static final class TrackingCache extends BglTemplateClassificationCache {
        private int resetCount;

        @Override
        public void resetForRun() {
            super.resetForRun();
            resetCount++;
        }
    }
}
