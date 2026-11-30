package edu.uwf.cop4027.race;

import java.util.List;

/** Immutable view of the shared race state, safe to pass to networking/UI code. */
public record RaceSnapshot(
        long roundId,
        long revision,
        RacePhase phase,
        int countdownSecondsRemaining,
        int connectedClientCount,
        List<HorseState> horses,
        Integer winningHorse,
        String winningClientId,
        Double elapsedSeconds) {

    public RaceSnapshot {
        horses = List.copyOf(horses);
    }
}
