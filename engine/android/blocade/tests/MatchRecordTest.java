package org.wallrace.lab;

import android.content.Context;
import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import org.json.JSONObject;

public final class MatchRecordTest {
    public static void main(String[] args) throws Exception {
        Context context = new Context() {
            @Override public File getFilesDir() { return new File(super.getFilesDir(), "record-test"); }
        };
        WallraceBridge bridge = new WallraceBridge(context, (on, message) -> {});
        bridge.start();
        try {
            BridgeTest.awaitServer();
            request(8, 0, "null");
            request(8, 0, "null");
            request(0, 1, "0");
            request(0, 1, "0");
            File[] matches = WallraceBridge.historyDirectory(context).listFiles();
            if (matches == null || matches.length != 1) throw new AssertionError("duplicate match");
            java.util.List<String> rows = Files.readAllLines(matches[0].toPath());
            if (rows.size() != 2 || new JSONObject(rows.get(1)).getInt("winner") != 0)
                throw new AssertionError("missing result or duplicate snapshot");
            request(8, 0, "null");
            if (WallraceBridge.historyDirectory(context).list().length != 2)
                throw new AssertionError("new match not separated");
            System.out.println("Gravação validada com Auto desligado, deduplicação e resultado.");
        } finally {
            bridge.stop();
        }
    }

    private static void request(int ownRow, int turn, String winner) throws Exception {
        String game = "{\"players\":[{\"pos\":{\"r\":" + ownRow + ",\"c\":4},\"wallsLeft\":10},"
                + "{\"pos\":{\"r\":0,\"c\":5},\"wallsLeft\":10}],\"walls\":[],\"turn\":" + turn
                + ",\"winner\":" + winner + "}";
        URL url = new URL("http://127.0.0.1:37461/0" + URLEncoder.encode(game, "UTF-8"));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200 || !connection.getHeaderField("status").isEmpty())
            throw new AssertionError("Auto desligado não deve retornar um lance");
        connection.disconnect();
    }
}
