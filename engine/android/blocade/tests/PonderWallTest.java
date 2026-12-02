package org.wallrace.lab;

import android.content.Context;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.atomic.AtomicBoolean;

public class PonderWallTest {
    public static void main(String[] args) throws Exception {
        AtomicBoolean sawAnalysis = new AtomicBoolean();
        AtomicBoolean sawReady = new AtomicBoolean();
        WallraceBridge bridge = new WallraceBridge(new Context(), (on, error) -> {
            if (!on && error != null) throw new AssertionError(error);
            if (on && error != null) {
                if (error.startsWith("Auto: analisando rival")) sawAnalysis.set(true);
                if (error.startsWith("Auto: previsão pronta")) sawReady.set(true);
            }
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();
        if (!request(1, 10, "[]").isEmpty()) throw new AssertionError("opponent move submitted");
        long statusDeadline = System.nanoTime() + 5_000_000_000L;
        while (!sawReady.get() && System.nanoTime() < statusDeadline) Thread.sleep(10);
        if (!sawAnalysis.get() || !sawReady.get()) throw new AssertionError("missing ponder status");
        Field ponder = WallraceBridge.class.getDeclaredField("ponder");
        ponder.setAccessible(true);
        Field lockField = WallraceBridge.class.getDeclaredField("ponderLock");
        lockField.setAccessible(true);
        Object lock = lockField.get(bridge);
        long deadline = System.nanoTime() + 5_000_000_000L;
        for (;;) {
            synchronized (lock) {
                Object task = ponder.get(bridge);
                Field depth = task.getClass().getDeclaredField("depth");
                depth.setAccessible(true);
                if (depth.getInt(task) >= 3) break;
            }
            if (System.nanoTime() >= deadline) throw new AssertionError("ponder not ready");
            Thread.sleep(10);
        }
        String action = request(0, 9, "[{\"r\":1,\"c\":1,\"o\":\"h\"}]");
        if (!action.contains("\"r\":7") || !action.contains("\"c\":4"))
            throw new AssertionError("predicted wall not matched: " + action);
        bridge.stop();
        System.out.println("Ponder validado para parede prevista e reserva adversária.");
    }

    private static String request(int turn, int otherWalls, String walls) throws Exception {
        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":0,\"c\":4},\"wallsLeft\":" + otherWalls + "}],"
                + "\"walls\":" + walls + ",\"turn\":" + turn + ",\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/0" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200) throw new AssertionError("request failed");
        String action = connection.getHeaderField("status");
        connection.disconnect();
        return action;
    }
}
