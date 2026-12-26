package com.testthispuppy;

/** Native runner counters; null is unknown, not zero. */
record TestCounts(Long discovered, Long passed, Long failed, Long skipped, Long todo, Long cancelled) {
    static TestCounts unknown() { return new TestCounts(null, null, null, null, null, null); }
    static TestCounts one(boolean pass) { return new TestCounts(1L, pass ? 1L : 0L, pass ? 0L : 1L, 0L, 0L, 0L); }
    boolean observed() { return positive(passed) || positive(failed); }
    boolean hasFailures() { return positive(failed); }
    boolean completePass() {
        return discovered != null && discovered > 0 && discovered.equals(passed)
                && Long.valueOf(0).equals(failed) && Long.valueOf(0).equals(skipped)
                && !positive(todo) && !positive(cancelled);
    }
    boolean knownIncomplete() {
        return Long.valueOf(0).equals(discovered) || positive(skipped) || positive(todo) || positive(cancelled);
    }
    private static boolean positive(Long value) { return value != null && value > 0; }
}
