package org.wallrace.lab;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

public class HistoryTest {
    public static void main(String[] args) throws Exception {
        WallraceBridge bridge = new WallraceBridge(new Context(), (enabled, error) -> {
            if (!enabled && error != null) throw new AssertionError(error);
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();
        request(8, 0);
        request(7, 1);
        bridge.disable();
        bridge.toggle();
        request(7, 1);
        List<String> requests = Files.readAllLines(Paths.get(System.getProperty("wallrace.nativeDir"), "history-requests"));
        if (!requests.equals(Arrays.asList("suggest 1 6 450", "suggest 1 6 450 avoid 8 4", "suggest 1 6 450")))
            throw new AssertionError(requests);
        bridge.stop();
        System.out.println("Histórico confirmado apenas após jogadas observadas e limpo ao desligar.");
    }

    private static void request(int ownRow, int otherRow) throws Exception {
        String game = "{\"players\":[{\"pos\":{\"r\":" + ownRow + ",\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":" + otherRow + ",\"c\":4},\"wallsLeft\":10}],"
                + "\"walls\":[],\"turn\":0,\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200 || connection.getHeaderField("status").isEmpty())
            throw new AssertionError("no action");
        connection.disconnect();
    }
}
