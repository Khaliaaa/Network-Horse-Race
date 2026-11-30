package edu.uwf.cop4027.race;

/** Immutable state for one horse in a published race snapshot. */
public record HorseState(int number, int position, String ownerClientId) {
    public boolean isAvailable() {
        return ownerClientId == null;
    }
}
