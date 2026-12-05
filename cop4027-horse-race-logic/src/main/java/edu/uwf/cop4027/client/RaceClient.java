
package edu.uwf.cop4027.client;

import java.io.*;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class RaceClient implements AutoCloseable {

    private final String host;
    private final int port;

    private final Consumer<String> messageListener;
    private final Consumer<String> statusListener;

    private final BlockingQueue<String> outgoing =
            new ArrayBlockingQueue<>(128);

    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile Socket socket;
    private volatile Thread sender;

    public RaceClient(
            String host,
            int port,
            Consumer<String> messageListener,
            Consumer<String> statusListener) {

        this.host = host;
        this.port = port;
        this.messageListener = messageListener;
        this.statusListener = statusListener;
    }

    public void connect() {
        Thread.ofVirtual().start(this::runConnection);
    }

    private void runConnection() {
        try {
            socket = new Socket();

            if (closed.get()) {
                socket.close();
                return;
            }

            socket.connect(new InetSocketAddress(host, port), 5000);

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(
                            socket.getInputStream(),
                            StandardCharsets.UTF_8));

            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(
                            socket.getOutputStream(),
                            StandardCharsets.UTF_8));

            statusListener.accept("Connected");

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

            String message;

            while (!closed.get() &&
                    (message = reader.readLine()) != null) {

                messageListener.accept(message);
            }

        } catch (IOException e) {
            if (!closed.get()) {
                statusListener.accept(
                        "Connection failed: " + e.getMessage());
            }
        } finally {
            close();
        }
    }

    public void send(String message) {
        if (!closed.get() && !outgoing.offer(message)) {
            statusListener.accept("Outgoing queue is full.");
            close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
        }

        if (sender != null) {
            sender.interrupt();
        }

        statusListener.accept("Disconnected");
    }
}
