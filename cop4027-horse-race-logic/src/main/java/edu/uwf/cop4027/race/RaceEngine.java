package edu.uwf.cop4027.race;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Contains race rules and synchronization. This class currently has no TCP or JavaFX code.
 * 
 * This is all sort of theoretical as I haven't written any actual tests, but I'm fairly
 * certain this is a solid foundation. Please shoot me a message if there's anything you need that I
 * didn't add! Also feel free to make any changes to make this work better for your end.
 * 
 * -Jerome
 */
public final class RaceEngine implements AutoCloseable {
    public static final int HORSE_COUNT = 6;
    public static final int FINISH_POSITION = 100;
    public static final int COUNTDOWN_SECONDS = 20;

    private final Object stateLock = new Object();
    private final Consumer<RaceSnapshot> stateListener;
    private final ExecutorService horseWorkers;
    private final ScheduledExecutorService timer;
    private final ExecutorService stateEvents;

    // Access all fields below only while holding stateLock.
    private final Map<String, Integer> clientSelections = new LinkedHashMap<>();
    private final Map<Integer, String> horseOwners = new LinkedHashMap<>();
    private final Set<String> connectedClientIds = new HashSet<>();
    private final int[] positions = new int[HORSE_COUNT];
    private RacePhase phase = RacePhase.WAITING;
    private long roundId = 1;
    private long revision;
    private long nextClientNumber = 1;
    private int connectedClientCount;
    private Integer winningHorse;
    private String winningClientId;
    private Double elapsedSeconds;
    private long startedAtNanos;
    private long countdownDeadlineNanos;
    private long countdownToken;
    private int lastPublishedCountdown = -1;
    private ScheduledFuture<?> countdownTask;
    private boolean closed;

    /**
     * @param stateListener receives ordered snapshots on a dedicated event thread;
     *                      it must not perform blocking socket writes
     */
    public RaceEngine(Consumer<RaceSnapshot> stateListener) {
        this.stateListener = Objects.requireNonNull(stateListener, "stateListener");
        horseWorkers = Executors.newFixedThreadPool(HORSE_COUNT, namedDaemonFactory("horse-worker-"));
        timer = Executors.newSingleThreadScheduledExecutor(namedDaemonFactory("race-timer-"));
        stateEvents = Executors.newSingleThreadExecutor(namedDaemonFactory("race-events-"));
        for (int horse = 1; horse <= HORSE_COUNT; horse++) {
            horseOwners.put(horse, null);
        }
    }

    /** Registers a new TCP connection and returns its unique connection identity. */
    public String connectClient() {
        synchronized (stateLock) {
            if (closed) {
                throw new IllegalStateException("Race engine is closed");
            }
            String clientId = "Client " + nextClientNumber++;
            connectedClientIds.add(clientId);
            connectedClientCount++;
            if (phase == RacePhase.WAITING && connectedClientCount == 1) {
                beginCountdownLocked();
            }
            publishLocked();
            return clientId;
        }
    }

    /**
     * Removes a connection. A waiting client's selection is released. A running client's
     * frozen selection remains attached to the horse and can still win.
     */
    public void disconnectClient(String clientId) {
        synchronized (stateLock) {
            if (closed || clientId == null || !connectedClientIds.remove(clientId)) {
                return;
            }
            boolean hadSelection = clientSelections.containsKey(clientId);
            Integer horse = clientSelections.remove(clientId);
            connectedClientCount--;
            if (phase == RacePhase.WAITING && hadSelection) {
                horseOwners.put(horse, null);
            }
            if (phase == RacePhase.WAITING && connectedClientCount == 0) {
                cancelCountdownLocked();
            }
            publishLocked();
        }
    }

    /** Selects a horse if it is free, or atomically swaps the client's current choice. */
    public RaceActionResult selectHorse(String clientId, long expectedRoundId, int horseNumber) {
        synchronized (stateLock) {
            RaceActionResult error = validateRequestLocked(clientId, expectedRoundId, RacePhase.WAITING);
            if (error != null) {
                return error;
            }
            if (!isValidHorse(horseNumber)) {
                return resultLocked(false, "Horse number must be from 1 through 6.");
            }
            Integer currentHorse = clientSelections.get(clientId);
            if (currentHorse != null && currentHorse == horseNumber) {
                return resultLocked(true, "Selection unchanged.");
            }
            String owner = horseOwners.get(horseNumber);
            if (owner != null) {
                return resultLocked(false, "That horse is unavailable.");
            }
            if (currentHorse != null) {
                horseOwners.put(currentHorse, null);
            }
            clientSelections.put(clientId, horseNumber);
            horseOwners.put(horseNumber, clientId);
            publishLocked();
            return resultLocked(true, "Horse selected.");
        }
    }

    /** Releases the client's selection while the round is waiting. */
    public RaceActionResult watchOnly(String clientId, long expectedRoundId) {
        synchronized (stateLock) {
            RaceActionResult error = validateRequestLocked(clientId, expectedRoundId, RacePhase.WAITING);
            if (error != null) {
                return error;
            }
            Integer previousHorse = clientSelections.remove(clientId);
            if (previousHorse != null) {
                horseOwners.put(previousHorse, null);
                publishLocked();
            }
            return resultLocked(true, "Watching only.");
        }
    }

    /** Starts immediately if the request arrives while this round is waiting. */
    public RaceActionResult startEarly(String clientId, long expectedRoundId) {
        synchronized (stateLock) {
            RaceActionResult error = validateClientAndRoundLocked(clientId, expectedRoundId);
            if (error != null) {
                return error;
            }
            if (phase != RacePhase.WAITING) {
                return resultLocked(false, "The race is not waiting.");
            }
            startRaceLocked();
            return resultLocked(true, "Race started.");
        }
    }

    /** Creates exactly one new round after a finish; concurrent callers see the new round. */
    public RaceActionResult requestNewRace(String clientId, long expectedRoundId) {
        synchronized (stateLock) {
            RaceActionResult error = validateClientAndRoundLocked(clientId, expectedRoundId);
            if (error != null) {
                return error;
            }
            if (phase != RacePhase.FINISHED) {
                return resultLocked(false, "A new race is available after the current race finishes.");
            }
            clearRoundLocked();
            roundId++;
            phase = RacePhase.WAITING;
            if (connectedClientCount > 0) {
                beginCountdownLocked();
            }
            publishLocked();
            return resultLocked(true, "New race created.");
        }
    }

    /** Returns an up-to-date snapshot, including a live countdown value. */
    public RaceSnapshot snapshot() {
        synchronized (stateLock) {
            return snapshotLocked();
        }
    }

    private RaceActionResult validateRequestLocked(String clientId, long expectedRoundId, RacePhase requiredPhase) {
        RaceActionResult error = validateClientAndRoundLocked(clientId, expectedRoundId);
        if (error != null) {
            return error;
        }
        if (phase != requiredPhase) {
            return resultLocked(false, "This action is not allowed during " + phase + ".");
        }
        return null;
    }

    private RaceActionResult validateClientAndRoundLocked(String clientId, long expectedRoundId) {
        if (closed) {
            return resultLocked(false, "Race server is shutting down.");
        }
        if (clientId == null || !connectedClientIds.contains(clientId)) {
            return resultLocked(false, "Unknown or disconnected client.");
        }
        if (expectedRoundId != roundId) {
            return resultLocked(false, "Request belongs to an old race round.");
        }
        return null;
    }

    private void beginCountdownLocked() {
        cancelCountdownLocked();
        long thisRound = roundId;
        long thisToken = ++countdownToken;
        countdownDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(COUNTDOWN_SECONDS);
        lastPublishedCountdown = COUNTDOWN_SECONDS;
        countdownTask = timer.scheduleAtFixedRate(
                () -> countdownTick(thisRound, thisToken), 1, 1, TimeUnit.SECONDS);
    }

    private void countdownTick(long expectedRoundId, long expectedToken) {
        synchronized (stateLock) {
            if (closed || phase != RacePhase.WAITING || roundId != expectedRoundId
                    || countdownToken != expectedToken || connectedClientCount == 0) {
                return;
            }
            int remaining = countdownRemainingLocked();
            if (remaining <= 0) {
                startRaceLocked();
            } else if (remaining != lastPublishedCountdown) {
                lastPublishedCountdown = remaining;
                publishLocked();
            }
        }
    }

    private int countdownRemainingLocked() {
        long nanosLeft = countdownDeadlineNanos - System.nanoTime();
        if (nanosLeft <= 0) {
            return 0;
        }
        return (int) Math.ceil((double) nanosLeft / TimeUnit.SECONDS.toNanos(1));
    }

    private void cancelCountdownLocked() {
        countdownToken++;
        if (countdownTask != null) {
            countdownTask.cancel(false);
            countdownTask = null;
        }
        countdownDeadlineNanos = 0;
        lastPublishedCountdown = -1;
    }

    /** Must be called under stateLock. Manual and timed starts share this transition. */
    private void startRaceLocked() {
        if (closed || phase != RacePhase.WAITING || connectedClientCount == 0) {
            return;
        }
        cancelCountdownLocked();
        phase = RacePhase.RUNNING;
        startedAtNanos = System.nanoTime();
        publishLocked();
        long runningRound = roundId;
        for (int horse = 1; horse <= HORSE_COUNT; horse++) {
            final int horseNumber = horse;
            horseWorkers.execute(() -> runHorse(runningRound, horseNumber));
        }
    }

    private void runHorse(long runningRound, int horseNumber) {
        Random random = new Random();
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(100 + random.nextInt(101));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            synchronized (stateLock) {
                if (closed || phase != RacePhase.RUNNING || roundId != runningRound) {
                    return;
                }
                int index = horseNumber - 1;
                positions[index] = Math.min(FINISH_POSITION, positions[index] + 1 + random.nextInt(3));
                if (positions[index] >= FINISH_POSITION) {
                    finishRaceLocked(horseNumber, runningRound);
                    return;
                }
                publishLocked();
            }
        }
    }

    /** Must be called under stateLock; the phase change makes all other workers exit. */
    private void finishRaceLocked(int horseNumber, long runningRound) {
        if (phase != RacePhase.RUNNING || roundId != runningRound) {
            return;
        }
        winningHorse = horseNumber;
        winningClientId = horseOwners.get(horseNumber);
        elapsedSeconds = (System.nanoTime() - startedAtNanos) / 1_000_000_000.0;
        phase = RacePhase.FINISHED;
        publishLocked();
    }

    private void clearRoundLocked() {
        cancelCountdownLocked();
        clientSelections.clear();
        for (int horse = 1; horse <= HORSE_COUNT; horse++) {
            horseOwners.put(horse, null);
            positions[horse - 1] = 0;
        }
        winningHorse = null;
        winningClientId = null;
        elapsedSeconds = null;
        startedAtNanos = 0;
    }

    private void publishLocked() {
        revision++;
        RaceSnapshot eventSnapshot = snapshotLocked();
        // Enqueue while holding stateLock to preserve revision order; the callback runs elsewhere.
        try {
            stateEvents.execute(() -> {
                try {
                    stateListener.accept(eventSnapshot);
                } catch (RuntimeException ignored) {
                    // A failed listener must not stop race workers or event delivery.
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // close() may shut down event delivery while a delayed timer is waking.
        }
    }

    private RaceSnapshot snapshotLocked() {
        List<HorseState> horses = new ArrayList<>(HORSE_COUNT);
        for (int horse = 1; horse <= HORSE_COUNT; horse++) {
            horses.add(new HorseState(horse, positions[horse - 1], horseOwners.get(horse)));
        }
        int countdown = phase == RacePhase.WAITING && countdownDeadlineNanos != 0
                ? countdownRemainingLocked() : 0;
        return new RaceSnapshot(roundId, revision, phase, countdown, connectedClientCount,
                horses, winningHorse, winningClientId, elapsedSeconds);
    }

    private RaceActionResult resultLocked(boolean accepted, String message) {
        return new RaceActionResult(accepted, message, snapshotLocked());
    }

    private static boolean isValidHorse(int horseNumber) {
        return horseNumber >= 1 && horseNumber <= HORSE_COUNT;
    }

    private static ThreadFactory namedDaemonFactory(String prefix) {
        return new ThreadFactory() {
            private int sequence = 1;

            @Override
            public synchronized Thread newThread(Runnable task) {
                Thread thread = new Thread(task, prefix + sequence++);
                thread.setDaemon(true);
                return thread;
            }
        };
    }

    /** Stops countdown and workers; the networking owner remains responsible for sockets. */
    @Override
    public void close() {
        synchronized (stateLock) {
            if (closed) {
                return;
            }
            closed = true;
            cancelCountdownLocked();
        }
        timer.shutdownNow();
        horseWorkers.shutdownNow();
        stateEvents.shutdown();
    }
}
