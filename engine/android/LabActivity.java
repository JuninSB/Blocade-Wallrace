package org.wallrace.lab;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LabActivity extends Activity {
    private static final int BG = 0xff121a26;
    private static final int PANEL = 0xff1d2b3b;
    private static final int TEXT = 0xffeef5fa;
    private static final int MUTED = 0xffb8cadb;
    private static final int ACCENT = 0xff8de8d6;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Process process;
    private BufferedReader replies;
    private BufferedWriter requests;
    private Response state;
    private TextView board, summary, event;
    private EditText move;
    private Switch autoplay;
    private Button send, hint, reset;
    private boolean busy;

    private static final class Response {
        final String status, move, board;
        final int revision, turn, winner, wallsA, wallsB, depth;

        Response(String line) throws IOException {
            if (line == null) throw new IOException("O simulador encerrou a conexão.");
            String[] fields = line.split("\t", 9);
            if (fields.length != 9) throw new IOException("Resposta inválida do simulador.");
            status = fields[0];
            revision = Integer.parseInt(fields[1]);
            turn = Integer.parseInt(fields[2]);
            winner = Integer.parseInt(fields[3]);
            wallsA = Integer.parseInt(fields[4]);
            wallsB = Integer.parseInt(fields[5]);
            move = fields[6];
            depth = Integer.parseInt(fields[7]);
            board = fields[8].replace('/', '\n');
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String content, int size, int color) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(column);
        setContentView(scroll);

        boolean standalone = getPackageName().equals("org.wallrace.lab");
        TextView title = text(standalone ? "Wallrace Lab" : "Wallrace", 32, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        column.addView(title);
        TextView subtitle = text(standalone ? "Bancada de jogadas · servidor simulado" : "Partida local contra a engine", 14, MUTED);
        column.addView(subtitle);
        summary = text("Abrindo sessão…", 16, ACCENT);
        summary.setPadding(0, dp(16), 0, dp(8));
        column.addView(summary);

        board = text("", 16, TEXT);
        board.setTypeface(Typeface.MONOSPACE);
        board.setGravity(Gravity.CENTER);
        board.setIncludeFontPadding(false);
        board.setPadding(dp(8), dp(14), dp(8), dp(14));
        board.setBackgroundColor(PANEL);
        column.addView(board, new LinearLayout.LayoutParams(-1, -2));

        autoplay = new Switch(this);
        autoplay.setText("Autoplay · lado B");
        autoplay.setTextColor(TEXT);
        autoplay.setMinHeight(dp(48));
        column.addView(autoplay);
        autoplay.setOnCheckedChangeListener((button, checked) -> {
            if (checked) maybeAuto();
        });

        LinearLayout row = new LinearLayout(this);
        move = new EditText(this);
        move.setSingleLine();
        move.setHint("e2 ou d4h");
        move.setHintTextColor(MUTED);
        move.setTextColor(TEXT);
        move.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        move.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        move.setOnEditorActionListener((view, action, key) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEND) return false;
            submit();
            return true;
        });
        row.addView(move, new LinearLayout.LayoutParams(0, -2, 1));
        send = new Button(this);
        send.setText("Enviar");
        send.setOnClickListener(view -> submit());
        row.addView(send);
        column.addView(row);

        LinearLayout actions = new LinearLayout(this);
        hint = new Button(this);
        hint.setText("Analisar");
        hint.setOnClickListener(view -> analyze(false));
        actions.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        reset = new Button(this);
        reset.setText("Reiniciar");
        reset.setOnClickListener(view -> request("reset", "Sessão reiniciada.", false));
        actions.addView(reset, new LinearLayout.LayoutParams(0, -2, 1));
        column.addView(actions);
        event = text("", 14, MUTED);
        event.setPadding(0, dp(6), 0, 0);
        event.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        column.addView(event);
        request("state", "Sessão local aberta.", false);
    }

    private Response exchange(String command) throws IOException {
        if (process == null) {
            File binary = new File(getApplicationInfo().nativeLibraryDir, "libwallrace-session.so");
            process = new ProcessBuilder(binary.getAbsolutePath())
                    .redirectErrorStream(true).start();
            requests = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(),
                    StandardCharsets.UTF_8));
            replies = new BufferedReader(new InputStreamReader(process.getInputStream(),
                    StandardCharsets.UTF_8));
        }
        requests.write(command);
        requests.newLine();
        requests.flush();
        String line = replies.readLine();
        if (line == null) {
            process.destroy();
            process = null;
            throw new IOException("O simulador encerrou a conexão. Toque em Reiniciar.");
        }
        return new Response(line);
    }

    private void submit() {
        if (busy || state == null || state.winner >= 0) return;
        String token = move.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (!token.matches("[a-i][1-9][hv]?")) {
            event.setText("Informe uma casa como e2 ou uma parede como d4h.");
            return;
        }
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(move.getWindowToken(), 0);
        request("move " + state.revision + " " + token, "Jogada aceita · " + token, true);
    }

    private void setBusy(boolean value) {
        busy = value;
        boolean active = !value && state != null && state.winner < 0;
        send.setEnabled(active);
        hint.setEnabled(active);
        reset.setEnabled(!value);
    }

    private void request(String command, String success, boolean clear) {
        if (busy) return;
        setBusy(true);
        executor.execute(() -> {
            try {
                Response response = exchange(command);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    render(response);
                    if (response.status.equals("ok")) {
                        if (clear) move.setText("");
                        event.setText(success);
                        maybeAuto();
                    } else event.setText(error(response.status));
                });
            } catch (IOException | RuntimeException failure) {
                showFailure(failure);
            }
        });
    }

    private void maybeAuto() {
        if (autoplay.isChecked() && state != null && state.winner < 0 && state.turn == 1) {
            analyze(true);
        }
    }

    private void analyze(boolean automatic) {
        if (busy || state == null || state.winner >= 0) return;
        int revision = state.revision;
        setBusy(true);
        event.setText("Analisando…");
        executor.execute(() -> {
            try {
                Response suggestion = exchange("suggest " + revision);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    render(suggestion);
                    if (!suggestion.status.equals("ok")) {
                        event.setText(error(suggestion.status));
                    } else if (automatic && autoplay.isChecked()) {
                        request("move " + revision + " " + suggestion.move,
                                "Autoplay aceito · " + suggestion.move, false);
                    } else {
                        event.setText("Sugestão · " + suggestion.move + " · profundidade " + suggestion.depth);
                        if (!automatic) maybeAuto();
                    }
                });
            } catch (IOException | RuntimeException failure) {
                showFailure(failure);
            }
        });
    }

    private void render(Response response) {
        state = response;
        String[] lines = response.board.split("\n");
        StringBuilder display = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            display.append(i % 2 == 0 ? (9 - i / 2) + "  " : "   ");
            display.append(lines[i]).append('\n');
        }
        display.append("   a b c d e f g h i");
        board.setText(display);
        String turn = response.winner < 0 ? "Turno " + side(response.turn)
                : "Vencedor " + side(response.winner);
        summary.setText(turn + "  ·  Paredes  A " + response.wallsA + " / B " + response.wallsB);
        setBusy(false);
    }

    private static String side(int player) { return player == 0 ? "A" : "B"; }

    private static String error(String status) {
        switch (status) {
            case "illegal": return "Jogada rejeitada pelas regras.";
            case "stale": return "Estado desatualizado. Escolha a jogada novamente.";
            case "finished": return "A partida já acabou.";
            default: return "Pedido inválido.";
        }
    }

    private void showFailure(Exception failure) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            state = null;
            setBusy(false);
            event.setText("Falha no simulador: " + failure.getMessage());
        });
    }

    @Override protected void onDestroy() {
        executor.execute(() -> { if (process != null) process.destroy(); });
        executor.shutdown();
        super.onDestroy();
    }
}
