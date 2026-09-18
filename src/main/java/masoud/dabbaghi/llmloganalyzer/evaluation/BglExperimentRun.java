package masoud.dabbaghi.llmloganalyzer.evaluation;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import masoud.dabbaghi.llmloganalyzer.service.PromptExperiment;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * Reproducibility metadata and execution-level measurements for one BGL run.
 * Line-level predictions remain in {@link LogEvaluation} and reference this document by runId.
 */
@Builder
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "bgl_experiment_runs")
@CompoundIndex(name = "completed_run_idx", def = "{'status': 1, 'finishedAt': -1}")
@CompoundIndex(name = "batch_method_idx", def = "{'experimentBatchId': 1, 'methodOrder': 1}")
public class BglExperimentRun {

    @Id
    private String runId;

    private String experimentBatchId;
    private String databaseName;
    private int methodOrder;

    private String status;
    private Instant startedAt;
    private Instant finishedAt;
    private String failureMessage;

    private String classificationMode;
    private BglExperimentMode experimentMode;
    private PromptExperiment promptExperiment;
    private String promptVersion;
    private String promptSha256;
    private String prompt;
    private String normalizationVersion;
    private String modelInputSchemaVersion;
    private String templateKeyVersion;
    private String guardVersion;
    private String cachePolicyVersion;

    private String datasetPath;
    private String datasetSha256;
    private long maxRecords;
    private BglEvaluationScope evaluationScope;
    private boolean recordLimitExplicit;
    private long fullDatasetLineCount;
    private boolean officialThesisRun;
    private double evaluationCoveragePercentage;
    private long rawLineCount;
    private long parsedLineCount;
    private long parseErrorCount;

    private String modelName;
    private String modelVersion;
    private String modelDigest;
    private String format;
    private boolean thinkingEnabled;
    private double temperature;
    private double topP;
    private double repeatPenalty;
    private int seed;
    private int numCtx;
    private int numPredict;
    private long connectTimeoutMs;
    private long responseTimeoutMs;
    private int maxAttempts;
    private long retryInitialBackoffMs;
    private long retryMaxBackoffMs;
    private String keepAlive;

    private boolean templateCacheEnabled;
    private boolean templateGuardEnabled;
    private boolean validateBeforeCache;
    private boolean includeMetadataInTemplateKey;

    private long directLlmCalls;
    private long totalCacheHits;
    private long cacheHitsFromLlm;
    private long cacheHitsFromGuard;
    private long directGuardDecisions;
    private long nonCachedLlmResults;
    private long invalidModelOutputs;
    private long finalCacheSize;
    private long observedTemplateCount;
    private long templateLabelConflictCount;

    /** Dataset integrity hashing is measured separately from classification performance. */
    private long datasetHashDurationMs;

    /** Parsing, inference, cache/guard decisions, and MongoDB persistence. */
    private long processingDurationMs;
    private double throughputLinesPerSecond;

    private String gitCommit;
    private boolean worktreeClean;
    private String javaVersion;
    private String osName;
    private String osArch;
    private int availableProcessors;
    private long maxJvmMemoryBytes;
}
