package masoud.dabbaghi.llmloganalyzer.thesis;

import com.fasterxml.jackson.databind.ObjectMapper;
import masoud.dabbaghi.llmloganalyzer.config.OllamaProperties;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglEvaluationScope;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRun;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentMode;
import masoud.dabbaghi.llmloganalyzer.service.BglTemplateExtractor;
import masoud.dabbaghi.llmloganalyzer.service.BglTemplateGuard;
import masoud.dabbaghi.llmloganalyzer.service.BglTemplateValidationService;
import masoud.dabbaghi.llmloganalyzer.service.PromptGenerator;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ThesisComparisonServiceTest {
    @TempDir Path temporaryDirectory;
    @Test
    void calculatesCountAndRateDeltasWithoutMeaninglessDivision() {
        var count = ThesisComparisonService.calculateDelta(80, 100, false);
        assertEquals(-20, count.absoluteDelta());
        assertEquals(-.2, count.relativeDifference());
        assertNull(count.percentagePointDelta());

        var rate = ThesisComparisonService.calculateDelta(.91, .89, true);
        assertEquals(.02, rate.absoluteDelta(), 1e-12);
        assertNull(rate.relativeDifference());
        assertEquals(2.0, rate.percentagePointDelta(), 1e-12);
        assertNull(ThesisComparisonService.calculateDelta(5, 0, false).relativeDifference());
    }

    @Test
    void rejectsMismatchedFrozenDatasetOrModelIdentity() {
        ThesisComparisonService service = new ThesisComparisonService(new ObjectMapper());
        BglExperimentRun hybrid = pairedRun(true);
        BglExperimentRun prompt = pairedRun(false);
        service.validatePair(hybrid, prompt);

        prompt.setDatasetSha256("different");
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));
        prompt.setDatasetSha256("dataset-sha");
        prompt.setModelDigest("different-model");
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));
    }

    @Test
    void rejectsDifferentEvaluationScopesOrProcessedCounts() {
        ThesisComparisonService service = new ThesisComparisonService(new ObjectMapper());
        BglExperimentRun hybrid = pairedRun(true);
        BglExperimentRun prompt = pairedRun(false);

        prompt.setEvaluationScope(BglEvaluationScope.LIMITED_FIRST_N);
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));

        prompt.setEvaluationScope(BglEvaluationScope.FULL_DATASET);
        prompt.setRawLineCount(99);
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));
    }

    @Test
    void acceptsIdenticalSharedPromptsAndRejectsPromptOrVersionMismatch() {
        ThesisComparisonService service = new ThesisComparisonService(new ObjectMapper());
        BglExperimentRun hybrid = pairedRun(true);
        BglExperimentRun prompt = pairedRun(false);

        service.validatePair(hybrid, prompt);

        prompt.setPrompt(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT + " changed");
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));

        prompt.setPrompt(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT);
        prompt.setPromptVersion(PromptGenerator.SHARED_PROMPT_VERSION + "_CHANGED");
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));
    }

    @Test
    void rejectsEveryVersionedScientificIdentityMismatch() {
        rejectsChange(run -> run.setPromptSha256("0".repeat(64)));
        rejectsChange(run -> run.setNormalizationVersion("changed"));
        rejectsChange(run -> run.setModelInputSchemaVersion("changed"));
        rejectsChange(run -> run.setTemplateKeyVersion("changed"));
        rejectsChange(run -> run.setCachePolicyVersion("changed"));
        rejectsChange(run -> run.setModelDigest("changed"));
    }

    @Test
    void mainComparisonOmitsDirectLlmLatencyWhileDescriptiveArtifactRetainsIt() throws Exception {
        String source = Files.readString(Path.of("src/main/java/masoud/dabbaghi/llmloganalyzer/thesis/ThesisComparisonService.java"));
        String pairwise = source.substring(source.indexOf("comparisonRows("), source.indexOf("private Map<String,Object> directLlmDescription"));
        assertFalse(pairwise.contains("averageDirectLlmResponseTime"));
        assertFalse(pairwise.contains("p50DirectLlmLatency"));
        assertTrue(source.contains("meanLatencyMs")); assertTrue(source.contains("p50LatencyMs"));
        assertTrue(source.contains("p95LatencyMs")); assertTrue(source.contains("p99LatencyMs"));
    }

    @Test
    void pairedDisagreementIsExactAndRejectsSharedIdentityMismatch() throws Exception {
        Path hybrid = temporaryDirectory.resolve("hybrid.csv.gz"), prompt = temporaryDirectory.resolve("prompt.csv.gz");
        String header = "recordIndex,templateKey,realResult,aiResult,correct,decisionSource,cacheSource\n";
        writeGzip(hybrid, header + "1,key,NORMAL,NORMAL,true,LLM,\n2,key2,ANOMALY,NORMAL,false,LLM,\n");
        writeGzip(prompt, header + "1,key,NORMAL,ANOMALY,false,LLM,\n2,key2,ANOMALY,NORMAL,false,LLM,\n");
        Map<String,Object> counts = new ThesisComparisonService(new ObjectMapper()).pairedDisagreement(hybrid, prompt);
        assertEquals(2L, counts.get("totalPairedRecords"));
        assertEquals(1L, counts.get("hybridCorrectPromptWrong"));
        assertEquals(1L, counts.get("bothWrong"));
        writeGzip(prompt, header + "1,different,NORMAL,ANOMALY,false,LLM,\n2,key2,ANOMALY,NORMAL,false,LLM,\n");
        assertThrows(IllegalStateException.class,
                () -> new ThesisComparisonService(new ObjectMapper()).pairedDisagreement(hybrid, prompt));
    }

    private void writeGzip(Path path, String text) throws Exception {
        try (GZIPOutputStream output = new GZIPOutputStream(Files.newOutputStream(path))) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void rejectsChange(Consumer<BglExperimentRun> mutation) {
        ThesisComparisonService service = new ThesisComparisonService(new ObjectMapper());
        BglExperimentRun hybrid = pairedRun(true), prompt = pairedRun(false);
        mutation.accept(prompt);
        assertThrows(IllegalStateException.class, () -> service.validatePair(hybrid, prompt));
    }

    private BglExperimentRun pairedRun(boolean hybrid) {
        return BglExperimentRun.builder()
                .runId(hybrid ? "h" : "p").status("COMPLETED").experimentBatchId("batch")
                .databaseName(hybrid ? "hybrid" : "prompt_only").methodOrder(hybrid ? 1 : 2)
                .classificationMode(hybrid ? "HYBRID_GUARD_AND_LLM" : "PROMPT_ONLY_LLM")
                .experimentMode(hybrid ? BglExperimentMode.HYBRID : BglExperimentMode.PROMPT_ONLY)
                .promptVersion(PromptGenerator.SHARED_PROMPT_VERSION)
                .promptSha256(sha256(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT))
                .prompt(PromptGenerator.SHARED_LOG_CLASSIFICATION_PROMPT)
                .normalizationVersion(BglTemplateExtractor.NORMALIZATION_VERSION)
                .modelInputSchemaVersion(BglTemplateExtractor.MODEL_INPUT_SCHEMA_VERSION)
                .templateKeyVersion(BglTemplateExtractor.TEMPLATE_KEY_VERSION)
                .cachePolicyVersion(BglTemplateValidationService.CACHE_POLICY_VERSION)
                .guardVersion(BglTemplateGuard.GUARD_VERSION)
                .datasetPath("BGL.log").datasetSha256("dataset-sha")
                .maxRecords(100).evaluationScope(BglEvaluationScope.FULL_DATASET)
                .recordLimitExplicit(false).officialThesisRun(true).fullDatasetLineCount(100)
                .rawLineCount(100).parsedLineCount(100).parseErrorCount(0).evaluationCoveragePercentage(100.0)
                .modelName("qwen3.5:35b").modelVersion(OllamaProperties.OFFICIAL_MODEL_DIGEST)
                .modelDigest(OllamaProperties.OFFICIAL_MODEL_DIGEST).temperature(0).topP(.9)
                .repeatPenalty(1).seed(42).numCtx(8192).numPredict(160).format("json")
                .thinkingEnabled(false).templateCacheEnabled(true).templateGuardEnabled(hybrid)
                .includeMetadataInTemplateKey(true).gitCommit("commit").worktreeClean(true).build();
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}
