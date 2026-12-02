package org.wallrace.lab;

import android.content.Context;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class ProfileTest {
    public static void main(String[] args) throws Exception {
        WallraceBridge bridge = new WallraceBridge(new Context(), (on, error) -> {
            if (!on && error != null) throw new AssertionError(error);
        });
        bridge.start();
        BridgeTest.awaitServer();
        bridge.toggle();
        String game = "{\"players\":[{\"pos\":{\"r\":8,\"c\":4},\"wallsLeft\":10},{\"pos\":{\"r\":0,\"c\":4},\"wallsLeft\":10}],\"walls\":[],\"turn\":0,\"winner\":null}";
        URL url = new URL("http://127.0.0.1:37461/" + URLEncoder.encode(game, "UTF-8"));
        check(url, true);
        bridge.setProfile(WallraceBridge.Profile.MEDIUM);
        check(url, true);
        bridge.setProfile(WallraceBridge.Profile.HIGH);
        check(url, true);
        bridge.setProfile(WallraceBridge.Profile.EXTRA_HIGH);
        check(url, true);
        List<String> requests = Files.readAllLines(Paths.get(System.getProperty("wallrace.nativeDir"), "requests"));
        if (!requests.equals(java.util.Arrays.asList("suggest 1 6 450", "suggest 1 8 2500", "suggest 1 12 5000", "suggest 1 12 10000")))
            throw new AssertionError(requests);

        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread pending = new Thread(() -> {
            try { check(url, false); } catch (Throwable error) { failure.set(error); }
        });
        pending.start();
        Thread.sleep(300);
        bridge.setProfile(WallraceBridge.Profile.LOW);
        pending.join();
        if (failure.get() != null) throw new AssertionError(failure.get());
        bridge.stop();
        System.out.println("Perfis validados na ponte, incluindo mudança durante análise.");
    }

    private static void check(URL url, boolean actionExpected) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection.getResponseCode() != 200 || connection.getHeaderField("status").isEmpty() == actionExpected)
            throw new AssertionError("unexpected action");
        connection.disconnect();
    }
}
