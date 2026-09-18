package masoud.dabbaghi.llmloganalyzer.service;

import lombok.extern.slf4j.Slf4j;
import masoud.dabbaghi.llmloganalyzer.config.OllamaProperties;
import masoud.dabbaghi.llmloganalyzer.dto.LogBglEntryDto;
import masoud.dabbaghi.llmloganalyzer.entity.AiModel;
import masoud.dabbaghi.llmloganalyzer.entity.LogType;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRun;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentMode;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglExperimentRunRepository;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglEvaluationScope;
import masoud.dabbaghi.llmloganalyzer.evaluation.BglDecisionSource;
import masoud.dabbaghi.llmloganalyzer.evaluation.ClassificationResult;
import masoud.dabbaghi.llmloganalyzer.evaluation.LogEvaluation;
import masoud.dabbaghi.llmloganalyzer.evaluation.LogEvaluationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
@Slf4j
public class BglParser {

    static final Pattern LOG_PATTERN = Pattern.compile(
            "(?<label>\\S+)\\s+"
                    + "(?<timestamp>\\d+)\\s+"
                    + "(?<date>\\d{4}\\.\\d{2}\\.\\d{2})\\s+"
                    + "(?<location1>\\S+)\\s+"
                    + "(?<datetime>\\d{4}-\\d{2}-\\d{2}-\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d+)\\s+"
                    + "\\k<location1>\\s+"
                    + "(?<category>[A-Z_]+)\\s+"
                    + "(?<component>[A-Z_]+)\\s+"
                    + "(?<severity>[A-Z_]+)"
                    + "(?:\\s+(?<message>.*))?"
    );

    /*
     * Fallback for valid rows that omit location2 and for a handful of source rows whose
     * location2 text is damaged and contains spaces. RAS/NULL anchors prevent field shifting.
     */
    static final Pattern LOG_PATTERN_WITHOUT_LOCATION2 = Pattern.compile(
            "(?<label>\\S+)\\s+"
                    + "(?<timestamp>\\d+)\\s+"
                    + "(?<date>\\d{4}\\.\\d{2}\\.\\d{2})\\s+"
                    + "(?<location1>\\S+)\\s+"
                    + "(?<datetime>\\d{4}-\\d{2}-\\d{2}-\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d+)\\s+"
                    + "(?:(?<location2>.*?)\\s+)?"
                    + "(?<category>RAS|NULL)\\s+"
                    + "(?<component>[A-Z_]+)\\s+"
                    + "(?<severity>[A-Z_]+)"
                    + "(?:\\s+(?<message>.*))?"
    );

    private final CallModelAi callModelAi;
    private final LogEvaluationRepository repository;
    private final BglExperimentRunRepository runRepository;
    private final BglTemplateClassificationCache cache;
    private final BglTemplateLabelCollisionDetector collisionDetector;
    private final BglTemplateValidationService validationService;
    private final OllamaProperties ollamaProperties;
    private final List<LogEvaluation> evaluationBuffer = new ArrayList<>();

    @Value("${bgl.location}")
    private String bglPath;

    @Value("${bgl.max-records:-1}")
    private long maxRecords;

    @Value("${bgl.evaluation-scope:LIMITED_FIRST_N}")
    private BglEvaluationScope evaluationScope = BglEvaluationScope.LIMITED_FIRST_N;

    @Value("${bgl.limit-explicit:false}")
    private boolean recordLimitExplicit;

    @Value("${bgl.full-dataset-line-count:0}")
    private long fullDatasetLineCount;

    @Value("${bgl.official-thesis-run:false}")
    private boolean officialThesisRun;

    @Value("${bgl.classification.template-cache.enabled:true}")
    private boolean cacheEnabled;

    @Value("${bgl.classification.template-guard.enabled:true}")
    private boolean guardEnabled;

    @Value("${bgl.classification.cache-only-validated-llm-results:true}")
    private boolean validateBeforeCache;

    @Value("${bgl.classification.template-key.include-metadata:true}")
    private boolean includeMetadata;

    @Value("${experiment.git-commit:UNRECORDED}")
    private String gitCommit;

    @Value("${experiment.worktree-clean:false}")
    private boolean worktreeClean;

    @Value("${experiment.batch-id:}")
    private String experimentBatchId;

    @Value("${experiment.database-name:}")
    private String databaseName;

    @Value("${experiment.method-order:0}")
    private int methodOrder;

    @Value("${experiment.run-id-file:}")
    private String runIdFile;

    @Value("${bgl.persistence.batch-size:1000}")
    private int persistenceBatchSize;

    public BglParser(
            CallModelAi callModelAi,
            LogEvaluationRepository repository,
            BglExperimentRunRepository runRepository,
            BglTemplateClassificationCache cache,
            BglTemplateLabelCollisionDetector collisionDetector,
            BglTemplateValidationService validationService,
            OllamaProperties ollamaProperties
    ) {
        this.callModelAi = callModelAi;
        this.repository = repository;
        this.runRepository = runRepository;
        this.cache = cache;
        this.collisionDetector = collisionDetector;
        this.validationService = validationService;
        this.ollamaProperties = ollamaProperties;
    }

    static LogBglEntryDto parseLine(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }

        Matcher matcher = LOG_PATTERN.matcher(line);
        boolean hasLocation2 = matcher.matches();

        if (!hasLocation2) {
            matcher = LOG_PATTERN_WITHOUT_LOCATION2.matcher(line);
            if (!matcher.matches()) {
                log.debug("Failed to parse BGL line: {}", line);
                return null;
            }
        }

        return new LogBglEntryDto()
                .setMainLog(line)
                .setLabel(matcher.group("label"))
                .setTimestamp(matcher.group("timestamp"))
                .setDate(matcher.group("date"))
                .setLocation1(matcher.group("location1"))
                .setDatetime(matcher.group("datetime"))
                .setLocation2(hasLocation2 ? matcher.group("location1") : matcher.group("location2"))
                .setCategory(matcher.group("category"))
                .setComponent(matcher.group("component"))
                .setSeverity(matcher.group("severity"))
                .setMessage(Optional.ofNullable(matcher.group("message")).orElse(""));
    }

    private static ClassificationResult groundTruth(String label) {
        return "-".equals(label)
                ? ClassificationResult.NORMAL
                : ClassificationResult.ANOMALY;
    }

    private static ClassificationResult prediction(
            ModelClassificationResponse response
    ) {
        if (response == null || !response.valid()) {
            return ClassificationResult.INVALID;
        }

        return switch (response.prediction()) {
            case "normal" -> ClassificationResult.NORMAL;
            case "anomaly" -> ClassificationResult.ANOMALY;
            default -> ClassificationResult.INVALID;
        };
    }

    public synchronized BglExperimentRun logParser() throws IOException {
        AtomicInteger rawLineCount = new AtomicInteger();
        AtomicInteger parsedLineCount = new AtomicInteger();
        AtomicInteger parseErrorCount = new AtomicInteger();
        AtomicInteger llmCallCount = new AtomicInteger();
        AtomicInteger totalCacheHitCount = new AtomicInteger();
        AtomicInteger llmCacheHitCount = new AtomicInteger();
        AtomicInteger guardCacheHitCount = new AtomicInteger();
        AtomicInteger directGuardCount = new AtomicInteger();
        AtomicInteger notCachedCount = new AtomicInteger();
        AtomicInteger invalidModelOutputCount = new AtomicInteger();

        /*
         * Both experiment paths use the exact same prompt text and prompt version.
         *
         * Guard enabled:
         *     Template cache -> deterministic Rule Guard -> shared LLM prompt
         *
         * Guard disabled:
         *     Template cache -> shared LLM prompt
         *
         * The experimental difference is the presence or absence of the
         * deterministic Rule Guard, not the LLM prompt.
         */
        BglExperimentMode experimentMode = BglExperimentMode.fromGuardEnabled(guardEnabled);
        PromptSpec prompt = PromptGenerator.finalBglPrompt(guardEnabled);
        validateModeConfiguration(experimentMode);

        String runId = UUID.randomUUID().toString();
        Path datasetPath = Path.of(bglPath).toAbsolutePath().normalize();
        if (!Files.isRegularFile(datasetPath) || !Files.isReadable(datasetPath)) {
            throw new IOException("BGL dataset is missing or unreadable: " + datasetPath);
        }
        if (evaluationScope == null) {
            throw new IllegalStateException("BGL_EVALUATION_SCOPE must be configured");
        }
        if (!evaluationScope.isFullDataset() && maxRecords <= 0) {
            throw new IllegalStateException("BGL_MAX_RECORDS must be greater than zero for LIMITED_FIRST_N");
        }
        if (officialThesisRun && (gitCommit == null || gitCommit.isBlank() || "UNRECORDED".equalsIgnoreCase(gitCommit))) {
            throw new IllegalStateException("GIT_COMMIT must identify the exact source revision for an official run");
        }
        String modelVersion = callModelAi.resolveModelVersion(officialThesisRun);
        ollamaProperties.validateResolvedDigest(modelVersion, officialThesisRun);
        cache.resetForRun();
        collisionDetector.resetForRun();

        long processingStartNanos = System.nanoTime();
        BglExperimentRun run = createExperimentRun(
                runId,
                experimentMode,
                prompt,
                datasetPath,
                modelVersion
        );
        runRepository.save(run);
        writeRunId(runId);

        /* A run must never inherit buffered persistence state from an earlier HTTP request. */
        evaluationBuffer.clear();

        log.info(
                """
                        Starting BGL evaluation:
                        runId={}
                        mode={}
                        promptVersion={}
                        model={}
                        templateCacheEnabled={}
                        templateGuardEnabled={}
                        validateBeforeCache={}
                        includeMetadataInTemplateKey={}
                        maxRecords={}
                        dataset={}
                        """,
                runId,
                experimentMode.classificationMode(),
                prompt.version(),
                ollamaProperties.getModelName(),
                cacheEnabled,
                guardEnabled,
                validateBeforeCache,
                includeMetadata,
                maxRecords,
                datasetPath
        );

        try {
            long hashStartNanos = System.nanoTime();
            run.setDatasetSha256(sha256(datasetPath));
            run.setDatasetHashDurationMs((System.nanoTime() - hashStartNanos) / 1_000_000L);
            runRepository.save(run);
            processingStartNanos = System.nanoTime();

            try (Stream<String> lines = Files.lines(datasetPath)) {
                Stream<String> selectedLines = evaluationScope.isFullDataset()
                        ? lines
                        : lines.limit(maxRecords);
                selectedLines.forEach(line -> {
                    int sourceRecordIndex = rawLineCount.incrementAndGet();
                    LogBglEntryDto dto = parseLine(line);
                    if (dto == null) {
                        parseErrorCount.incrementAndGet();
                        return;
                    }

                    dto.setRecordIndex(sourceRecordIndex);

                    FlowStats stats = classify(dto, prompt, runId);

                    if (stats.llmCalled()) {
                        llmCallCount.incrementAndGet();
                    }

                    if (stats.cacheHit()) {
                        totalCacheHitCount.incrementAndGet();
                    }

                    if (stats.cacheFromLlm()) {
                        llmCacheHitCount.incrementAndGet();
                    }

                    if (stats.cacheFromGuard()) {
                        guardCacheHitCount.incrementAndGet();
                    }

                    if (stats.guardHit()) {
                        directGuardCount.incrementAndGet();
                    }

                    if (stats.notCached()) {
                        notCachedCount.incrementAndGet();
                    }

                    if (stats.invalidModelOutput()) {
                        invalidModelOutputCount.incrementAndGet();
                    }

                    int processed = parsedLineCount.incrementAndGet();

                    if (processed % 1000 == 0) {
                        logProgress(
                                processed,
                                llmCallCount.get(),
                                totalCacheHitCount.get(),
                                llmCacheHitCount.get(),
                                guardCacheHitCount.get(),
                                directGuardCount.get(),
                                notCachedCount.get()
                        );
                    }
                });
            }
            flushEvaluations();
            validateProcessedScope(rawLineCount.get(), parsedLineCount.get(), parseErrorCount.get());

            finishRun(
                    run,
                    "COMPLETED",
                    null,
                    processingStartNanos,
                    rawLineCount.get(),
                    parsedLineCount.get(),
                    parseErrorCount.get(),
                    llmCallCount.get(),
                    totalCacheHitCount.get(),
                    llmCacheHitCount.get(),
                    guardCacheHitCount.get(),
                    directGuardCount.get(),
                    notCachedCount.get(),
                    invalidModelOutputCount.get()
            );
        } catch (IOException | RuntimeException exception) {
            try {
                flushEvaluations();
            } catch (RuntimeException flushFailure) {
                exception.addSuppressed(flushFailure);
            }
            finishRun(
                    run,
                    "FAILED",
                    exception.getClass().getSimpleName() + ": " + exception.getMessage(),
                    processingStartNanos,
                    rawLineCount.get(),
                    parsedLineCount.get(),
                    parseErrorCount.get(),
                    llmCallCount.get(),
                    totalCacheHitCount.get(),
                    llmCacheHitCount.get(),
                    guardCacheHitCount.get(),
                    directGuardCount.get(),
                    notCachedCount.get(),
                    invalidModelOutputCount.get()
            );
            throw exception;
        }

        log.info(
                """
                        Finished BGL evaluation:
                        runId={}
                        rawLines={}
                        parsedLines={}
                        parseErrors={}
                        directLlmCalls={}
                        totalCacheHits={}
                        cacheHitsFromLlm={}
                        cacheHitsFromGuard={}
                        directGuardDecisions={}
                        finalCacheSize={}
                        nonCachedLlmResults={}
                        invalidModelOutputs={}
                        observedTemplates={}
                        templateLabelConflicts={}
                        """,
                runId,
                rawLineCount.get(),
                parsedLineCount.get(),
                parseErrorCount.get(),
                llmCallCount.get(),
                totalCacheHitCount.get(),
                llmCacheHitCount.get(),
                guardCacheHitCount.get(),
                directGuardCount.get(),
                cache.size(),
                notCachedCount.get(),
                invalidModelOutputCount.get(),
                collisionDetector.observedTemplateCount(),
                collisionDetector.conflictCount()
        );
        return run;
    }

    private BglExperimentRun createExperimentRun(
            String runId,
            BglExperimentMode experimentMode,
            PromptSpec prompt,
            Path datasetPath,
            String modelVersion
    ) {
        Runtime runtime = Runtime.getRuntime();
        return BglExperimentRun.builder()
                .runId(runId)
                .experimentBatchId(blankToNull(experimentBatchId))
                .databaseName(blankToNull(databaseName))
                .methodOrder(methodOrder)
                .status("RUNNING")
                .startedAt(Instant.now())
                .classificationMode(experimentMode.classificationMode())
                .experimentMode(experimentMode)
                .promptVersion(prompt.version())
                .promptSha256(sha256(prompt.prompt()))
                .prompt(prompt.prompt())
                .normalizationVersion(BglTemplateExtractor.NORMALIZATION_VERSION)
                .modelInputSchemaVersion(BglTemplateExtractor.MODEL_INPUT_SCHEMA_VERSION)
                .templateKeyVersion(BglTemplateExtractor.TEMPLATE_KEY_VERSION)
                .guardVersion(BglTemplateGuard.GUARD_VERSION)
                .cachePolicyVersion(BglTemplateValidationService.CACHE_POLICY_VERSION)
                .datasetPath(datasetPath.toString())
                .maxRecords(maxRecords > 0 ? maxRecords : fullDatasetLineCount)
                .evaluationScope(evaluationScope)
                .recordLimitExplicit(recordLimitExplicit)
                .fullDatasetLineCount(fullDatasetLineCount)
                .officialThesisRun(officialThesisRun)
                .modelName(ollamaProperties.getModelName())
                .modelVersion(modelVersion)
                .modelDigest(modelVersion)
                .format(ollamaProperties.getFormat())
                .thinkingEnabled(ollamaProperties.isThinking())
                .temperature(ollamaProperties.getOptions().getTemperature())
                .topP(ollamaProperties.getOptions().getTopP())
                .repeatPenalty(ollamaProperties.getOptions().getRepeatPenalty())
                .seed(ollamaProperties.getOptions().getSeed())
                .numCtx(ollamaProperties.getOptions().getNumCtx())
                .numPredict(ollamaProperties.getOptions().getNumPredict())
                .connectTimeoutMs(ollamaProperties.getTimeouts().getConnect().toMillis())
                .responseTimeoutMs(ollamaProperties.getTimeouts().getResponse().toMillis())
                .maxAttempts(ollamaProperties.getRetry().getMaxAttempts())
                .retryInitialBackoffMs(ollamaProperties.getRetry().getInitialBackoff().toMillis())
                .retryMaxBackoffMs(ollamaProperties.getRetry().getMaxBackoff().toMillis())
                .keepAlive(ollamaProperties.getKeepAlive())
                .templateCacheEnabled(cacheEnabled)
                .templateGuardEnabled(guardEnabled)
                .validateBeforeCache(validateBeforeCache)
                .includeMetadataInTemplateKey(includeMetadata)
                .gitCommit(gitCommit)
                .worktreeClean(worktreeClean)
                .javaVersion(System.getProperty("java.version"))
                .osName(System.getProperty("os.name"))
                .osArch(System.getProperty("os.arch"))
                .availableProcessors(runtime.availableProcessors())
                .maxJvmMemoryBytes(runtime.maxMemory())
                .build();
    }

    private void validateModeConfiguration(BglExperimentMode mode) {
        if (guardEnabled != mode.guardEnabled()) {
            throw new IllegalStateException("Experiment mode and Rule Guard setting conflict");
        }
        if (officialThesisRun) {
            if (!mode.databaseName().equals(databaseName) || mode.methodOrder() != methodOrder) {
                throw new IllegalStateException("Official run metadata conflicts with experiment mode " + mode);
            }
            if (gitCommit == null || gitCommit.isBlank() || "UNRECORDED".equalsIgnoreCase(gitCommit)) {
                throw new IllegalStateException("GIT_COMMIT must identify the exact source revision for an official run");
            }
            if (!worktreeClean) {
                throw new IllegalStateException("Official runs require a clean committed worktree");
            }
            if (!cacheEnabled || !validateBeforeCache || !includeMetadata) {
                throw new IllegalStateException("Official runs require template cache, cache validation, and metadata-bearing template keys");
            }
        }
    }

    private void finishRun(
            BglExperimentRun run,
            String status,
            String failureMessage,
            long processingStartNanos,
            int rawLines,
            int parsedLines,
            int parseErrors,
            int llmCalls,
            int totalCacheHits,
            int llmCacheHits,
            int guardCacheHits,
            int directGuardDecisions,
            int nonCachedResults,
            int invalidModelOutputs
    ) {
        long processingDurationMs = (System.nanoTime() - processingStartNanos) / 1_000_000L;
        run.setStatus(status);
        run.setFinishedAt(Instant.now());
        run.setFailureMessage(failureMessage);
        run.setRawLineCount(rawLines);
        run.setParsedLineCount(parsedLines);
        run.setParseErrorCount(parseErrors);
        if (run.getMaxRecords() <= 0) {
            run.setMaxRecords(rawLines);
        }
        if (run.getFullDatasetLineCount() <= 0 && evaluationScope.isFullDataset()) {
            run.setFullDatasetLineCount(rawLines);
        }
        run.setEvaluationCoveragePercentage(
                run.getFullDatasetLineCount() <= 0
                        ? 0.0
                        : parsedLines * 100.0 / run.getFullDatasetLineCount()
        );
        run.setDirectLlmCalls(llmCalls);
        run.setTotalCacheHits(totalCacheHits);
        run.setCacheHitsFromLlm(llmCacheHits);
        run.setCacheHitsFromGuard(guardCacheHits);
        run.setDirectGuardDecisions(directGuardDecisions);
        run.setNonCachedLlmResults(nonCachedResults);
        run.setInvalidModelOutputs(invalidModelOutputs);
        run.setFinalCacheSize(cache.size());
        run.setObservedTemplateCount(collisionDetector.observedTemplateCount());
        run.setTemplateLabelConflictCount(collisionDetector.conflictCount());
        run.setProcessingDurationMs(processingDurationMs);
        run.setThroughputLinesPerSecond(
                processingDurationMs == 0 ? 0 : parsedLines * 1000.0 / processingDurationMs
        );
        runRepository.save(run);
    }

    private void validateProcessedScope(int rawLines, int parsedLines, int parseErrors) {
        if (parsedLines + parseErrors != rawLines) {
            throw new IllegalStateException("Parsed records plus parse errors must equal processed raw records");
        }
        if (evaluationScope.isFullDataset()) {
            if (fullDatasetLineCount > 0 && rawLines != fullDatasetLineCount) {
                throw new IllegalStateException("FULL_DATASET expected " + fullDatasetLineCount
                        + " raw records but processed " + rawLines);
            }
            if (officialThesisRun && (parseErrors != 0 || parsedLines != rawLines)) {
                throw new IllegalStateException("Official FULL_DATASET run requires zero parse errors and every raw record evaluated");
            }
        } else if (rawLines != maxRecords) {
            throw new IllegalStateException("LIMITED_FIRST_N expected " + maxRecords
                    + " raw records but processed " + rawLines);
        }
    }

    private String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private void saveEvaluation(LogEvaluation evaluation) {
        evaluationBuffer.add(evaluation);
        if (evaluationBuffer.size() >= Math.max(1, persistenceBatchSize)) {
            flushEvaluations();
        }
    }

    private void flushEvaluations() {
        if (evaluationBuffer.isEmpty()) {
            return;
        }
        repository.saveAll(evaluationBuffer);
        evaluationBuffer.clear();
    }

    private FlowStats classify(
            LogBglEntryDto dto,
            PromptSpec prompt,
            String runId
    ) {
        if (dto == null || dto.getMessage() == null) {
            return FlowStats.EMPTY;
        }

        ClassificationResult truth = groundTruth(dto.getLabel());

        BglTemplate template = BglTemplateExtractor.extract(
                dto,
                includeMetadata
        );

        String cacheKey = createCacheKey(template, prompt);

        /*
         * Stage 1: Template cache
         */
        if (cacheEnabled) {
            Optional<BglCachedClassification> cachedResult =
                    cache.find(cacheKey);

            if (cachedResult.isPresent()) {
                FlowStats stats = processCachedResult(
                        dto,
                        template,
                        truth,
                        cachedResult.get(),
                        prompt,
                        runId
                );
                collisionDetector.observe(cacheKey, truth);
                return stats;
            }
        }

        /*
         * Stage 2: Deterministic Guard
         *
         * This block is skipped completely when:
         *
         * bgl.classification.template-guard.enabled=false
         */
        if (guardEnabled) {
            Optional<BglTemplateGuard.GuardResult> guardResult =
                    BglTemplateGuard.classify(
                            template.normalizedMessage()
                    );

            if (guardResult.isPresent()) {
                processGuardResult(
                        dto,
                        template,
                        cacheKey,
                        truth,
                        guardResult.get(),
                        prompt,
                        runId
                );
                collisionDetector.observe(cacheKey, truth);
                return FlowStats.directGuard();
            }
        }

        /*
         * Stage 3: LLM
         *
         * Both experiment paths use the same shared prompt when they reach the LLM.
         */
        LlmOutcome outcome = processLlmResult(
                dto,
                template,
                cacheKey,
                truth,
                prompt,
                runId
        );
        collisionDetector.observe(cacheKey, truth);
        return FlowStats.directLlm(outcome.cached(), outcome.validOutput());
    }

    private FlowStats processCachedResult(
            LogBglEntryDto dto,
            BglTemplate template,
            ClassificationResult truth,
            BglCachedClassification cached,
            PromptSpec prompt,
            String runId
    ) {
        ClassificationResult prediction = cached.getPrediction();
        BglDecisionSource originalSource = cached.getOriginalDecisionSource();

        saveEvaluation(
                createBaseEvaluation(dto, template, truth, prompt, runId)
                        .aiResult(prediction)
                        .decisionSource(BglDecisionSource.TEMPLATE_CACHE)
                        .cacheSource(originalSource)
                        .matchedTemplatePattern(
                                cached.getMatchedTemplatePattern()
                        )
                        .rawModelOutput(
                                "TEMPLATE_CACHE:"
                                        + originalSource
                                        + ":"
                                        + cached.getRawModelOutput()
                        )
                        .validModelOutput(cached.isValidModelOutput())
                        .correct(truth == prediction)
                        .responseTimeMs(0L)
                        .cacheHit(true)
                        .cacheable(true)
                        .validationStatus(cached.getValidationStatus())
                        .validationReason(cached.getValidationReason())
                        .build()
        );

        return new FlowStats(
                false,
                true,
                originalSource == BglDecisionSource.LLM,
                originalSource == BglDecisionSource.TEMPLATE_GUARD,
                false,
                false,
                false
        );
    }

    private void processGuardResult(
            LogBglEntryDto dto,
            BglTemplate template,
            String cacheKey,
            ClassificationResult truth,
            BglTemplateGuard.GuardResult guardResult,
            PromptSpec prompt,
            String runId
    ) {
        ClassificationResult prediction = guardResult.prediction();
        String matchedRule = guardResult.matchedTemplatePattern();

        String rawOutput =
                "TEMPLATE_GUARD:" + matchedRule;

        String validationReason =
                "Deterministic template guard matched: " + matchedRule;

        saveEvaluation(
                createBaseEvaluation(dto, template, truth, prompt, runId)
                        .aiResult(prediction)
                        .decisionSource(BglDecisionSource.TEMPLATE_GUARD)
                        .cacheSource(null)
                        .matchedTemplatePattern(matchedRule)
                        .rawModelOutput(rawOutput)
                        .validModelOutput(true)
                        .correct(truth == prediction)
                        .responseTimeMs(0L)
                        .cacheHit(false)
                        .cacheable(cacheEnabled)
                        .validationStatus("APPROVED")
                        .validationReason(validationReason)
                        .build()
        );

        if (!cacheEnabled) {
            return;
        }

        cache.putIfCacheable(
                new BglCachedClassification(
                        cacheKey,
                        template.normalizedMessage(),
                        prediction,
                        BglDecisionSource.TEMPLATE_GUARD,
                        matchedRule,
                        prompt.version(),
                        rawOutput,
                        true,
                        true,
                        "APPROVED",
                        validationReason
                )
        );
    }

    private LlmOutcome processLlmResult(
            LogBglEntryDto dto,
            BglTemplate template,
            String cacheKey,
            ClassificationResult truth,
            PromptSpec prompt,
            String runId
    ) {
        long startedAtNanos = System.nanoTime();

        ModelClassificationResponse response =
                callModelAi.classifyWithOllama(template.modelInput(), prompt.prompt());

        long responseTime = (System.nanoTime() - startedAtNanos) / 1_000_000L;

        ClassificationResult prediction = prediction(response);

        boolean validOutput =
                response != null && response.valid();

        String rawOutput = response == null
                ? "NULL_MODEL_RESPONSE"
                : response.rawOutput();

        BglTemplateValidationResult validation =
                validationService.validateForCache(
                        dto.getMessage(),
                        template.normalizedMessage(),
                        prediction
                );

        boolean cacheable = isCacheable(
                prediction,
                validOutput,
                validation
        );

        saveEvaluation(
                createBaseEvaluation(dto, template, truth, prompt, runId)
                        .aiResult(prediction)
                        .decisionSource(BglDecisionSource.LLM)
                        .cacheSource(null)
                        .matchedTemplatePattern(null)
                        .rawModelOutput(rawOutput)
                        .validModelOutput(validOutput)
                        .modelPrediction(response == null ? null : response.prediction())
                        .modelConfidence(response == null || !response.valid() ? null : response.confidence())
                        .modelReason(response == null ? null : response.reason())
                        .modelCategory(response == null ? null : response.category())
                        .modelValidationError(response == null ? "NULL_MODEL_RESPONSE" : response.validationError())
                        .promptTokenCount(response == null ? null : response.promptTokenCount())
                        .outputTokenCount(response == null ? null : response.outputTokenCount())
                        .modelTotalDurationNanos(response == null ? null : response.totalDurationNanos())
                        .modelLoadDurationNanos(response == null ? null : response.loadDurationNanos())
                        .correct(
                                prediction != ClassificationResult.INVALID
                                        && truth == prediction
                        )
                        .responseTimeMs(responseTime)
                        .cacheHit(false)
                        .cacheable(cacheable)
                        .validationStatus(validation.status())
                        .validationReason(validation.reason())
                        .build()
        );

        if (cacheable) {
            cache.putIfCacheable(
                    new BglCachedClassification(
                            cacheKey,
                            template.normalizedMessage(),
                            prediction,
                            BglDecisionSource.LLM,
                            null,
                            prompt.version(),
                            rawOutput,
                            validOutput,
                            true,
                            validation.status(),
                            validation.reason()
                    )
            );
        }

        return new LlmOutcome(cacheable, validOutput);
    }

    private boolean isCacheable(
            ClassificationResult prediction,
            boolean validOutput,
            BglTemplateValidationResult validation
    ) {
        if (!cacheEnabled) {
            return false;
        }

        if (!validOutput) {
            return false;
        }

        if (prediction == null
                || prediction == ClassificationResult.INVALID) {
            return false;
        }

        return !validateBeforeCache || validation.approved();
    }

    private String createCacheKey(
            BglTemplate template,
            PromptSpec prompt
    ) {
        String configuredModel = ollamaProperties.getModelName();
        String modelName =
                configuredModel == null || configuredModel.isBlank()
                        ? "UNKNOWN_MODEL"
                        : configuredModel.trim();

        return "prompt=" + prompt.version()
                + "|model=" + modelName
                + "|" + template.templateKey();
    }

    private LogEvaluation.LogEvaluationBuilder createBaseEvaluation(
            LogBglEntryDto dto,
            BglTemplate template,
            ClassificationResult truth,
            PromptSpec prompt,
            String runId
    ) {
        return LogEvaluation.builder()
                .runId(runId)
                .recordIndex(dto.getRecordIndex())
                .bglCategory(dto.getCategory())
                .bglComponent(dto.getComponent())
                .bglSeverity(dto.getSeverity())
                .log(dto.getMainLog())
                .modelInput(template.modelInput())
                .datasetLabel(dto.getLabel())
                .realResult(truth)
                .logType(LogType.BGL)
                .aiModel(AiModel.OLLAMA)
                .templateKey(template.templateKey())
                .normalizedTemplate(template.normalizedMessage())
                .promptVersion(prompt.version())
                .createdAt(Instant.now());
    }

    private void writeRunId(String runId) throws IOException {
        if (runIdFile == null || runIdFile.isBlank()) {
            return;
        }
        Path path = Path.of(runIdFile).toAbsolutePath().normalize();
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, runId + System.lineSeparator());
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void logProgress(
            int processed,
            int llmCalls,
            int totalCacheHits,
            int llmCacheHits,
            int guardCacheHits,
            int directGuardDecisions,
            int notCached
    ) {
        log.info(
                "Progress: processed={}, directLlmCalls={}, totalCacheHits={}, llmCacheHits={}, guardCacheHits={}, directGuardDecisions={}, cacheSize={}, notCached={}",
                processed,
                llmCalls,
                totalCacheHits,
                llmCacheHits,
                guardCacheHits,
                directGuardDecisions,
                cache.size(),
                notCached
        );
    }

    private record FlowStats(
            boolean llmCalled,
            boolean cacheHit,
            boolean cacheFromLlm,
            boolean cacheFromGuard,
            boolean guardHit,
            boolean notCached,
            boolean invalidModelOutput
    ) {

        private static final FlowStats EMPTY =
                new FlowStats(
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false
                );

        private static FlowStats directGuard() {
            return new FlowStats(
                    false,
                    false,
                    false,
                    false,
                    true,
                    false,
                    false
            );
        }

        private static FlowStats directLlm(boolean cached, boolean validOutput) {
            return new FlowStats(
                    true,
                    false,
                    false,
                    false,
                    false,
                    !cached,
                    !validOutput
            );
        }
    }

    private record LlmOutcome(boolean cached, boolean validOutput) {
    }
}
