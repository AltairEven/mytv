package com.gathin.tvhome;

/** A grant belongs to the current guard instance and uses the elapsed realtime clock. */
final class ViewingAuthorization {
    static final int MAX_MINUTES = 300;
    private volatile long deadline;

    void start(int minutes, long nowElapsed) {
        if (minutes < 1 || minutes > MAX_MINUTES) throw new IllegalArgumentException("Invalid authorization duration");
        deadline = nowElapsed + minutes * 60_000L;
    }

    void end() { deadline = 0; }

    long deadline() { return deadline; }

    ViewingRules.Decision decision(long nowElapsed) {
        long remaining = deadline - nowElapsed;
        return remaining > 0
                ? new ViewingRules.Decision(true, ViewingRules.Reason.TEMPORARY_AUTHORIZATION, remaining)
                : null;
    }
}
