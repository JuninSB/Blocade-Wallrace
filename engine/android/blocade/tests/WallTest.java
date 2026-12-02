package org.wallrace.lab;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import org.json.JSONObject;

public final class WallTest {
    public static void main(String[] args) throws Exception {
        WallraceBridge bridge = new WallraceBridge(new Context(), (enabled, message) -> {
            if (!enabled && message != null) throw new AssertionError(message);
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();

        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":0,\"c\":4},\"wallsLeft\":10}],\"walls\":[],\"turn\":0,\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        JSONObject result = new JSONObject(connection.getHeaderField("status"));
        JSONObject wall = result.getJSONObject("wall");
        if (!"wall".equals(result.getString("type")) || wall.getInt("r") != 1 ||
                wall.getInt("c") != 1 || !"h".equals(wall.getString("o"))) {
            throw new AssertionError(result.toString());
        }
        System.out.println("Conversão de parede validada: b8h → r1 c1 h.");
        connection.disconnect();
        bridge.stop();
    }
}
