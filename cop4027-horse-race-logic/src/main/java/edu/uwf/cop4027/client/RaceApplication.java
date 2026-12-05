package edu.uwf.cop4027.client;

import edu.uwf.cop4027.race.*;
import edu.uwf.cop4027.shared.Protocol;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.stage.Stage;

import java.util.Locale;

public class RaceApplication extends Application {

    private RaceClient client;
    private RaceSnapshot currentState;
    private String clientId = "";
    private boolean connected;

    private Stage mainStage;
    private Stage winnerPopup;

    private long popupRound = -1;

    private final Label statusLabel = new Label("Connecting...");
    private final Label identityLabel = new Label("Client: --");
    private final Label roundLabel = new Label("Round: --");
    private final Label phaseLabel = new Label("Phase: --");
    private final Label countdownLabel = new Label("Countdown: --");
    private final Label selectionLabel = new Label("Spectator");
    private final Label resultLabel = new Label();
    private final Label feedbackLabel = new Label();

    private final ComboBox<Integer> horseChoice = new ComboBox<>();

    private final Button selectButton = new Button("Select Horse");
    private final Button watchButton = new Button("Watch Only");
    private final Button startButton = new Button("Start Race");
    private final Button newRaceButton = new Button("New Race");

    private final Label[] racers = new Label[6];
    private final Label[] owners = new Label[6];

    private final String[] colors = {
            "#F9A8D4", "#C4B5FD", "#93C5FD",
            "#86EFAC", "#FCD34D", "#FDBA74"
    };

    private static final double TRACK_WIDTH = 500;
    private static final double RACER_WIDTH = 48;

    @Override
    public void start(Stage stage) {

        mainStage = stage;

        Label title = new Label("Horse Race");
        title.setStyle(
                "-fx-font-size: 30px;" +
                "-fx-font-weight: bold;" +
                "-fx-text-fill: #831843;");

        VBox root = new VBox(12);
        root.setPadding(new Insets(20));
        root.setAlignment(Pos.CENTER);

        root.setStyle(
                "-fx-background-color: #FDF2F8;" +
                "-fx-font-family: 'Arial';");

        HBox connectionInfo = new HBox(
                25, statusLabel, identityLabel);
        connectionInfo.setAlignment(Pos.CENTER);

        HBox raceInfo = new HBox(
                25, roundLabel, phaseLabel, countdownLabel);
        raceInfo.setAlignment(Pos.CENTER);

        VBox lanes = new VBox(7);

        for (int i = 0; i < 6; i++) {
            lanes.getChildren().add(createLane(i));
        }

        horseChoice.setPromptText("Choose horse");

        for (int i = 1; i <= 6; i++) {
            horseChoice.getItems().add(i);
        }

        HBox controls = new HBox(
                10, horseChoice, selectButton,
                watchButton, startButton, newRaceButton);

        controls.setAlignment(Pos.CENTER);

        for (Button button : new Button[]{
                selectButton, watchButton,
                startButton, newRaceButton}) {

            button.setStyle(
                    "-fx-background-color: #FBCFE8;" +
                    "-fx-text-fill: #831843;" +
                    "-fx-font-weight: bold;" +
                    "-fx-background-radius: 8;" +
                    "-fx-padding: 9 14;");
        }

        selectButton.setOnAction(event -> {
            Integer horse = horseChoice.getValue();

            if (horse != null && currentState != null) {
                sendCommand("SELECT|" +
                        currentState.roundId() + "|" + horse);
            }
        });

        watchButton.setOnAction(event -> sendRoundCommand("WATCH"));
        startButton.setOnAction(event -> sendRoundCommand("START"));
        newRaceButton.setOnAction(event -> sendRoundCommand("NEW"));

        horseChoice.setOnAction(event -> updateControls());

        resultLabel.setWrapText(true);
        resultLabel.setStyle(
                "-fx-font-size: 15px;" +
                "-fx-font-weight: bold;" +
                "-fx-text-fill: #831843;");

        feedbackLabel.setWrapText(true);

        root.getChildren().addAll(
                title, connectionInfo, raceInfo,
                selectionLabel, lanes, controls,
                resultLabel, feedbackLabel);

        stage.setTitle("Network Horse Race");
        stage.setScene(new Scene(root, 800, 650));
        stage.setMinWidth(800);
        stage.setMinHeight(650);

        updateControls();

        stage.show();

        String host = System.getProperty("race.host", "localhost");
        int port = Integer.getInteger("race.port", 5001);

        client = new RaceClient(
                host,
                port,
                message -> Platform.runLater(
                        () -> handleMessage(message)),
                status -> Platform.runLater(
                        () -> updateConnection(status)));

        client.connect();
    }

    private HBox createLane(int index) {

        Label horseName = new Label("Horse " + (index + 1));
        horseName.setStyle("-fx-font-weight: bold;");

        owners[index] = new Label("Available");

        VBox information = new VBox(
                4, horseName, owners[index]);

        information.setPrefWidth(130);
        information.setAlignment(Pos.CENTER_LEFT);

        Pane track = new Pane();

        track.setPrefSize(TRACK_WIDTH, 48);
        track.setMinSize(TRACK_WIDTH, 48);
        track.setMaxSize(TRACK_WIDTH, 48);

        track.setStyle(
                "-fx-background-color: white;" +
                "-fx-background-radius: 8;");

        Line startLine = new Line(0, 0, 0, 48);
        startLine.setStroke(Color.GRAY);
        startLine.setStrokeWidth(3);

        Line finishLine = new Line(
                TRACK_WIDTH, 0, TRACK_WIDTH, 48);

        finishLine.setStroke(Color.DARKMAGENTA);
        finishLine.setStrokeWidth(3);
        finishLine.getStrokeDashArray().addAll(5.0, 5.0);

        Label racer = new Label("🐎");

        racer.setAlignment(Pos.CENTER);
        racer.setPrefSize(RACER_WIDTH, 40);
        racer.setLayoutY(4);

        racer.setStyle(
                "-fx-background-color: " + colors[index] + ";" +
                "-fx-background-radius: 12;" +
                "-fx-font-size: 25px;");

        racers[index] = racer;

        track.getChildren().addAll(
                startLine, finishLine, racer);

        HBox lane = new HBox(10, information, track);

        lane.setPadding(new Insets(5, 12, 5, 12));
        lane.setAlignment(Pos.CENTER_LEFT);

        lane.setStyle(
                "-fx-background-color: #FFF7FB;" +
                "-fx-background-radius: 10;");

        return lane;
    }

    private void handleMessage(String message) {

        if (message.startsWith("IDENTITY|")) {
            clientId = message.substring(9);
            identityLabel.setText(clientId);

        } else if (message.startsWith("STATE|")) {

            if (!connected) {
                return;
            }

            try {
                applySnapshot(Protocol.decodeSnapshot(message));

            } catch (IllegalArgumentException e) {
                feedbackLabel.setText("Invalid server update.");
            }

        } else if (message.startsWith("OK|")) {

            feedbackLabel.setText(message.substring(3));
            feedbackLabel.setTextFill(Color.DARKGREEN);

        } else if (message.startsWith("ERROR|")) {

            feedbackLabel.setText(message.substring(6));
            feedbackLabel.setTextFill(Color.FIREBRICK);
        }
    }

    private void applySnapshot(RaceSnapshot snapshot) {

        // Check revisions on the JavaFX thread.
        if (currentState != null) {

            if (snapshot.roundId() < currentState.roundId() ||
                    (snapshot.roundId() == currentState.roundId() &&
                     snapshot.revision() <= currentState.revision())) {
                return;
            }

            if (snapshot.roundId() != currentState.roundId()) {
                closeWinnerPopup();
            }
        }

        currentState = snapshot;

        roundLabel.setText("Round: " + snapshot.roundId());
        phaseLabel.setText("Phase: " + snapshot.phase());

        countdownLabel.setText(
                snapshot.phase() == RacePhase.WAITING
                ? "Countdown: " +
                  snapshot.countdownSecondsRemaining() + "s"
                : "Countdown: --");

        String selection = "Spectator";

        for (HorseState horse : snapshot.horses()) {

            int index = horse.number() - 1;

            owners[index].setText(
                    horse.isAvailable()
                    ? "Available"
                    : horse.ownerClientId());

            double progress =
                    horse.position() /
                    (double) RaceEngine.FINISH_POSITION;

            racers[index].setLayoutX(
                    progress * (TRACK_WIDTH - RACER_WIDTH));

            if (clientId.equals(horse.ownerClientId())) {
                selection = "Selected: Horse " + horse.number();
            }
        }

        selectionLabel.setText(selection);

        if (snapshot.phase() == RacePhase.FINISHED) {

            resultLabel.setText(resultText(snapshot));

            if (popupRound != snapshot.roundId()) {
                popupRound = snapshot.roundId();
                showWinnerPopup(snapshot);
            }

        } else {
            resultLabel.setText("");
        }

        updateControls();
    }

    private String resultText(RaceSnapshot snapshot) {

        String outcome = snapshot.winningClientId() == null
                ? "No client wins because nobody selected Horse "
                  + snapshot.winningHorse() + "."
                : snapshot.winningClientId()
                  + " wins because they selected Horse "
                  + snapshot.winningHorse() + ".";

        return "Horse " + snapshot.winningHorse() + " wins!\n"
                + outcome + "\n"
                + String.format(
                        Locale.US,
                        "Race time: %.2f seconds",
                        snapshot.elapsedSeconds());
    }

    private void showWinnerPopup(RaceSnapshot snapshot) {

        closeWinnerPopup();

        winnerPopup = new Stage();
        winnerPopup.initOwner(mainStage);
        winnerPopup.setTitle("Race Winner!");

        Label trophy = new Label("🏆");
        trophy.setStyle("-fx-font-size: 52px;");

        Label heading = new Label(
                "Horse " + snapshot.winningHorse() + " Wins!");

        heading.setStyle(
                "-fx-font-size: 25px;" +
                "-fx-font-weight: bold;" +
                "-fx-text-fill: #831843;");

        Label result = new Label(resultText(snapshot));
        result.setWrapText(true);

        Button nextRace = new Button("New Race");
        nextRace.setOnAction(event -> sendRoundCommand("NEW"));

        Button dismiss = new Button("Close");
        dismiss.setOnAction(event -> closeWinnerPopup());

        HBox buttons = new HBox(12, nextRace, dismiss);
        buttons.setAlignment(Pos.CENTER);

        VBox content = new VBox(
                15, trophy, heading, result, buttons);

        content.setAlignment(Pos.CENTER);
        content.setPadding(new Insets(25));

        content.setStyle("-fx-background-color: #FCE7F3;");

        winnerPopup.setScene(new Scene(content, 400, 320));

        // Non-modal: the main window remains responsive.
        winnerPopup.show();
    }

    private void closeWinnerPopup() {
        if (winnerPopup != null) {
            winnerPopup.close();
            winnerPopup = null;
        }
    }

    private void updateConnection(String status) {

        connected = status.equals("Connected");

        statusLabel.setText(status);
        statusLabel.setTextFill(
                connected ? Color.DARKGREEN : Color.FIREBRICK);

        if (!connected) {
            closeWinnerPopup();

            if (status.startsWith("Connection failed")) {
                feedbackLabel.setText(status);
            }
        }

        updateControls();
    }

    private void updateControls() {

        boolean waiting = connected && currentState != null
                && currentState.phase() == RacePhase.WAITING;

        boolean finished = connected && currentState != null
                && currentState.phase() == RacePhase.FINISHED;

        boolean available = false;
        Integer choice = horseChoice.getValue();

        if (waiting && choice != null) {

            HorseState horse =
                    currentState.horses().get(choice - 1);

            available = horse.isAvailable()
                    || clientId.equals(horse.ownerClientId());
        }

        horseChoice.setDisable(!waiting);
        selectButton.setDisable(!waiting || !available);
        watchButton.setDisable(!waiting);
        startButton.setDisable(!waiting);
        newRaceButton.setDisable(!finished);
    }

    private void sendRoundCommand(String command) {
        if (currentState != null) {
            sendCommand(command + "|" + currentState.roundId());
        }
    }

    private void sendCommand(String command) {
        if (connected && client != null) {
            client.send(command);
        }
    }

    @Override
    public void stop() {
        closeWinnerPopup();

        if (client != null) {
            client.close();
        }
    }
}
