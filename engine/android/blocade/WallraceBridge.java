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
        enabled.set(value);
        listener.onStatus(value, null);
    }

    void disable() {
        generation.incrementAndGet();
        enabled.set(false);
        listener.onStatus(false, null);
    }

    void stop() {
        generation.incrementAndGet();
        running.set(false);
        enabled.set(false);
        ServerSocket socket = server;
        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
    }

    void setProfile(Profile value) {
        if (profile != value) {
            profile = value;
            generation.incrementAndGet();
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
        String action = "";
        if (enabled.get()) {
            main.post(() -> {
                if (enabled.get()) listener.onStatus(true, "Auto: analisando");
            });
            try {
                JSONObject game = new JSONObject(URLDecoder.decode(encoded, "UTF-8"));
                action = analyze(game);
            } catch (IOException | org.json.JSONException failure) {
                Log.w("Wallrace", "Falha ao analisar a posição", failure);
                enabled.set(false);
                main.post(() -> listener.onStatus(false, "Auto: erro na engine"));
            } finally {
                main.post(() -> {
                    if (enabled.get()) listener.onStatus(true, null);
                });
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
            String move = fields[6];
            int col = move.charAt(0) - 'a', row = 9 - (move.charAt(1) - '0');
            JSONObject position = new JSONObject().put("r", row).put("c", col);
            JSONObject action = new JSONObject();
            if (move.length() == 2) {
                action.put("type", "move").put("to", position);
                lastGeneration = requestGeneration;
                lastTurn = turn;
                lastFrom = currentSquare;
                lastTo = row * 9 + col;
                lastOpponent = opponentSquare;
                lastWalls = wallState;
            } else {
                lastGeneration = -1;
                position.put("o", move.substring(2));
                action.put("type", "wall").put("wall", position);
            }
            return action.toString();
        } finally {
            main.removeCallbacks(timeout);
            process.destroy();
        }
    }
}
