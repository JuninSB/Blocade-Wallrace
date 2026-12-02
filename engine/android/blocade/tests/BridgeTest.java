package org.wallrace.lab;
import android.content.Context;
import java.net.*;
import java.nio.charset.StandardCharsets;
public class BridgeTest {
    public static void main(String[] args) throws Exception {
        WallraceBridge bridge = new WallraceBridge(new Context(), (on, error) -> {
            if (!on && error != null) throw new AssertionError(error);
        });
        bridge.start();
        awaitServer();
        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},{\"pos\":{\"r\":0,\"c\":4},\"wallsLeft\":10}],\"walls\":[],\"turn\":0,\"winner\":null}";
        String encoded = URLEncoder.encode(game, "UTF-8").replace("+", "%20");
        URL url = new URL("http://127.0.0.1:37461/" + encoded);
        HttpURLConnection disabled = (HttpURLConnection) url.openConnection();
        if (disabled.getResponseCode() != 200 || !disabled.getHeaderField("status").isEmpty()) throw new AssertionError("disabled");
        disabled.disconnect();
        bridge.toggle();
        HttpURLConnection enabled = (HttpURLConnection) url.openConnection();
        if (enabled.getResponseCode() != 200 || !enabled.getHeaderField("status").contains("\"type\"")) throw new AssertionError("enabled");
        if (!encoded.equals(enabled.getHeaderField("state"))) throw new AssertionError("state");
        System.out.println("Ponte validada: desativada, análise e estado retornado.");
        enabled.disconnect();
        bridge.stop();
    }

    static void awaitServer() throws Exception {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (true) {
            try (Socket socket = new Socket("127.0.0.1", 37461)) {
                return;
            } catch (java.io.IOException error) {
                if (System.nanoTime() >= deadline) throw error;
                Thread.sleep(25);
            }
        }
    }
}
