package local.governance.guard;

/**
 * An operator-authored LLM-judge skill. The judge model runs in an independent
 * upstream session for each evaluated prompt and must return a bounded verdict.
 */
public record GuardSkill(
        String key,
        String name,
        String instructions,
        String model,
        GuardOutcome outcome,
        Integer samplingRate,
        boolean enabled) {

    public int effectiveSamplingRate() {
        return samplingRate == null ? 100 : Math.max(0, Math.min(100, samplingRate));
    }
}
