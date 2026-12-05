
package edu.uwf.cop4027.server;

import edu.uwf.cop4027.race.*;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;

public class RaceServer {

public static final int DEFAULT_PORT = 5001;

    private final Set<ClientHandler> clients = new HashSet<>();
    private final RaceEngine engine;

    public RaceServer() {
        engine = new RaceEngine(this::broadcast);
    }

    public synchronized void register(ClientHandler client) {
        String clientId = engine.connectClient();

        client.setClientId(clientId);
        client.send("IDENTITY|" + clientId);

        clients.add(client);
        client.sendSnapshot(engine.snapshot());
    }

    public synchronized void unregister(ClientHandler client) {
        if (clients.remove(client)) {
            engine.disconnectClient(client.getClientId());
        }
    }

    private synchronized void broadcast(RaceSnapshot snapshot) {
        for (ClientHandler client : clients) {
            client.sendSnapshot(snapshot);
        }
    }

    public RaceEngine getEngine() {
        return engine;
    }

    public void start(int port) throws IOException {
        try (ServerSocket serverSocket = new ServerSocket(port)) {

            System.out.println("Horse Race Server started.");
            System.out.println("Listening on port " + port);

            while (true) {
                Socket socket = serverSocket.accept();

                ClientHandler handler =
                        new ClientHandler(socket, this);

                Thread.ofVirtual().start(handler);
            }
        } finally {
            engine.close();
        }
    }

    public static void main(String[] args) {
        try {
            int port = args.length > 0
                    ? Integer.parseInt(args[0])
                    : DEFAULT_PORT;

            new RaceServer().start(port);

        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Server error: " + e.getMessage());
        }
    }
}
