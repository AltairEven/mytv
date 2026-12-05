package com.gathin.tvhome;

/** One PIN result can open the library once, on the Home activity that requested it. */
final class LibraryPinGate {
    private enum State { CLOSED, VERIFYING, APPROVED }
    private State state = State.CLOSED;

    boolean begin() {
        if (state != State.CLOSED) return false;
        state = State.VERIFYING;
        return true;
    }

    void result(boolean accepted) {
        if (state == State.VERIFYING) state = accepted ? State.APPROVED : State.CLOSED;
    }

    boolean takeApproval() {
        if (state != State.APPROVED) return false;
        state = State.CLOSED;
        return true;
    }

    void pause() {
        // Opening the PIN activity itself pauses Home. Only an unused result expires here.
        if (state == State.APPROVED) cancel();
    }

    void cancel() {
        state = State.CLOSED;
    }
}
