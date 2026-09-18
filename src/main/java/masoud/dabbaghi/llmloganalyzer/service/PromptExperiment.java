package masoud.dabbaghi.llmloganalyzer.service;

/**
 * @deprecated Historical persistence identifier. Experiment mode is represented by
 * {@code BglExperimentMode}; both legacy values now select the same prompt identity.
 */
@Deprecated
public enum PromptExperiment {
    TEMPLATE_AWARE_FINAL,
    TEMPLATE_AWARE_PROMPT_ONLY
}
