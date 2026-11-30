package edu.uwf.cop4027.race;

/** Result and current state for a client request handled by RaceEngine. */
public record RaceActionResult(boolean accepted, String message, RaceSnapshot snapshot) {
}
