package org.wallrace.lab;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;

public final class WallraceEntryProvider extends ContentProvider
        implements Application.ActivityLifecycleCallbacks {
    private WallraceBridge bridge;
    private Activity host;
    @Override public boolean onCreate() {
        Application app = (Application) getContext().getApplicationContext();
        app.registerActivityLifecycleCallbacks(this);
        return true;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {
        if (!activity.getClass().getName().equals("com.francis.blocade.MainActivity")) return;
        if (bridge != null) bridge.stop();
        host = activity;
        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
        SharedPreferences preferences = activity.getSharedPreferences("wallrace", 0);
        Button button = new Button(activity);
        button.setText("Auto: desligado");
        button.setContentDescription("Ativar jogadas automáticas");
        bridge = new WallraceBridge(activity, (enabled, message) -> {
            button.setText(message != null ? message : enabled ? "Auto: ligado" : "Auto: desligado");
            button.setContentDescription(enabled ? "Desativar jogadas automáticas" : "Ativar jogadas automáticas");
        });
        bridge.start();
        button.setOnClickListener(view -> bridge.toggle());

        Button profileButton = new Button(activity);
        WallraceBridge.Profile saved;
        try {
            saved = WallraceBridge.Profile.valueOf(preferences.getString("profile", "LOW"));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            saved = WallraceBridge.Profile.LOW;
        }
        bridge.setProfile(saved);
        profileButton.setText("Perfil: " + saved.label);
        profileButton.setContentDescription("Escolher perfil de análise");
        profileButton.setOnClickListener(view -> {
            String[] labels = {"Low · alvo 0,45 s", "Medium · alvo 2,5 s",
                    "High · alvo 5 s", "Extra High · alvo 10 s"};
            new AlertDialog.Builder(activity).setTitle("Perfil de análise")
                    .setItems(labels, (dialog, index) -> {
                        WallraceBridge.Profile profile = WallraceBridge.Profile.values()[index];
                        bridge.setProfile(profile);
                        preferences.edit().putString("profile", profile.name()).apply();
                        profileButton.setText("Perfil: " + profile.label);
                    }).show();
        });

        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.addView(button);
        controls.addView(profileButton);
        Button historyButton = new Button(activity);
        historyButton.setText("Histórico");
        historyButton.setOnClickListener(view -> showHistory(activity));
        controls.addView(historyButton);

        float density = activity.getResources().getDisplayMetrics().density;
        int margin = Math.round(12 * density);
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        layout.setMarginStart(margin);
        layout.topMargin = margin;
        controls.setElevation(Math.round(8 * density));
        controls.setOnApplyWindowInsetsListener((view, insets) -> {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
            boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            params.setMarginStart(margin + (rtl ? insets.getSystemWindowInsetRight() : insets.getSystemWindowInsetLeft()));
            params.topMargin = margin + insets.getSystemWindowInsetTop();
            view.setLayoutParams(params);
            return insets;
        });
        decor.addView(controls, layout);
        controls.requestApplyInsets();
    }

    private static void showHistory(Activity activity) {
        File[] matches = WallraceBridge.historyDirectory(activity)
                .listFiles((directory, name) -> name.endsWith(".jsonl"));
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Histórico de partidas");
        if (matches == null || matches.length == 0) {
            dialog.setMessage("Nenhuma partida registrada ainda.").setPositiveButton("Fechar", null).show();
            return;
        }
        Arrays.sort(matches, Comparator.comparing(File::getName).reversed());
        String[] labels = new String[matches.length];
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
        for (int i = 0; i < matches.length; i++) {
            String name = matches[i].getName();
            labels[i] = format.format(new Date(Long.parseLong(name.substring(0, name.indexOf('-')))));
        }
        dialog.setItems(labels, (selection, index) -> new AlertDialog.Builder(activity)
                .setTitle(labels[index]).setMessage("Copie a partida em JSONL para analisá-la depois.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Copiar JSONL", (confirm, which) -> {
                    try {
                        String contents = new String(Files.readAllBytes(matches[index].toPath()), StandardCharsets.UTF_8);
                        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(ClipData.newPlainText(matches[index].getName(), contents));
                        Toast.makeText(activity, "Partida copiada", Toast.LENGTH_SHORT).show();
                    } catch (IOException error) {
                        Toast.makeText(activity, "Falha ao ler a partida", Toast.LENGTH_SHORT).show();
                    }
                }).show()).show();
    }

    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityResumed(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {
        if (activity == host && bridge != null)
            bridge.disable();
    }
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {
        if (activity == host && bridge != null) {
            bridge.stop();
            bridge = null;
            host = null;
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] args, String order) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
