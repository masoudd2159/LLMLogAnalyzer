package masoud.dabbaghi.llmloganalyzer.evaluation;

/** Authoritative identity and frozen mode-dependent settings for the two treatments. */
public enum BglExperimentMode {
    HYBRID(true, "HYBRID_GUARD_AND_LLM", "hybrid", 1),
    PROMPT_ONLY(false, "PROMPT_ONLY_LLM", "prompt_only", 2);

    private final boolean guardEnabled;
    private final String classificationMode;
    private final String databaseName;
    private final int methodOrder;

    BglExperimentMode(boolean guardEnabled, String classificationMode, String databaseName, int methodOrder) {
        this.guardEnabled = guardEnabled;
        this.classificationMode = classificationMode;
        this.databaseName = databaseName;
        this.methodOrder = methodOrder;
    }

    public boolean guardEnabled() { return guardEnabled; }
    public String classificationMode() { return classificationMode; }
    public String databaseName() { return databaseName; }
    public int methodOrder() { return methodOrder; }

    public static BglExperimentMode fromGuardEnabled(boolean enabled) {
        return enabled ? HYBRID : PROMPT_ONLY;
    }
}
