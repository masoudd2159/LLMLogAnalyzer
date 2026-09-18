package masoud.dabbaghi.llmloganalyzer.thesis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRun;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRunRepository;
import masoud.dabbaghi.llmloganalyzer.evaluation.EvaluationMetricsService;
import masoud.dabbaghi.llmloganalyzer.evaluation.LogEvaluation;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ThesisArtifactServiceTest {
    @TempDir Path temporaryDirectory;

    @Test
    void exactRunExportNeverFallsBackToHistoricalOrLatestRuns() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        BglExperimentRunRepository runs = mock(BglExperimentRunRepository.class);
        BglExperimentRun selected = BglExperimentRun.builder().runId("current-run").status("FAILED").build();
        when(runs.findById("current-run")).thenReturn(Optional.of(selected));
        ThesisArtifactService service = service(mongo, runs);
        ReflectionTestUtils.setField(service, "outputDirectory", temporaryDirectory.toString());

        assertThrows(IllegalStateException.class, () -> service.exportCompletedRun("current-run"));
        JsonNode exported = new ObjectMapper().findAndRegisterModules()
                .readTree(temporaryDirectory.resolve("bgl_experiment_runs.json").toFile());
        assertEquals("current-run", exported.path("runId").asText());
        assertFalse(exported.isArray());
        verify(runs).findById("current-run");
        verify(runs, never()).findAll();
    }

    @Test
    void emptyInvalidOutputExportIsAValidEmptyGzipJsonlFile() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.getCollectionName(any(Class.class))).thenReturn("log_evaluations");
        when(mongo.stream(any(Query.class), eq(Document.class), eq("log_evaluations")))
                .thenReturn(Stream.empty());
        ThesisArtifactService service = service(mongo, mock(BglExperimentRunRepository.class));
        Path target = temporaryDirectory.resolve("invalid_outputs.jsonl.gz");

        service.exportJsonLines("run-with-no-invalid", target, true);

        assertTrue(Files.size(target) > 0);
        try (InputStream input = new GZIPInputStream(Files.newInputStream(target))) {
            assertEquals(0, input.readAllBytes().length);
        }
    }

    @Test
    void pairedOutcomeExportIsSortedCompleteAndOneRowPerRecord() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.getCollectionName(LogEvaluation.class)).thenReturn("log_evaluations");
        List<Document> rows = List.of(
                new Document("recordIndex", 1L).append("templateKey", "a").append("realResult", "NORMAL")
                        .append("aiResult", "NORMAL").append("correct", true).append("decisionSource", "LLM"),
                new Document("recordIndex", 2L).append("templateKey", "b").append("realResult", "ANOMALY")
                        .append("aiResult", "ANOMALY").append("correct", true).append("decisionSource", "TEMPLATE_CACHE").append("cacheSource", "LLM")
        );
        when(mongo.stream(any(Query.class), eq(Document.class), eq("log_evaluations"))).thenReturn(rows.stream());
        ThesisArtifactService service = service(mongo, mock(BglExperimentRunRepository.class));
        Path target = temporaryDirectory.resolve("paired_outcomes.csv.gz");
        service.exportPairedOutcomes(BglExperimentRun.builder().runId("run").parsedLineCount(2).build(), target);
        try (GZIPInputStream gzip = new GZIPInputStream(Files.newInputStream(target))) {
            String csv = new String(gzip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(3, csv.lines().count());
            assertTrue(csv.contains("1,a,NORMAL,NORMAL,true,LLM,"));
            assertTrue(csv.contains("2,b,ANOMALY,ANOMALY,true,TEMPLATE_CACHE,LLM"));
        }
    }

    @Test
    void guardRuleAuditReconcilesDirectAndCacheReuse() throws Exception {
        MongoTemplate mongo = mock(MongoTemplate.class);
        when(mongo.getCollectionName(LogEvaluation.class)).thenReturn("log_evaluations");
        List<Document> rows = List.of(
                new Document("recordIndex", 1L).append("matchedTemplatePattern", "RULE_A")
                        .append("aiResult", "ANOMALY").append("realResult", "ANOMALY")
                        .append("decisionSource", "TEMPLATE_GUARD").append("normalizedTemplate", "failure"),
                new Document("recordIndex", 2L).append("matchedTemplatePattern", "RULE_A")
                        .append("aiResult", "ANOMALY").append("realResult", "NORMAL")
                        .append("decisionSource", "TEMPLATE_CACHE").append("normalizedTemplate", "failure")
        );
        when(mongo.stream(any(Query.class), eq(Document.class), eq("log_evaluations"))).thenReturn(rows.stream());
        ThesisArtifactService service = service(mongo, mock(BglExperimentRunRepository.class));
        Path csv = temporaryDirectory.resolve("guard_rule_summary.csv");
        Path json = temporaryDirectory.resolve("guard_rule_summary.json");
        service.writeGuardRuleSummary(BglExperimentRun.builder().runId("run").guardVersion("V1")
                .directGuardDecisions(1).cacheHitsFromGuard(1).build(), csv, json);
        JsonNode output = new ObjectMapper().readTree(json.toFile());
        assertEquals(1, output.path("directDecisionCount").asInt());
        assertEquals(1, output.path("cacheReuseCount").asInt());
        assertEquals(1, output.path("rules").get(0).path("TP").asInt());
        assertEquals(1, output.path("rules").get(0).path("FP").asInt());
    }

    private ThesisArtifactService service(MongoTemplate mongo, BglExperimentRunRepository runs) {
        return new ThesisArtifactService(
                mongo,
                runs,
                mock(EvaluationMetricsService.class),
                new ObjectMapper().findAndRegisterModules()
        );
    }
}
