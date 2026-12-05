
package edu.uwf.cop4027.server;

import edu.uwf.cop4027.race.*;
import edu.uwf.cop4027.shared.Protocol;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public class ClientHandler implements Runnable {

    private final Socket socket;
    private final RaceServer server;

    private final BlockingQueue<String> outgoing =
            new ArrayBlockingQueue<>(256);

    private final AtomicBoolean closed = new AtomicBoolean(false);

    private String clientId;
    private Thread sender;

    private long lastRound = -1;
    private long lastRevision = -1;

    public ClientHandler(Socket socket, RaceServer server) {
        this.socket = socket;
        this.server = server;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientId() {
        return clientId;
    }

    public void send(String message) {
        if (!closed.get() && !outgoing.offer(message)) {
            // Disconnect clients that cannot keep up.
            Thread.ofVirtual().start(this::close);
        }
    }

    public synchronized void sendSnapshot(RaceSnapshot snapshot) {

        if (snapshot.roundId() < lastRound ||
                (snapshot.roundId() == lastRound &&
                 snapshot.revision() <= lastRevision)) {
            return;
        }

        lastRound = snapshot.roundId();
        lastRevision = snapshot.revision();

        send(Protocol.encodeSnapshot(snapshot));
    }

    @Override
    public void run() {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(
                            socket.getInputStream(),
                            StandardCharsets.UTF_8));

            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(
                            socket.getOutputStream(),
                            StandardCharsets.UTF_8));

            sender = Thread.ofVirtual().start(() -> {
                try {
                    while (!closed.get()) {
                        String message = outgoing.take();

                        writer.write(message);
                        writer.newLine();
                        writer.flush();
                    }
                } catch (IOException | InterruptedException e) {
                    close();
                }
            });

            server.register(this);

            String message;

            while (!closed.get() &&
                    (message = reader.readLine()) != null) {

                if (message.equals("DISCONNECT")) {
                    break;
                }

                handleCommand(message);
            }

        } catch (IOException e) {
            System.out.println("Client connection ended.");
        } finally {
            close();
        }
    }

    private void handleCommand(String message) {

        String[] fields = message.split("\\|", -1);
        RaceEngine engine = server.getEngine();

        try {
            if (fields.length < 2) {
                throw new IllegalArgumentException(
                        "Missing round identifier.");
            }

            long round = Long.parseLong(fields[1]);

            if (round < 1) {
                throw new IllegalArgumentException(
                        "Invalid round identifier.");
            }

            RaceActionResult result;

            switch (fields[0]) {

                case "SELECT":
                    requireFields(fields, 3);

                    int horse = Integer.parseInt(fields[2]);

                    result = engine.selectHorse(
                            clientId, round, horse);
                    break;

                case "WATCH":
                    requireFields(fields, 2);

                    result = engine.watchOnly(clientId, round);
                    break;

                case "START":
                    requireFields(fields, 2);

                    result = engine.startEarly(clientId, round);
                    break;

                case "NEW":
                    requireFields(fields, 2);

                    result = engine.requestNewRace(clientId, round);
                    break;

                default:
                    throw new IllegalArgumentException(
                            "Unknown command.");
            }

            send((result.accepted() ? "OK|" : "ERROR|")
                    + result.message());

        } catch (IllegalArgumentException e) {
            send("ERROR|Invalid request: " + e.getMessage());
        }
    }

    private void requireFields(String[] fields, int expected) {
        if (fields.length != expected) {
            throw new IllegalArgumentException(
                    "Incorrect number of fields.");
        }
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        try {
            socket.close();
        } catch (IOException ignored) {
        }

        if (sender != null) {
            sender.interrupt();
        }

        server.unregister(this);
    }
}
