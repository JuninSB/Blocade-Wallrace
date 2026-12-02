package org.wallrace.lab;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.atomic.AtomicReference;

public final class InvalidTest {
    public static void main(String[] args) throws Exception {
        AtomicReference<String> error = new AtomicReference<>();
        WallraceBridge bridge = new WallraceBridge(new Context(), (enabled, message) -> {
            if (!enabled && message != null) error.set(message);
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();
        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":0,\"c\":4},\"wallsLeft\":10}],\"walls\":[],\"turn\":0,\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200 || !connection.getHeaderField("status").isEmpty())
            throw new AssertionError("Rejected position must not return an action");
        if (!"Auto: erro na engine".equals(error.get()))
            throw new AssertionError("Engine failure was not reported");
        connection.disconnect();
        bridge.stop();
        System.out.println("Falha de análise desliga o controle e não retorna jogada.");
    }
}
