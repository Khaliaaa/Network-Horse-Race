
package edu.uwf.cop4027.shared;

import edu.uwf.cop4027.race.*;
import java.util.ArrayList;
import java.util.List;

public final class Protocol {

    private Protocol() {
    }

    public static String encodeSnapshot(RaceSnapshot state) {
        StringBuilder message = new StringBuilder("STATE");

        message.append("|").append(state.roundId());
        message.append("|").append(state.revision());
        message.append("|").append(state.phase());
        message.append("|").append(state.countdownSecondsRemaining());
        message.append("|").append(state.connectedClientCount());
        message.append("|").append(value(state.winningHorse()));
        message.append("|").append(value(state.winningClientId()));
        message.append("|").append(value(state.elapsedSeconds()));

        for (HorseState horse : state.horses()) {
            message.append("|").append(horse.number());
            message.append("|").append(horse.position());
            message.append("|").append(value(horse.ownerClientId()));
        }

        return message.toString();
    }

    public static RaceSnapshot decodeSnapshot(String message) {
        String[] fields = message.split("\\|", -1);

        if (fields.length != 27 || !fields[0].equals("STATE")) {
            throw new IllegalArgumentException("Invalid state message.");
        }

        long round = Long.parseLong(fields[1]);
        long revision = Long.parseLong(fields[2]);
        RacePhase phase = RacePhase.valueOf(fields[3]);
        int countdown = Integer.parseInt(fields[4]);
        int clients = Integer.parseInt(fields[5]);

        Integer winner = fields[6].isEmpty()
                ? null : Integer.valueOf(fields[6]);

        String winningClient = fields[7].isEmpty()
                ? null : fields[7];

        Double elapsed = fields[8].isEmpty()
                ? null : Double.valueOf(fields[8]);

        List<HorseState> horses = new ArrayList<>();

        for (int i = 9; i < fields.length; i += 3) {
            int number = Integer.parseInt(fields[i]);
            int position = Integer.parseInt(fields[i + 1]);

            String owner = fields[i + 2].isEmpty()
                    ? null : fields[i + 2];

            horses.add(new HorseState(number, position, owner));
        }

        return new RaceSnapshot(
                round, revision, phase, countdown, clients,
                horses, winner, winningClient, elapsed
        );
    }

    private static String value(Object object) {
        return object == null ? "" : object.toString();
    }
}
