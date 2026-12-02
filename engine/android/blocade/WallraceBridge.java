package org.wallrace.lab;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

final class WallraceBridge {
    interface StatusListener { void onStatus(boolean enabled, String message); }
    enum Profile {
        LOW("Low", 6, 450), MEDIUM("Medium", 8, 2500), HIGH("High", 12, 5000),
        EXTRA_HIGH("Extra High", 12, 10000);
        final String label;
        final int depth, milliseconds;
        Profile(String label, int depth, int milliseconds) {
            this.label = label;
            this.depth = depth;
            this.milliseconds = milliseconds;
        }
    }

    private final Context context;
    private final StatusListener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean enabled = new AtomicBoolean();
    private final AtomicBoolean available = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicLong generation = new AtomicLong();
    private volatile Profile profile = Profile.LOW;
    private volatile ServerSocket server;
    private final Object ponderLock = new Object();
    private PonderTask ponder;
    private volatile boolean analyzingOwnTurn;
    private File matchRecord;
    private String recordedPosition, recordedAction;
    private int recordedWalls, recordedSeat = -1;
    private boolean recordedWinner;
    private long lastGeneration = -1;
    private int lastTurn = -1, lastFrom = -1, lastTo = -1, lastOpponent = -1;
    private String lastWalls;

    WallraceBridge(Context context, StatusListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        Thread worker = new Thread(this::serve, "wallrace-bridge");
        worker.setDaemon(true);
        worker.start();
    }

    void toggle() {
        if (!available.get()) {
            listener.onStatus(false, "Engine indisponível");
            return;
        }
        boolean value = !enabled.get();
        generation.incrementAndGet();
        cancelPonder();
        enabled.set(value);
        listener.onStatus(value, null);
    }

    void disable() {
        generation.incrementAndGet();
        cancelPonder();
        enabled.set(false);
        listener.onStatus(false, null);
    }

    void stop() {
        generation.incrementAndGet();
        cancelPonder();
        running.set(false);
        enabled.set(false);
        ServerSocket socket = server;
        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
    }

    void setProfile(Profile value) {
        if (profile != value) {
            profile = value;
            generation.incrementAndGet();
            cancelPonder();
            publishAnalysisStatus();
        }
    }

    private void serve() {
        try (ServerSocket socket = new ServerSocket()) {
            server = socket;
            if (!running.get()) return;
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 37461), 8);
            available.set(true);
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    client.setSoTimeout(2000);
                    handle(client);
                } catch (Exception ignored) {
                    if (!socket.isClosed()) Log.w("Wallrace", "Falha ao analisar a posição", ignored);
                }
            }
        } catch (IOException failure) {
            available.set(false);
            enabled.set(false);
            if (running.get()) main.post(() -> listener.onStatus(false, "Engine indisponível"));
        } finally {
            available.set(false);
            server = null;
        }
    }

    private void handle(Socket socket) throws IOException, org.json.JSONException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String request = in.readLine();
        if (request == null || request.length() > 12000 || !request.startsWith("GET /")) return;
        String[] parts = request.split(" ", 3);
        if (parts.length != 3) return;
        String header;
        int total = 0;
        while ((header = in.readLine()) != null && !header.isEmpty()) {
            total += header.length();
            if (total > 8192) return;
        }
        String encoded = parts[1].substring(1);
        int seat = -1;
        if (encoded.length() > 1 && (encoded.charAt(0) == '0' || encoded.charAt(0) == '1')) {
            seat = encoded.charAt(0) - '0';
            encoded = encoded.substring(1);
        }
        String action = "";
        JSONObject observed = null;
        if (seat >= 0) {
            try {
                observed = new JSONObject(URLDecoder.decode(encoded, "UTF-8"));
                recordPosition(observed, seat);
            } catch (IOException | org.json.JSONException failure) {
                Log.w("Wallrace", "Falha ao registrar posição", failure);
            }
        }
        if (enabled.get()) {
            try {
                JSONObject game = observed != null ? observed : new JSONObject(URLDecoder.decode(encoded, "UTF-8"));
                if (!game.isNull("winner")) {
                    cancelPonder();
                } else if (seat >= 0 && game.getInt("turn") != seat) {
                    beginPonder(game, seat);
                } else {
                    analyzingOwnTurn = true;
                    publishAnalysisStatus();
                    String cached = takePonder(game);
                    if (cached != null) action = cached;
                    else if (enabled.get()) action = analyze(game);
                }
            } catch (IOException | org.json.JSONException failure) {
                Log.w("Wallrace", "Falha ao analisar a posição", failure);
                enabled.set(false);
                generation.incrementAndGet();
                cancelPonder();
                main.post(() -> listener.onStatus(false, "Auto: erro na engine"));
            } finally {
                analyzingOwnTurn = false;
                publishAnalysisStatus();
            }
        }
        if (!enabled.get()) action = "";
        if (observed != null && !action.isEmpty() && !action.equals(recordedAction)) {
            try {
                if (positionKey(observed).equals(recordedPosition)) {
                    appendRecord(new JSONObject().put("suggestion", new JSONObject(action))
                            .put("profile", profile.name()));
                    recordedAction = action;
                }
            } catch (IOException | org.json.JSONException failure) {
                Log.w("Wallrace", "Falha ao registrar lance", failure);
            }
        }
        OutputStream out = socket.getOutputStream();
        String head = "HTTP/1.1 200 OK\r\nAccess-Control-Allow-Origin: *\r\n"
                + "Access-Control-Expose-Headers: status, state\r\n"
                + "Cache-Control: no-store\r\nConnection: close\r\n"
                + "status: " + action + "\r\nstate: " + encoded
                + "\r\nContent-Length: 0\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    static File historyDirectory(Context context) {
        return new File(context.getFilesDir(), "wallrace-history");
    }

    private void recordPosition(JSONObject game, int seat) throws IOException, org.json.JSONException {
        String position = positionKey(game);
        boolean finished = !game.isNull("winner");
        int walls = game.getJSONArray("walls").length();
        if (matchRecord != null && seat == recordedSeat && position.equals(recordedPosition) &&
                finished == recordedWinner) return;
        String command = snapshot(game);
        if (matchRecord == null || seat != recordedSeat || recordedWinner || walls < recordedWalls) {
            File directory = historyDirectory(context);
            if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Histórico indisponível");
            matchRecord = new File(directory, System.currentTimeMillis() + "-" +
                    java.util.UUID.randomUUID() + ".jsonl");
            recordedPosition = null;
        }
        JSONObject entry = new JSONObject().put("snapshot", command).put("seat", seat)
                .put("at", System.currentTimeMillis());
        if (finished) {
            Object winner = game.get("winner");
            entry.put("winner", winner instanceof Number ? winner : true);
        }
        appendRecord(entry);
        recordedPosition = position;
        recordedSeat = seat;
        recordedWalls = walls;
        recordedWinner = finished;
        recordedAction = null;
    }

    private void appendRecord(JSONObject entry) throws IOException {
        try (FileOutputStream stream = new FileOutputStream(matchRecord, true)) {
            stream.write((entry.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private void publishAnalysisStatus() {
        main.post(() -> {
            if (!enabled.get() || !running.get()) return;
            String message = null;
            synchronized (ponderLock) {
                if (analyzingOwnTurn) {
                    message = "Auto: analisando";
                } else if (ponder != null && !ponder.cancelled) {
                    if (!ponder.done)
                        message = ponder.depth > 0 ? "Auto: analisando rival · prof. " + ponder.depth :
                                "Auto: analisando rival";
                    else if (ponder.depth > 0)
                        message = "Auto: previsão pronta · prof. " + ponder.depth;
                }
            }
            listener.onStatus(true, message);
        });
    }

    private final class PonderTask {
        final String origin;
        final long epoch;
        final Profile selected;
        final int previousSquare;
        volatile boolean cancelled;
        volatile Process process;
        volatile long lastSeen = System.nanoTime();
        boolean claimed, done;
        String target, move;
        int depth;
        PonderTask(String origin, long epoch, Profile selected, int previousSquare) {
            this.origin = origin;
            this.epoch = epoch;
            this.selected = selected;
            this.previousSquare = previousSquare;
        }
        void cancel() {
            cancelled = true;
            Process current = process;
            if (current != null) current.destroy();
        }
    }

    private void cancelPonder() {
        synchronized (ponderLock) {
            if (ponder != null) ponder.cancel();
            ponder = null;
            ponderLock.notifyAll();
        }
    }

    private void beginPonder(JSONObject game, int seat) throws IOException, org.json.JSONException {
        String origin = positionKey(game);
        JSONArray players = game.getJSONArray("players");
        JSONObject own = players.getJSONObject(seat).getJSONObject("pos");
        JSONObject other = players.getJSONObject(1 - seat).getJSONObject("pos");
        String wallState = players.getJSONObject(0).getInt("wallsLeft") + ":" +
                players.getJSONObject(1).getInt("wallsLeft") + ":" + game.getJSONArray("walls");
        int previousSquare = lastGeneration == generation.get() && lastTurn == seat &&
                own.getInt("r") * 9 + own.getInt("c") == lastTo &&
                other.getInt("r") * 9 + other.getInt("c") == lastOpponent &&
                wallState.equals(lastWalls) ? lastFrom : -1;
        final PonderTask task;
        synchronized (ponderLock) {
            if (ponder != null && !ponder.cancelled && ponder.origin.equals(origin) &&
                    ponder.epoch == generation.get() && ponder.selected == profile) {
                ponder.lastSeen = System.nanoTime();
                return;
            }
            if (ponder != null) ponder.cancel();
            task = new PonderTask(origin, generation.get(), profile, previousSquare);
            ponder = task;
        }
        JSONObject copy = new JSONObject(game.toString());
        Thread worker = new Thread(() -> runPonder(task, copy, seat), "wallrace-ponder");
        worker.setDaemon(true);
        publishAnalysisStatus();
        worker.start();
        main.postDelayed(() -> expirePonder(task), 4000);
    }

    private void expirePonder(PonderTask task) {
        synchronized (ponderLock) {
            if (ponder != task || task.cancelled) return;
            if (task.claimed) return;
            if (System.nanoTime() - task.lastSeen >= 3_000_000_000L) {
                task.cancel();
                ponder = null;
                publishAnalysisStatus();
                return;
            }
        }
        main.postDelayed(() -> expirePonder(task), 4000);
    }

    private void runPonder(PonderTask task, JSONObject game, int seat) {
        try {
            File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libwallrace-session.so");
            Process process = new ProcessBuilder(binary.getAbsolutePath()).redirectErrorStream(true).start();
            task.process = process;
            if (task.cancelled) { process.destroy(); return; }
            try {
                BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                writer.write(snapshot(game)); writer.newLine();
                writer.write("suggest 1 " + task.selected.depth + " " + Math.min(task.selected.milliseconds, 1000));
                writer.newLine(); writer.flush();
                String state = reader.readLine(), prediction = reader.readLine();
                if (task.cancelled || state == null || !state.startsWith("ok\t1\t") || prediction == null) return;
                String[] fields = prediction.split("\t", 9);
                if (fields.length != 9 || !fields[0].equals("ok") || !fields[6].matches("[a-i][1-9][hv]?")) return;
                String predicted = fields[6];
                JSONObject next = predictedGame(game, predicted);
                if (next.getInt("turn") != seat) return;
                String key = positionKey(next);
                synchronized (ponderLock) {
                    if (ponder != task || task.cancelled) return;
                    task.target = key;
                    ponderLock.notifyAll();
                }
                writer.write("move 1 " + predicted); writer.newLine(); writer.flush();
                String moved = reader.readLine();
                if (moved == null || !moved.startsWith("ok\t2\t") || task.cancelled) return;
                writer.write("ponder 2 12 120000");
                if (predicted.length() == 2 && task.previousSquare >= 0)
                    writer.write(" avoid " + task.previousSquare / 9 + " " + task.previousSquare % 9);
                writer.newLine(); writer.flush();
                for (String line; !task.cancelled && (line = reader.readLine()) != null;) {
                    String[] result = line.split("\t", 9);
                    if (result.length != 9 || !(result[0].equals("info") || result[0].equals("ok")) ||
                            !result[1].equals("2") || !result[6].matches("[a-i][1-9][hv]?")) continue;
                    int completed;
                    try { completed = Integer.parseInt(result[7]); } catch (NumberFormatException invalid) { continue; }
                    synchronized (ponderLock) {
                        if (ponder != task || task.cancelled || generation.get() != task.epoch) return;
                        if (completed >= task.depth) {
                            task.target = key;
                            task.move = result[6];
                            task.depth = completed;
                            ponderLock.notifyAll();
                        }
                    }
                    publishAnalysisStatus();
                    if (result[0].equals("ok")) break;
                }
            } finally {
                process.destroy(); task.process = null;
                synchronized (ponderLock) { task.done = true; ponderLock.notifyAll(); }
                publishAnalysisStatus();
            }
        } catch (IOException | org.json.JSONException failure) {
            if (!task.cancelled) Log.w("Wallrace", "Falha na análise antecipada", failure);
            synchronized (ponderLock) {
                task.done = true;
                if (ponder == task && task.depth == 0) ponder = null;
                ponderLock.notifyAll();
            }
            publishAnalysisStatus();
        }
    }

    private String takePonder(JSONObject game) throws IOException, org.json.JSONException {
        String key = positionKey(game);
        String move = null;
        synchronized (ponderLock) {
            if (ponder != null) {
                PonderTask task = ponder;
                if (!task.cancelled && task.epoch == generation.get() && task.selected == profile &&
                        task.depth >= 1 && key.equals(task.target)) {
                    task.claimed = true;
                    long deadline = System.nanoTime() + task.selected.milliseconds * 1_000_000L;
                    while (!task.done && !task.cancelled && task.epoch == generation.get()) {
                        long remaining = deadline - System.nanoTime();
                        if (remaining <= 0) break;
                        try { ponderLock.wait(Math.max(1, remaining / 1_000_000L)); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                    }
                    if (!task.cancelled && task.epoch == generation.get()) move = task.move;
                }
                task.cancel();
                if (ponder == task) ponder = null;
            }
        }
        if (move == null) return null;
        return actionFor(game, move, generation.get());
    }

    private static String positionKey(JSONObject game) throws org.json.JSONException {
        JSONArray players = game.getJSONArray("players"), walls = game.getJSONArray("walls");
        if (players.length() != 2 || walls.length() > 20) throw new org.json.JSONException("Posição incompatível");
        StringBuilder key = new StringBuilder().append(game.getInt("turn"));
        for (int i = 0; i < 2; i++) {
            JSONObject player = players.getJSONObject(i), pos = player.getJSONObject("pos");
            key.append(':').append(pos.getInt("r")).append(':').append(pos.getInt("c"))
                    .append(':').append(player.getInt("wallsLeft"));
        }
        ArrayList<String> sorted = new ArrayList<>();
        for (int i = 0; i < walls.length(); i++) {
            JSONObject wall = walls.getJSONObject(i);
            sorted.add(wall.getInt("r") + ":" + wall.getInt("c") + ":" + wall.getString("o"));
        }
        Collections.sort(sorted);
        for (String wall : sorted) key.append('|').append(wall);
        return key.toString();
    }

    private static JSONObject predictedGame(JSONObject game, String move) throws org.json.JSONException {
        JSONObject copy = new JSONObject(game.toString());
        int turn = copy.getInt("turn"), row = 9 - (move.charAt(1) - '0'), col = move.charAt(0) - 'a';
        JSONObject player = copy.getJSONArray("players").getJSONObject(turn);
        JSONObject target = new JSONObject().put("r", row).put("c", col);
        if (move.length() == 2) player.put("pos", target);
        else {
            target.put("o", move.substring(2));
            copy.getJSONArray("walls").put(target);
            player.put("wallsLeft", player.getInt("wallsLeft") - 1);
        }
        copy.put("turn", 1 - turn);
        return copy;
    }

    private static String snapshot(JSONObject game) throws IOException, org.json.JSONException {
        JSONArray players = game.getJSONArray("players"), walls = game.getJSONArray("walls");
        if (players.length() != 2 || walls.length() > 20) throw new IOException("Posição incompatível");
        JSONObject first = players.getJSONObject(0), second = players.getJSONObject(1);
        JSONObject p0 = first.getJSONObject("pos"), p1 = second.getJSONObject("pos");
        StringBuilder result = new StringBuilder("snapshot ");
        result.append(game.getInt("turn")).append(' ')
                .append(p0.getInt("r")).append(' ').append(p0.getInt("c")).append(' ')
                .append(p1.getInt("r")).append(' ').append(p1.getInt("c")).append(' ')
                .append(first.getInt("wallsLeft")).append(' ').append(second.getInt("wallsLeft"))
                .append(' ').append(walls.length());
        for (int i = 0; i < walls.length(); i++) {
            JSONObject wall = walls.getJSONObject(i);
            String orientation = wall.getString("o");
            if (!orientation.equals("h") && !orientation.equals("v")) throw new IOException("Parede inválida");
            result.append(' ').append(wall.getInt("r")).append(' ')
                    .append(wall.getInt("c")).append(' ').append(orientation);
        }
        return result.toString();
    }

    private String actionFor(JSONObject game, String move, long epoch) throws org.json.JSONException {
        int turn = game.getInt("turn"), col = move.charAt(0) - 'a', row = 9 - (move.charAt(1) - '0');
        JSONArray players = game.getJSONArray("players"), walls = game.getJSONArray("walls");
        JSONObject own = players.getJSONObject(turn).getJSONObject("pos");
        JSONObject opponent = players.getJSONObject(1 - turn).getJSONObject("pos");
        JSONObject position = new JSONObject().put("r", row).put("c", col);
        JSONObject action = new JSONObject();
        if (move.length() == 2) {
            action.put("type", "move").put("to", position);
            lastGeneration = epoch;
            lastTurn = turn;
            lastFrom = own.getInt("r") * 9 + own.getInt("c");
            lastTo = row * 9 + col;
            lastOpponent = opponent.getInt("r") * 9 + opponent.getInt("c");
            lastWalls = players.getJSONObject(0).getInt("wallsLeft") + ":" +
                    players.getJSONObject(1).getInt("wallsLeft") + ":" + walls;
        } else {
            lastGeneration = -1;
            position.put("o", move.substring(2));
            action.put("type", "wall").put("wall", position);
        }
        return action.toString();
    }

    private String analyze(JSONObject game) throws IOException, org.json.JSONException {
        long requestGeneration = generation.get();
        Profile selected = profile;
        JSONArray players = game.getJSONArray("players");
        JSONArray walls = game.getJSONArray("walls");
        if (!game.isNull("winner")) return "";
        if (players.length() != 2 || walls.length() > 20) throw new IOException("Posição incompatível");
        JSONObject first = players.getJSONObject(0), second = players.getJSONObject(1);
        JSONObject p0 = first.getJSONObject("pos"), p1 = second.getJSONObject("pos");
        StringBuilder snapshot = new StringBuilder("snapshot ");
        int turn = game.getInt("turn");
        if (turn < 0 || turn > 1) throw new IOException("Turno inválido");
        int currentSquare = turn == 0 ? p0.getInt("r") * 9 + p0.getInt("c") :
                p1.getInt("r") * 9 + p1.getInt("c");
        int opponentSquare = turn == 0 ? p1.getInt("r") * 9 + p1.getInt("c") :
                p0.getInt("r") * 9 + p0.getInt("c");
        String wallState = first.getInt("wallsLeft") + ":" + second.getInt("wallsLeft") + ":" + walls;
        int previousSquare = lastGeneration == requestGeneration && turn == lastTurn &&
                currentSquare == lastTo && opponentSquare != lastOpponent &&
                wallState.equals(lastWalls) ? lastFrom : -1;
        snapshot.append(turn).append(' ')
                .append(p0.getInt("r")).append(' ').append(p0.getInt("c")).append(' ')
                .append(p1.getInt("r")).append(' ').append(p1.getInt("c")).append(' ')
                .append(first.getInt("wallsLeft")).append(' ').append(second.getInt("wallsLeft"))
                .append(' ').append(walls.length());
        for (int i = 0; i < walls.length(); i++) {
            JSONObject wall = walls.getJSONObject(i);
            String orientation = wall.getString("o");
            if (!orientation.equals("h") && !orientation.equals("v")) throw new IOException("Parede inválida");
            snapshot.append(' ').append(wall.getInt("r")).append(' ')
                    .append(wall.getInt("c")).append(' ').append(orientation);
        }
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "libwallrace-session.so");
        Process process = new ProcessBuilder(binary.getAbsolutePath()).redirectErrorStream(true).start();
        Runnable timeout = process::destroy;
        main.postDelayed(timeout, selected == Profile.LOW ? 3000 : selected.milliseconds + 5000);
        try {
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            writer.write(snapshot.toString()); writer.newLine();
            writer.write("suggest 1 " + selected.depth + " " + selected.milliseconds);
            if (previousSquare >= 0)
                writer.write(" avoid " + previousSquare / 9 + " " + previousSquare % 9);
            writer.newLine(); writer.flush();
            String state = reader.readLine(), suggestion = reader.readLine();
            if (!enabled.get() || generation.get() != requestGeneration) return "";
            if (state == null || suggestion == null || !state.startsWith("ok\t1\t") ||
                    !suggestion.startsWith("ok\t1\t")) throw new IOException("Engine rejeitou a posição");
            String[] fields = suggestion.split("\t", 9);
            if (fields.length != 9 || !fields[6].matches("[a-i][1-9][hv]?"))
                throw new IOException("Resposta inválida da engine");
            return actionFor(game, fields[6], requestGeneration);
        } finally {
            main.removeCallbacks(timeout);
            process.destroy();
        }
    }
}
