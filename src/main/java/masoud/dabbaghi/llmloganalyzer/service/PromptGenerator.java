package masoud.dabbaghi.llmloganalyzer.service;

import java.util.List;

public class PromptGenerator {

    /** Canonical model instructions shared by both thesis experiment paths. */
    public static final String SHARED_LOG_CLASSIFICATION_PROMPT = """
            You are a binary classifier for individual system log records.

            OBJECTIVE AND LABELS

            Classify the current log record using only the observable evidence contained in that record.

            normal = routine operation, informational or diagnostic state, corrected or retryable
            condition, or a user/environment condition that does not indicate an actual unresolved failure.

            anomaly = evidence that a system component, runtime, storage, network, communication channel,
            service, process, or job failed, became unavailable, terminated unexpectedly, or entered a
            clearly abnormal operational state.

            CLASSIFICATION INSTRUCTIONS

            - Evaluate only the current record.
            - Do not assume context from preceding or subsequent records.
            - Use the available fields and message content only as evidence contained in the current record.
            - Do not classify a record solely from severity, category, or the presence of a single keyword.
            - Base the prediction on the combined evidence available in the record.
            - Distinguish diagnostic or informational state reporting from an actual failure condition.
            - Treat corrected, recovered, or explicitly retryable conditions as normal unless the record
              also contains clear evidence of an unresolved failure.
            - Do not use dataset class frequency, class prevalence, or information not contained in the record.
            - Do not infer consequences or failure impact that are not supported by the observable evidence.
            - Apply the same decision criteria consistently to every record.

            OUTPUT CONTRACT

            Return exactly one compact JSON object and no Markdown, commentary, or surrounding text:

            {"prediction":"normal|anomaly","confidence":0.0,"reason":"short evidence-based explanation","category":"hardware|software|network|storage|job|diagnostic|environment|unknown"}

            prediction must be exactly normal or anomaly.

            confidence must be a JSON number from 0.0 through 1.0.

            reason must be at most one short sentence and must refer only to observable evidence
            from the current record.

            category must be exactly one of:
            hardware, software, network, storage, job, diagnostic, environment, unknown.

            Do not provide hidden reasoning, chain-of-thought, intermediate analysis, or alternative answers.
            """;

    public static final String SHARED_PROMPT_VERSION =
            "LOG_BINARY_SHARED_V1";

    private PromptGenerator() {
    }

    private static PromptSpec sharedPrompt() {
        return new PromptSpec(
                SHARED_PROMPT_VERSION,
                SHARED_LOG_CLASSIFICATION_PROMPT
        );
    }

    public static List<PromptSpec> bglPromptExperiments() {
        return List.of(sharedPrompt(), sharedPrompt());
    }

    /** Kept for backward compatibility. */
    public static PromptSpec finalBglPrompt() {
        return sharedPrompt();
    }

    /** The parameter selects no prompt property; experiment identity is held separately. */
    public static PromptSpec finalBglPrompt(boolean guardEnabled) {
        return sharedPrompt();
    }

    /** Historical per-record field mapping; not prompt identity. */
    @Deprecated
    public static PromptExperiment legacyExperiment(boolean guardEnabled) {
        return guardEnabled ? PromptExperiment.TEMPLATE_AWARE_FINAL : PromptExperiment.TEMPLATE_AWARE_PROMPT_ONLY;
    }
}
