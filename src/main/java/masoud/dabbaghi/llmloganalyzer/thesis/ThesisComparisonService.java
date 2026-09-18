package masoud.dabbaghi.llmloganalyzer.thesis;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import masoud.dabbaghi.llmloganalyzer.config.OllamaProperties;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglEvaluationScope;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentMode;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRun;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.ChartUtils;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.chart.renderer.category.BarRenderer;
import org.jfree.data.category.DefaultCategoryDataset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.zip.GZIPInputStream;

@Service
@RequiredArgsConstructor
public class ThesisComparisonService {
    private final ObjectMapper objectMapper;

    @Value("${thesis.hybrid-dir:}") private String hybridDirectory;
    @Value("${thesis.prompt-only-dir:}") private String promptOnlyDirectory;
    @Value("${thesis.comparison-dir:}") private String comparisonDirectory;
    @Value("${thesis.manifest-file:}") private String manifestFile;
    @Value("${thesis.preflight-report:}") private String preflightReport;
    @Value("${thesis.overall-started-at:}") private String overallStartedAt;

    public void compare() throws IOException {
        Path hybridDir = requiredDirectory(hybridDirectory, "Hybrid");
        Path promptDir = requiredDirectory(promptOnlyDirectory, "Prompt-only");
        Path output = Path.of(required(comparisonDirectory, "THESIS_COMPARISON_DIR")).toAbsolutePath().normalize();
        Files.createDirectories(output);

        BglExperimentRun hybridRun = readRun(hybridDir);
        BglExperimentRun promptRun = readRun(promptDir);
        validatePair(hybridRun, promptRun);

        Reports hybrid = readReports(hybridDir, hybridRun);
        Reports prompt = readReports(promptDir, promptRun);
        validateScopeReports(hybrid, prompt);
        List<Map<String, Object>> rows = comparisonRows(hybrid, prompt);
        Map<String, Object> summary = ordered();
        summary.put("experimentBatchId", hybridRun.getExperimentBatchId());
        summary.put("hybridRunId", hybridRun.getRunId());
        summary.put("promptOnlyRunId", promptRun.getRunId());
        summary.put("evaluationScope", hybridRun.getEvaluationScope());
        summary.put("officialThesisRun", hybridRun.isOfficialThesisRun());
        summary.put("fullDatasetLineCount", hybridRun.getFullDatasetLineCount());
        summary.put("hybridEvaluatedRecords", hybridRun.getParsedLineCount());
        summary.put("promptOnlyEvaluatedRecords", promptRun.getParsedLineCount());
        summary.put("evaluationCoveragePercentage", hybridRun.getEvaluationCoveragePercentage());
        summary.put("metrics", rows);
        long llmReduction = asLong(prompt.decision.get("directLlm")) - asLong(hybrid.decision.get("directLlm"));
        long errorReduction = errors(prompt.metrics) - errors(hybrid.metrics);
        summary.put("llmCallReductionCount", llmReduction);
        long promptLlmCalls = asLong(prompt.decision.get("directLlm"));
        summary.put("llmCallReductionRate", promptLlmCalls == 0 ? null : divide(llmReduction, promptLlmCalls));
        summary.put("errorReductionCount", errorReduction);
        writeJson(output.resolve("comparison_summary.json"), summary);
        writeCsv(output.resolve("comparison_table.csv"), rows);

        chartMetrics(output.resolve("comparison_main_metrics.png"), "Main Metrics",
                List.of("accuracy", "precision", "recall", "f1"), hybrid.metrics, prompt.metrics);
        Map<String,Object> directPopulations = ordered();
        directPopulations.put("note", "These direct-LLM populations differ because Rule Guard changes which records reach the LLM. The statistics are descriptive and are not interpreted as matched treatment-effect estimates.");
        directPopulations.put("hybridDirectGuard", hybrid.direct.get("directRuleGuard"));
        directPopulations.put("hybridDirectLlm", directLlmDescription(hybrid));
        directPopulations.put("promptOnlyDirectLlm", directLlmDescription(prompt));
        writeJson(output.resolve("direct_populations_descriptive.json"), directPopulations);
        writeJson(output.resolve("paired_disagreement_summary.json"), pairedDisagreement(
                hybridDir.resolve("paired_outcomes.csv.gz"), promptDir.resolve("paired_outcomes.csv.gz")));
        chartSingle(output.resolve("comparison_llm_calls.png"), "Direct LLM Calls", "Calls",
                asDouble(hybrid.decision.get("directLlm")), asDouble(prompt.decision.get("directLlm")), false);
        chartMetrics(output.resolve("comparison_cache_rates.png"), "Cache and No-direct-LLM Rates",
                List.of("cacheHitRate", "noDirectLlmRate"), hybrid.decision, prompt.decision);
        chartSingle(output.resolve("comparison_runtime.png"), "Observed Processing Duration", "Milliseconds",
                asDouble(hybrid.metrics.get("processingDurationMs")), asDouble(prompt.metrics.get("processingDurationMs")), false);
        chartSingle(output.resolve("comparison_throughput.png"), "Observed Throughput", "Lines/second",
                asDouble(hybrid.metrics.get("throughputLinesPerSecond")), asDouble(prompt.metrics.get("throughputLinesPerSecond")), false);
        writeChecksums(output);
        writeManifest(hybridRun, promptRun, hybridDir, promptDir, output);
    }

    private Reports readReports(Path dir, BglExperimentRun run) throws IOException {
        return new Reports(run, readMap(dir.resolve("metrics_summary.json")), readMap(dir.resolve("direct_metrics_summary.json")),
                readMap(dir.resolve("decision_sources_summary.json")), readMap(dir.resolve("latency_summary.json")),
                readMap(dir.resolve("token_usage_summary.json")), readMap(dir.resolve("evaluation_scope_summary.json")));
    }

    private List<Map<String, Object>> comparisonRows(Reports h, Reports p) {
        List<Metric> metrics = List.of(
                m("total", h.metrics, p.metrics), m("validTotal", h.metrics, p.metrics), m("invalidTotal", h.metrics, p.metrics),
                rate("validResponseRate", h.metrics, p.metrics), rate("invalidRate", h.metrics, p.metrics),
                rate("accuracy", h.metrics, p.metrics), rate("precision", h.metrics, p.metrics), rate("recall", h.metrics, p.metrics), rate("f1", h.metrics, p.metrics),
                rate("specificity", h.metrics, p.metrics), rate("falsePositiveRate", h.metrics, p.metrics), rate("falseNegativeRate", h.metrics, p.metrics),
                rate("balancedAccuracy", h.metrics, p.metrics), rate("MCC", h.metrics, p.metrics),
                m("TP", h.metrics, p.metrics), m("TN", h.metrics, p.metrics), m("FP", h.metrics, p.metrics), m("FN", h.metrics, p.metrics),
                named("directLlmCalls", "directLlm", h.decision, p.decision), named("cacheHitCount", "cacheHitCount", h.decision, p.decision),
                namedRate("cacheHitRate", "cacheHitRate", h.decision, p.decision), named("noDirectLlmCount", "noDirectLlmCount", h.decision, p.decision),
                namedRate("noDirectLlmRate", "noDirectLlmRate", h.decision, p.decision), named("templateCacheSize", "templateCacheSize", h.decision, p.decision),
                runMetric("observedTemplateCount", h.run.getObservedTemplateCount(), p.run.getObservedTemplateCount()),
                runMetric("templateLabelConflictCount", h.run.getTemplateLabelConflictCount(), p.run.getTemplateLabelConflictCount()),
                named("averageResponseTimePerRecord", "averageResponseTimePerRecord", h.metrics, p.metrics),
                m("processingDurationMs", h.metrics, p.metrics), m("throughputLinesPerSecond", h.metrics, p.metrics),
                m("totalPromptTokens", h.tokens, p.tokens), m("totalOutputTokens", h.tokens, p.tokens), m("totalTokens", h.tokens, p.tokens)
        );
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Metric metric : metrics) {
            ComparisonDelta delta = calculateDelta(metric.hybrid, metric.prompt, metric.rate);
            Map<String, Object> row = ordered(); row.put("metric", metric.name); row.put("hybrid", metric.hybrid); row.put("promptOnly", metric.prompt);
            row.put("absoluteDelta", delta.absoluteDelta());
            row.put("relativeDifference", delta.relativeDifference());
            row.put("percentagePointDelta", delta.percentagePointDelta());
            rows.add(row);
        }
        return rows;
    }

    private Map<String,Object> directLlmDescription(Reports reports) {
        Map<String,Object> out = ordered();
        out.put("callCount", reports.decision.get("directLlm"));
        Map<String,Object> latency = map(reports.latency.get("responseTimeMs"));
        out.put("meanLatencyMs", latency.get("mean")); out.put("p50LatencyMs", latency.get("p50"));
        out.put("p95LatencyMs", latency.get("p95")); out.put("p99LatencyMs", latency.get("p99"));
        out.put("tokenStatistics", reports.tokens);
        return out;
    }

    Map<String,Object> pairedDisagreement(Path hybrid, Path prompt) throws IOException {
        long total=0, bothCorrect=0, bothWrong=0, hybridOnly=0, promptOnly=0, differentPrediction=0;
        try (BufferedReader h = gzipReader(hybrid); BufferedReader p = gzipReader(prompt)) {
            check("paired outcomes header", h.readLine(), p.readLine());
            String hl, pl;
            while (true) {
                hl = h.readLine(); pl = p.readLine();
                if (hl == null || pl == null) {
                    if (hl != null || pl != null) throw new IllegalStateException("Paired outcome streams have different lengths");
                    break;
                }
                List<String> hr = parseCsvLine(hl), pr = parseCsvLine(pl);
                if (hr.size() != 7 || pr.size() != 7) throw new IllegalStateException("Malformed paired outcome row");
                String index = hr.get(0);
                if (!index.equals(pr.get(0))) throw new IllegalStateException("Paired recordIndex mismatch at hybrid record " + index);
                if (!hr.get(1).equals(pr.get(1))) throw new IllegalStateException("Paired templateKey mismatch at recordIndex " + index);
                if (!hr.get(2).equals(pr.get(2))) throw new IllegalStateException("Paired realResult mismatch at recordIndex " + index);
                boolean hc = Boolean.parseBoolean(hr.get(4)), pc = Boolean.parseBoolean(pr.get(4));
                if (hc && pc) bothCorrect++; else if (!hc && !pc) bothWrong++; else if (hc) hybridOnly++; else promptOnly++;
                if (!hr.get(3).equals(pr.get(3))) differentPrediction++;
                total++;
            }
        }
        Map<String,Object> out=ordered(); out.put("totalPairedRecords",total); out.put("bothCorrect",bothCorrect);
        out.put("bothWrong",bothWrong); out.put("hybridCorrectPromptWrong",hybridOnly);
        out.put("hybridWrongPromptCorrect",promptOnly); out.put("differentFinalPredictionCount",differentPrediction);
        out.put("note","Exact paired counts only; no statistical significance or p-value is claimed."); return out;
    }

    private BufferedReader gzipReader(Path path) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(path)), StandardCharsets.UTF_8));
    }

    private List<String> parseCsvLine(String line) {
        List<String> fields=new ArrayList<>(); StringBuilder current=new StringBuilder(); boolean quoted=false;
        for(int i=0;i<line.length();i++){char c=line.charAt(i);if(c=='"'){if(quoted&&i+1<line.length()&&line.charAt(i+1)=='"'){current.append('"');i++;}else quoted=!quoted;}else if(c==','&&!quoted){fields.add(current.toString());current.setLength(0);}else current.append(c);}
        if(quoted) throw new IllegalStateException("Unclosed quote in paired outcome CSV"); fields.add(current.toString()); return fields;
    }

    public void validatePair(BglExperimentRun h, BglExperimentRun p) {
        check("Hybrid status", "COMPLETED", h.getStatus()); check("Prompt-only status", "COMPLETED", p.getStatus());
        check("experimentBatchId", h.getExperimentBatchId(), p.getExperimentBatchId());
        check("Hybrid methodOrder", 1, h.getMethodOrder()); check("Prompt-only methodOrder", 2, p.getMethodOrder());
        check("Hybrid database", "hybrid", h.getDatabaseName()); check("Prompt-only database", "prompt_only", p.getDatabaseName());
        check("Hybrid classificationMode", "HYBRID_GUARD_AND_LLM", h.getClassificationMode());
        check("Prompt-only classificationMode", "PROMPT_ONLY_LLM", p.getClassificationMode());
        check("Hybrid experimentMode", BglExperimentMode.HYBRID, h.getExperimentMode());
        check("Prompt-only experimentMode", BglExperimentMode.PROMPT_ONLY, p.getExperimentMode());
        check("datasetPath", h.getDatasetPath(), p.getDatasetPath()); check("datasetSha256", h.getDatasetSha256(), p.getDatasetSha256()); check("maxRecords", h.getMaxRecords(), p.getMaxRecords());
        check("evaluationScope", h.getEvaluationScope(), p.getEvaluationScope()); check("officialThesisRun", h.isOfficialThesisRun(), p.isOfficialThesisRun());
        check("recordLimitExplicit", h.isRecordLimitExplicit(), p.isRecordLimitExplicit());
        check("fullDatasetLineCount", h.getFullDatasetLineCount(), p.getFullDatasetLineCount());
        check("rawLineCount", h.getRawLineCount(), p.getRawLineCount()); check("parsedLineCount", h.getParsedLineCount(), p.getParsedLineCount());
        check("parseErrorCount", h.getParseErrorCount(), p.getParseErrorCount());
        check("evaluationCoveragePercentage", h.getEvaluationCoveragePercentage(), p.getEvaluationCoveragePercentage());
        check("modelName", h.getModelName(), p.getModelName());
        check("promptVersion", h.getPromptVersion(), p.getPromptVersion());
        check("legacy promptExperiment", h.getPromptExperiment(), p.getPromptExperiment());
        check("promptSha256", h.getPromptSha256(), p.getPromptSha256());
        check("prompt", h.getPrompt(), p.getPrompt());
        check("normalizationVersion", h.getNormalizationVersion(), p.getNormalizationVersion());
        check("modelInputSchemaVersion", h.getModelInputSchemaVersion(), p.getModelInputSchemaVersion());
        check("templateKeyVersion", h.getTemplateKeyVersion(), p.getTemplateKeyVersion());
        check("cachePolicyVersion", h.getCachePolicyVersion(), p.getCachePolicyVersion());
        check("guardVersion", h.getGuardVersion(), p.getGuardVersion());
        check("modelVersion", h.getModelVersion(), p.getModelVersion()); check("modelDigest", h.getModelDigest(), p.getModelDigest()); check("temperature", h.getTemperature(), p.getTemperature());
        check("topP", h.getTopP(), p.getTopP()); check("repeatPenalty", h.getRepeatPenalty(), p.getRepeatPenalty()); check("seed", h.getSeed(), p.getSeed());
        check("numCtx", h.getNumCtx(), p.getNumCtx()); check("numPredict", h.getNumPredict(), p.getNumPredict()); check("format", h.getFormat(), p.getFormat());
        check("thinkingEnabled", h.isThinkingEnabled(), p.isThinkingEnabled()); check("templateCacheEnabled", h.isTemplateCacheEnabled(), p.isTemplateCacheEnabled());
        check("validateBeforeCache", h.isValidateBeforeCache(), p.isValidateBeforeCache());
        check("includeMetadataInTemplateKey", h.isIncludeMetadataInTemplateKey(), p.isIncludeMetadataInTemplateKey()); check("gitCommit", h.getGitCommit(), p.getGitCommit());
        check("worktreeClean", h.isWorktreeClean(), p.isWorktreeClean());
        check("connectTimeoutMs", h.getConnectTimeoutMs(), p.getConnectTimeoutMs()); check("responseTimeoutMs", h.getResponseTimeoutMs(), p.getResponseTimeoutMs());
        check("maxAttempts", h.getMaxAttempts(), p.getMaxAttempts()); check("retryInitialBackoffMs", h.getRetryInitialBackoffMs(), p.getRetryInitialBackoffMs());
        check("retryMaxBackoffMs", h.getRetryMaxBackoffMs(), p.getRetryMaxBackoffMs()); check("keepAlive", h.getKeepAlive(), p.getKeepAlive());
        if (!h.isTemplateGuardEnabled() || p.isTemplateGuardEnabled()) throw new IllegalStateException("Template Guard flags do not match the two-method design");
        if (!Objects.equals(h.getPromptSha256(), sha256Unchecked(h.getPrompt()))
                || !Objects.equals(p.getPromptSha256(), sha256Unchecked(p.getPrompt()))) {
            throw new IllegalStateException("Stored prompt SHA-256 does not match exact UTF-8 prompt text");
        }
        if (h.isOfficialThesisRun() && (!h.isWorktreeClean() || !p.isWorktreeClean())) {
            throw new IllegalStateException("Official comparison requires clean committed worktrees");
        }
        if (h.isOfficialThesisRun() && (!OllamaProperties.OFFICIAL_MODEL_DIGEST.equals(h.getModelDigest())
                || !OllamaProperties.OFFICIAL_MODEL_DIGEST.equals(p.getModelDigest()))) {
            throw new IllegalStateException("Official comparison model digest differs from the frozen thesis protocol");
        }
        if (h.getEvaluationScope() == BglEvaluationScope.FULL_DATASET) {
            if (!h.isOfficialThesisRun() || h.getParseErrorCount() != 0
                    || h.getRawLineCount() != h.getFullDatasetLineCount()
                    || h.getParsedLineCount() != h.getFullDatasetLineCount()
                    || Math.abs(h.getEvaluationCoveragePercentage() - 100.0) >= 1e-9) {
                throw new IllegalStateException("FULL_DATASET comparison requires two complete, zero-error, 100% coverage runs");
            }
        } else if (h.getEvaluationScope() != BglEvaluationScope.LIMITED_FIRST_N) {
            throw new IllegalStateException("Comparison requires an explicit FULL_DATASET or LIMITED_FIRST_N evaluation scope");
        }
    }

    private void validateScopeReports(Reports h, Reports p) {
        validateScopeReport("Hybrid", h);
        validateScopeReport("Prompt-only", p);
        check("scope report datasetPath", h.scope.get("datasetPath"), p.scope.get("datasetPath"));
        check("scope report datasetSha256", h.scope.get("datasetSha256"), p.scope.get("datasetSha256"));
        check("scope report fullBglLineCount", h.scope.get("fullBglLineCount"), p.scope.get("fullBglLineCount"));
        check("scope report evaluationScope", h.scope.get("evaluationScope"), p.scope.get("evaluationScope"));
        check("scope report officialThesisRun", h.scope.get("officialThesisRun"), p.scope.get("officialThesisRun"));
        check("scope report processedRawRecords", h.scope.get("processedRawRecords"), p.scope.get("processedRawRecords"));
        check("scope report parsedRecords", h.scope.get("parsedRecords"), p.scope.get("parsedRecords"));
        check("scope report parseErrors", h.scope.get("parseErrors"), p.scope.get("parseErrors"));
        check("scope report evaluationCoveragePercentage", h.scope.get("evaluationCoveragePercentage"), p.scope.get("evaluationCoveragePercentage"));
        check("scope report firstRecordIndex", h.scope.get("firstRecordIndex"), p.scope.get("firstRecordIndex"));
        check("scope report lastRecordIndex", h.scope.get("lastRecordIndex"), p.scope.get("lastRecordIndex"));
        if (h.run.getEvaluationScope() == BglEvaluationScope.FULL_DATASET) {
            check("full scope firstRecordIndex", 1L, asLong(h.scope.get("firstRecordIndex")));
            check("full scope lastRecordIndex", h.run.getFullDatasetLineCount(), asLong(h.scope.get("lastRecordIndex")));
        }
    }

    private void validateScopeReport(String method, Reports reports) {
        check(method + " scope/run datasetPath", reports.run.getDatasetPath(), reports.scope.get("datasetPath"));
        check(method + " scope/run datasetSha256", reports.run.getDatasetSha256(), reports.scope.get("datasetSha256"));
        check(method + " scope/run fullDatasetLineCount", reports.run.getFullDatasetLineCount(), asLong(reports.scope.get("fullBglLineCount")));
        check(method + " scope/run evaluationScope", reports.run.getEvaluationScope().name(), String.valueOf(reports.scope.get("evaluationScope")));
        check(method + " scope/run officialThesisRun", reports.run.isOfficialThesisRun(), reports.scope.get("officialThesisRun"));
        check(method + " scope/run rawLineCount", reports.run.getRawLineCount(), asLong(reports.scope.get("processedRawRecords")));
        check(method + " scope/run parsedLineCount", reports.run.getParsedLineCount(), asLong(reports.scope.get("parsedRecords")));
        check(method + " scope/run parseErrorCount", reports.run.getParseErrorCount(), asLong(reports.scope.get("parseErrors")));
        check(method + " scope/run coverage", reports.run.getEvaluationCoveragePercentage(), asDouble(reports.scope.get("evaluationCoveragePercentage")));
    }

    public static ComparisonDelta calculateDelta(double hybrid, double promptOnly, boolean rate) {
        double absolute = hybrid - promptOnly;
        return new ComparisonDelta(absolute,
                rate || promptOnly == 0 ? null : absolute / promptOnly,
                rate ? absolute * 100.0 : null);
    }

    private void writeManifest(BglExperimentRun h, BglExperimentRun p, Path hDir, Path pDir, Path comparison) throws IOException {
        if (manifestFile == null || manifestFile.isBlank()) return;
        Map<String, Object> manifest = ordered(); manifest.put("experimentBatchId", h.getExperimentBatchId()); manifest.put("hybridRunId", h.getRunId());
        manifest.put("promptOnlyRunId", p.getRunId()); manifest.put("hybridDatabase", h.getDatabaseName()); manifest.put("promptOnlyDatabase", p.getDatabaseName());
        manifest.put("gitCommit", h.getGitCommit()); manifest.put("datasetSha256", h.getDatasetSha256()); manifest.put("modelDigest", h.getModelDigest());
        manifest.put("sharedPromptVersion", h.getPromptVersion()); manifest.put("sharedPromptSha256", h.getPromptSha256());
        manifest.put("normalizationVersion", h.getNormalizationVersion()); manifest.put("modelInputSchemaVersion", h.getModelInputSchemaVersion());
        manifest.put("templateKeyVersion", h.getTemplateKeyVersion()); manifest.put("cachePolicyVersion", h.getCachePolicyVersion());
        manifest.put("guardVersion", h.getGuardVersion());
        manifest.put("evaluationScope", h.getEvaluationScope()); manifest.put("officialThesisRun", h.isOfficialThesisRun());
        manifest.put("fullDatasetLineCount", h.getFullDatasetLineCount()); manifest.put("hybridEvaluatedRecords", h.getParsedLineCount());
        manifest.put("promptOnlyEvaluatedRecords", p.getParsedLineCount()); manifest.put("evaluationCoveragePercentage", h.getEvaluationCoveragePercentage());
        Map<String,Object> frozen=ordered(); frozen.put("modelName",h.getModelName()); frozen.put("temperature",h.getTemperature()); frozen.put("topP",h.getTopP());
        frozen.put("repeatPenalty",h.getRepeatPenalty()); frozen.put("seed",h.getSeed()); frozen.put("format",h.getFormat()); frozen.put("thinking",h.isThinkingEnabled());
        frozen.put("numCtx",h.getNumCtx()); frozen.put("numPredict",h.getNumPredict()); frozen.put("datasetPath",h.getDatasetPath()); frozen.put("maxRecords",h.getMaxRecords());
        frozen.put("recordLimitExplicit", h.isRecordLimitExplicit());
        frozen.put("evaluationScope",h.getEvaluationScope()); frozen.put("templateCacheEnabled",h.isTemplateCacheEnabled()); frozen.put("validateBeforeCache",h.isValidateBeforeCache());
        frozen.put("includeMetadataInTemplateKey",h.isIncludeMetadataInTemplateKey()); frozen.put("connectTimeoutMs",h.getConnectTimeoutMs()); frozen.put("responseTimeoutMs",h.getResponseTimeoutMs());
        frozen.put("maxAttempts",h.getMaxAttempts()); frozen.put("retryInitialBackoffMs",h.getRetryInitialBackoffMs()); frozen.put("retryMaxBackoffMs",h.getRetryMaxBackoffMs()); frozen.put("keepAlive",h.getKeepAlive());
        manifest.put("frozenSettings", frozen); manifest.put("hybridArtifactDirectory",hDir.toString()); manifest.put("promptOnlyArtifactDirectory",pDir.toString());
        manifest.put("comparisonArtifactDirectory",comparison.toString()); manifest.put("hybridChecksums",hDir.resolve("artifact_sha256.txt").toString());
        manifest.put("promptOnlyChecksums",pDir.resolve("artifact_sha256.txt").toString()); manifest.put("comparisonChecksums",comparison.resolve("artifact_sha256.txt").toString());
        manifest.put("preflightReport", preflightReport); manifest.put("overallStartedAt", overallStartedAt); manifest.put("overallFinishedAt", Instant.now()); manifest.put("overallStatus","COMPLETED");
        writeJson(Path.of(manifestFile).toAbsolutePath().normalize(), manifest);
    }

    private void chartMetrics(Path path, String title, List<String> names, Map<String,Object> h, Map<String,Object> p) throws IOException {
        DefaultCategoryDataset data=new DefaultCategoryDataset(); for(String n:names){data.addValue(asDouble(h.get(n)),"Hybrid",label(n));data.addValue(asDouble(p.get(n)),"Prompt-only",label(n));} saveChart(path,title,data,"Metric","Value",true);
    }
    private void chartSingle(Path path,String title,String axis,double h,double p,boolean ratio)throws IOException{DefaultCategoryDataset d=new DefaultCategoryDataset();d.addValue(h,"Value","Hybrid");d.addValue(p,"Value","Prompt-only");saveChart(path,title,d,"Method",axis,ratio);}
    private void saveChart(Path path,String title,DefaultCategoryDataset data,String category,String value,boolean ratio)throws IOException{
        JFreeChart chart=ChartFactory.createBarChart("Hybrid vs Prompt-only - "+title,category,value,data,PlotOrientation.VERTICAL,true,true,false);
        chart.setBackgroundPaint(Color.WHITE); chart.getCategoryPlot().setBackgroundPaint(Color.WHITE); chart.getCategoryPlot().setRangeGridlinePaint(Color.LIGHT_GRAY);
        BarRenderer renderer=(BarRenderer)chart.getCategoryPlot().getRenderer(); renderer.setSeriesPaint(0,Color.decode("#2563EB")); renderer.setSeriesPaint(1,Color.decode("#F97316"));
        if(ratio) chart.getCategoryPlot().getRangeAxis().setRange(0,1.05); ChartUtils.saveChartAsPNG(path.toFile(),chart,1400,820);
    }

    private BglExperimentRun readRun(Path dir)throws IOException{return objectMapper.readValue(dir.resolve("bgl_experiment_runs.json").toFile(),BglExperimentRun.class);}
    private Map<String,Object> readMap(Path p)throws IOException{return objectMapper.readValue(p.toFile(),new TypeReference<>(){});}
    private void writeJson(Path p,Object v)throws IOException{Files.createDirectories(p.getParent());objectMapper.writerWithDefaultPrettyPrinter().writeValue(p.toFile(),v);}
    private void writeCsv(Path p,List<Map<String,Object>> rows)throws IOException{try(BufferedWriter w=Files.newBufferedWriter(p,StandardCharsets.UTF_8)){w.write("metric,hybrid,promptOnly,absoluteDelta,relativeDifference,percentagePointDelta\n");for(Map<String,Object> r:rows){w.write(String.join(",",List.of(String.valueOf(r.get("metric")),str(r.get("hybrid")),str(r.get("promptOnly")),str(r.get("absoluteDelta")),str(r.get("relativeDifference")),str(r.get("percentagePointDelta")))));w.newLine();}}}
    private void writeChecksums(Path dir)throws IOException{List<Path> files;try(var s=Files.list(dir)){files=s.filter(Files::isRegularFile).filter(p->!p.getFileName().toString().equals("artifact_sha256.txt")).sorted().toList();}try(BufferedWriter w=Files.newBufferedWriter(dir.resolve("artifact_sha256.txt"),StandardCharsets.UTF_8)){for(Path p:files)w.write(sha256(p)+"  "+p.getFileName()+System.lineSeparator());}}
    private String sha256(Path p)throws IOException{try{MessageDigest d=MessageDigest.getInstance("SHA-256");try(InputStream in=Files.newInputStream(p)){byte[] b=new byte[65536];int n;while((n=in.read(b))>=0)d.update(b,0,n);}return HexFormat.of().formatHex(d.digest());}catch(Exception e){throw new IOException(e);}}
    private String sha256(String value)throws IOException{try{MessageDigest d=MessageDigest.getInstance("SHA-256");return HexFormat.of().formatHex(d.digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IOException(e);}}
    private String sha256Unchecked(String value){try{return sha256(value);}catch(IOException e){throw new IllegalStateException(e);}}
    private Path requiredDirectory(String value,String name){Path p=Path.of(required(value,name+" directory")).toAbsolutePath().normalize();if(!Files.isDirectory(p))throw new IllegalStateException(name+" artifact directory is missing: "+p);return p;}
    private String required(String value,String name){if(value==null||value.isBlank())throw new IllegalStateException(name+" is required");return value;}
    private void check(String name,Object a,Object b){if(!Objects.equals(a,b))throw new IllegalStateException("Comparison invariant mismatch for "+name+": hybrid="+a+", promptOnly="+b);}
    private Metric m(String n,Map<String,Object>h,Map<String,Object>p){return named(n,n,h,p);} private Metric rate(String n,Map<String,Object>h,Map<String,Object>p){return namedRate(n,n,h,p);}
    private Metric named(String n,String key,Map<String,Object>h,Map<String,Object>p){return new Metric(n,asDouble(h.get(key)),asDouble(p.get(key)),false);} private Metric namedRate(String n,String key,Map<String,Object>h,Map<String,Object>p){return new Metric(n,asDouble(h.get(key)),asDouble(p.get(key)),true);}
    private Metric nested(String n,Map<String,Object>h,Map<String,Object>p,String parent,String key){return new Metric(n,asDouble(map(h.get(parent)).get(key)),asDouble(map(p.get(parent)).get(key)),false);} private Metric runMetric(String n,double h,double p){return new Metric(n,h,p,false);}
    @SuppressWarnings("unchecked") private Map<String,Object> map(Object v){return v instanceof Map<?,?>m?(Map<String,Object>)m:Map.of();}
    private double asDouble(Object v){return v instanceof Number n?n.doubleValue():0;} private long asLong(Object v){return v instanceof Number n?n.longValue():0;} private long errors(Map<String,Object>m){return asLong(m.get("FP"))+asLong(m.get("FN"));}
    private double divide(double a,double b){return b==0?0:a/b;} private String str(Object v){return v==null?"":String.valueOf(v);} private String label(String s){return s.replaceAll("([a-z])([A-Z])","$1 $2");}
    private Map<String,Object> ordered(){return new LinkedHashMap<>();}
    public record ComparisonDelta(double absoluteDelta, Double relativeDifference, Double percentagePointDelta) {}
    private record Metric(String name,double hybrid,double prompt,boolean rate){} private record Reports(BglExperimentRun run,Map<String,Object>metrics,Map<String,Object>direct,Map<String,Object>decision,Map<String,Object>latency,Map<String,Object>tokens,Map<String,Object>scope){}
}
