package org.wallrace.lab;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class PonderTest {
    public static void main(String[] args) throws Exception {
        WallraceBridge bridge = new WallraceBridge(new Context(), (on, error) -> {
            if (!on && error != null) throw new AssertionError(error);
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();
        Path log = Paths.get(System.getProperty("wallrace.nativeDir"), "ponder-requests");
        if (!request(1, 0, 4).isEmpty()) throw new AssertionError("opponent move submitted");
        await(log, 2);
        Thread.sleep(50);
        String cached = request(0, 1, 4);
        if (!cached.contains("\"r\":8") || !cached.contains("\"c\":3"))
            throw new AssertionError("latest ponder result missing: " + cached);
        if (Files.readAllLines(log).size() != 2) throw new AssertionError("ponder hit ran a new engine");
        if (!request(1, 0, 4).isEmpty()) throw new AssertionError("opponent move submitted");
        await(log, 4);
        String fallback = request(0, 1, 3);
        if (!fallback.contains("\"r\":7") || !fallback.contains("\"c\":4"))
            throw new AssertionError("wrong prediction must run normal search: " + fallback);
        if (Files.readAllLines(log).size() != 5) throw new AssertionError("fallback search not run");
        if (!request(1, 0, 4).isEmpty()) throw new AssertionError("opponent move submitted");
        await(log, 7);
        bridge.disable();
        if (!request(0, 1, 4).isEmpty()) throw new AssertionError("disabled search submitted");
        bridge.toggle();
        String afterRestart = request(0, 1, 4);
        if (!afterRestart.contains("\"r\":7") || Files.readAllLines(log).size() != 8)
            throw new AssertionError("disabled ponder was reused: " + afterRestart);
        bridge.stop();
        System.out.println("Ponder validado: previsão, aprofundamento, erro e cancelamento.");
    }

    private static void await(Path file, int lines) throws Exception {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!Files.exists(file) || Files.readAllLines(file).size() < lines) {
            if (System.nanoTime() >= deadline) throw new AssertionError("ponder did not start");
            Thread.sleep(10);
        }
    }

    private static String request(int turn, int otherRow, int otherCol) throws Exception {
        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":" + otherRow + ",\"c\":" + otherCol + "},\"wallsLeft\":10}],"
                + "\"walls\":[],\"turn\":" + turn + ",\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/0" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200) throw new AssertionError("request failed");
        String action = connection.getHeaderField("status");
        connection.disconnect();
        return action;
    }
}
