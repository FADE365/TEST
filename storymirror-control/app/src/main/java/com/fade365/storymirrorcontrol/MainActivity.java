package com.fade365.storymirrorcontrol;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {
    private static final int PICK_SESSION = 7001;
    private static final Pattern SOURCE_USERNAME = Pattern.compile("^@?[A-Za-z0-9_]{3,64}$");
    private static final Pattern SOURCE_ID = Pattern.compile("^-?[0-9]{1,20}$");

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SshManager ssh;
    private SecurePrefs prefs;

    private EditText host, port, user, password, sourceInput;
    private TextView connectionState, serviceState, currentSource, selectedFile, logView;
    private CheckBox autoLogs;
    private Uri selectedSession;

    private final Runnable logTicker = new Runnable() {
        @Override public void run() {
            if (autoLogs != null && autoLogs.isChecked() && ssh.isConnected()) refreshLogs(false);
            main.postDelayed(this, 5000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ssh = new SshManager(this);
        prefs = new SecurePrefs(this);
        setContentView(buildUi());
        loadSettings();
        main.postDelayed(logTicker, 5000);
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(logTicker);
        io.execute(() -> ssh.disconnect());
        io.shutdown();
        super.onDestroy();
    }

    private View buildUi() {
        ScrollView rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(Color.BLACK);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(18), dp(14), dp(32));
        rootScroll.addView(root);

        TextView title = text("STORYMIRROR / CONTROL v1.1", 21, true);
        root.addView(title);
        root.addView(text("SSH controller for tg-story-mirror", 12, false));

        section(root, "SERVER");
        host = input("Host", false); root.addView(host);
        LinearLayout row1 = row();
        port = input("Port", false); port.setInputType(InputType.TYPE_CLASS_NUMBER); row1.addView(port, weight());
        user = input("Login", false); row1.addView(user, weight()); root.addView(row1);
        password = input("Password", true); root.addView(password);
        LinearLayout row2 = row();
        row2.addView(button("CONNECT", v -> connect()), weight());
        row2.addView(button("DISCONNECT", v -> disconnect()), weight());
        root.addView(row2);
        connectionState = text("OFFLINE", 13, true); root.addView(connectionState);

        section(root, "SERVICE");
        serviceState = text("—", 13, false); root.addView(serviceState);
        LinearLayout serviceButtons = row();
        serviceButtons.addView(button("START", v -> serviceAction("start")), weight());
        serviceButtons.addView(button("STOP", v -> confirmStop()), weight());
        serviceButtons.addView(button("RESTART", v -> serviceAction("restart")), weight());
        root.addView(serviceButtons);
        root.addView(button("REFRESH STATUS", v -> refreshStatus()), match());

        section(root, "MIRROR SOURCE");
        root.addView(text("Telegram-пользователь, чьи истории зеркалируются. Меняет TG_SOURCE в /etc/tg-story-mirror.env.", 11, false));
        currentSource = text("current source: —", 13, true); root.addView(currentSource);
        sourceInput = input("@username или Telegram user ID", false); root.addView(sourceInput);
        root.addView(button("CHOOSE FROM TELEGRAM", v -> chooseSourceFromTelegram()), match());
        LinearLayout sourceButtons = row();
        sourceButtons.addView(button("LOAD CURRENT", v -> refreshSource(true)), weight());
        sourceButtons.addView(button("APPLY + RESTART", v -> confirmSourceChange()), weight());
        root.addView(sourceButtons);
        root.addView(text("Примеры: @username или 123456789. Перед изменением env создаётся backup.", 11, false));

        section(root, "LOGS");
        LinearLayout logButtons = row();
        logButtons.addView(button("REFRESH", v -> refreshLogs(true)), weight());
        autoLogs = new CheckBox(this);
        autoLogs.setText("AUTO 5s"); autoLogs.setTextColor(Color.WHITE);
        autoLogs.setButtonTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        logButtons.addView(autoLogs, weight()); root.addView(logButtons);
        HorizontalScrollView h = new HorizontalScrollView(this);
        logView = text("Подключись к серверу.", 11, false);
        logView.setTextIsSelectable(true);
        logView.setMinHeight(dp(260));
        logView.setPadding(dp(8), dp(8), dp(8), dp(8));
        logView.setBackgroundColor(Color.rgb(12,12,12));
        h.addView(logView, new HorizontalScrollView.LayoutParams(-2, -2));
        root.addView(h, new LinearLayout.LayoutParams(-1, dp(330)));

        section(root, "ACCOUNT");
        root.addView(text("Telethon session: /var/lib/tg-story-mirror/stories_session.session", 11, false));
        selectedFile = text("file: not selected", 12, false); root.addView(selectedFile);
        root.addView(button("SELECT .SESSION", v -> pickSession()), match());
        root.addView(button("UPLOAD + BACKUP + RESTART", v -> confirmReplace()), match());
        root.addView(button("ROLLBACK LATEST BACKUP", v -> confirmRollback()), match());
        root.addView(text("Этот блок меняет аккаунт, ПОД КОТОРЫМ работает StoryMirror. MIRROR SOURCE выше меняет пользователя-источник сторис.", 11, false));

        section(root, "SECURITY");
        root.addView(text("Пароль не встроен в APK. После CONNECT он хранится локально через Android Keystore (AES-GCM). SSH host key запоминается при первом подключении и проверяется далее.", 11, false));
        root.addView(button("FORGET SAVED PASSWORD", v -> {
            prefs.clearPassword(); password.setText(""); toast("Сохранённый пароль удалён");
        }), match());
        return rootScroll;
    }

    private void loadSettings() {
        host.setText(prefs.getHost());
        port.setText(String.valueOf(prefs.getPort()));
        user.setText(prefs.getUser());
        password.setText(prefs.getPassword());
    }

    private void connect() {
        String h = host.getText().toString().trim();
        String u = user.getText().toString().trim();
        String p = password.getText().toString();
        int po;
        try { po = Integer.parseInt(port.getText().toString().trim()); }
        catch (Exception e) { toast("Некорректный порт"); return; }
        if (h.isEmpty() || u.isEmpty() || p.isEmpty()) { toast("Нужны host, login и password"); return; }
        setConnection("CONNECTING…", Color.LTGRAY);
        io.execute(() -> {
            try {
                ssh.connect(h, po, u, p);
                prefs.saveConnection(h, po, u, p);
                main.post(() -> {
                    setConnection("ONLINE / " + ssh.endpoint(), Color.WHITE);
                    refreshStatus();
                    refreshSource(false);
                    refreshLogs(false);
                });
            } catch (Exception e) {
                main.post(() -> { setConnection("OFFLINE", Color.RED); error("SSH", e); });
            }
        });
    }

    private void disconnect() {
        io.execute(() -> {
            ssh.disconnect();
            main.post(() -> {
                setConnection("OFFLINE", Color.LTGRAY);
                serviceState.setText("—");
                currentSource.setText("current source: —");
            });
        });
    }

    private void refreshStatus() {
        if (!requireConnection()) return;
        io.execute(() -> {
            try {
                String out = ssh.exec(ssh.statusCommand(), 12000);
                main.post(() -> serviceState.setText(out));
            } catch (Exception e) { main.post(() -> error("Status", e)); }
        });
    }

    private void refreshSource(boolean showErrors) {
        if (!ssh.isConnected()) {
            if (showErrors) toast("Сначала подключись по SSH");
            return;
        }
        io.execute(() -> {
            try {
                String value = normalizeSourceValue(ssh.exec(ssh.sourceCommand(), 12000));
                main.post(() -> {
                    currentSource.setText("current source: " + (value.isEmpty() ? "(not configured)" : value));
                    if (!value.isEmpty()) sourceInput.setText(value);
                });
            } catch (Exception e) {
                if (showErrors) main.post(() -> error("Mirror source", e));
            }
        });
    }

    private String normalizeSourceValue(String value) {
        String v = value == null ? "" : value.trim();
        if (v.length() >= 2 &&
                ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            v = v.substring(1, v.length() - 1).trim();
        }
        return v;
    }

    private void chooseSourceFromTelegram() {
        if (!requireConnection()) return;
        toast("Загружаю пользователей Telegram…");
        io.execute(() -> {
            try {
                String out = ssh.exec(ssh.listSourcesCommand(), 45000);
                String[] lines = out.trim().isEmpty() ? new String[0] : out.split("\\n");
                if (lines.length == 0) {
                    main.post(() -> toast("Пользователи не найдены"));
                    return;
                }
                String[] labels = new String[lines.length];
                String[] values = new String[lines.length];
                for (int i = 0; i < lines.length; i++) {
                    String[] parts = lines[i].split("\\t", 3);
                    String id = parts.length > 0 ? parts[0].trim() : "";
                    String username = parts.length > 1 ? parts[1].trim() : "";
                    String name = parts.length > 2 ? parts[2].trim() : "";
                    values[i] = username.isEmpty() ? id : "@" + username;
                    String meta = username.isEmpty() ? "ID " + id : "@" + username + "  •  ID " + id;
                    labels[i] = (name.isEmpty() ? values[i] : name) + "\\n" + meta;
                }
                main.post(() -> new AlertDialog.Builder(this)
                        .setTitle("Выбери источник сторис")
                        .setItems(labels, (d, which) -> {
                            sourceInput.setText(values[which]);
                            toast("Выбрано: " + values[which]);
                        })
                        .setNegativeButton("Отмена", null)
                        .show());
            } catch (Exception e) {
                main.post(() -> error("Telegram users", e));
            }
        });
    }

    private void confirmSourceChange() {
        if (!requireConnection()) return;
        String source = sourceInput.getText().toString().trim();
        if (!isValidSource(source)) {
            toast("Укажи @username или числовой Telegram user ID");
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Сменить источник историй?")
                .setMessage("Новый TG_SOURCE: " + source +
                        "\n\nТекущий env будет сохранён в backup, затем StoryMirror перезапустится.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("ПРИМЕНИТЬ", (d,w) -> changeSource(source))
                .show();
    }

    private boolean isValidSource(String source) {
        return SOURCE_USERNAME.matcher(source).matches() || SOURCE_ID.matcher(source).matches();
    }

    private void changeSource(String source) {
        io.execute(() -> {
            try {
                String result = ssh.exec(ssh.setSourceCommand(source), 35000);
                main.post(() -> {
                    currentSource.setText("current source: " + source);
                    sourceInput.setText(source);
                    logView.setText(result);
                    toast("Источник изменён. StoryMirror перезапущен.");
                    refreshStatus();
                    refreshLogs(false);
                });
            } catch (Exception e) {
                main.post(() -> error("Source change", e));
            }
        });
    }

    private void refreshLogs(boolean showErrors) {
        if (!ssh.isConnected()) { if (showErrors) toast("Сначала подключись по SSH"); return; }
        io.execute(() -> {
            try {
                String out = ssh.exec(ssh.logsCommand(250), 16000);
                String stamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                main.post(() -> logView.setText("[updated " + stamp + "]\n" + out));
            } catch (Exception e) {
                if (showErrors) main.post(() -> error("Logs", e));
            }
        });
    }

    private void serviceAction(String action) {
        if (!requireConnection()) return;
        io.execute(() -> {
            try {
                String out = ssh.exec(ssh.actionCommand(action), 20000);
                main.post(() -> {
                    toast(action + ": " + out);
                    refreshStatus();
                    refreshSource(false);
                    refreshLogs(false);
                });
            } catch (Exception e) { main.post(() -> error(action, e)); }
        });
    }

    private void confirmStop() {
        new AlertDialog.Builder(this).setTitle("Остановить StoryMirror?")
                .setMessage("Зеркалирование прекратится, пока сервис не будет снова запущен.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("STOP", (d,w) -> serviceAction("stop")).show();
    }

    private void pickSession() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/octet-stream", "application/x-sqlite3", "*/*"});
        startActivityForResult(i, PICK_SESSION);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_SESSION && resultCode == RESULT_OK && data != null) {
            selectedSession = data.getData();
            if (selectedSession != null) {
                try {
                    getContentResolver().takePersistableUriPermission(
                            selectedSession, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
                selectedFile.setText("file: " + selectedSession);
            }
        }
    }

    private void confirmReplace() {
        if (!requireConnection()) return;
        if (selectedSession == null) { toast("Сначала выбери Telethon .session"); return; }
        new AlertDialog.Builder(this)
                .setTitle("Сменить Telegram-аккаунт StoryMirror?")
                .setMessage("StoryMirror будет остановлен, текущая session сохранена в backup, новая загружена и сервис перезапущен. Пользователь-источник TG_SOURCE при этом не меняется.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("ЗАМЕНИТЬ", (d,w) -> replaceSession()).show();
    }

    private void replaceSession() {
        Uri uri = selectedSession;
        io.execute(() -> {
            try {
                String tmp = SshManager.SESSION_FILE + ".upload";
                ssh.upload(this, uri, tmp);
                String result = ssh.exec(ssh.replaceSessionCommand(), 35000);
                main.post(() -> {
                    logView.setText(result);
                    toast("Session заменена. Проверь логи.");
                    refreshStatus();
                    refreshSource(false);
                });
            } catch (Exception e) { main.post(() -> error("Account replace", e)); }
        });
    }

    private void confirmRollback() {
        if (!requireConnection()) return;
        new AlertDialog.Builder(this).setTitle("Откатить последнюю session?")
                .setMessage("Будет восстановлен самый свежий backup и перезапущен StoryMirror.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("ROLLBACK", (d,w) -> rollback()).show();
    }

    private void rollback() {
        io.execute(() -> {
            try {
                String result = ssh.exec(ssh.rollbackLatestCommand(), 30000);
                main.post(() -> {
                    logView.setText(result);
                    toast("Backup восстановлен");
                    refreshStatus();
                    refreshSource(false);
                });
            } catch (Exception e) { main.post(() -> error("Rollback", e)); }
        });
    }

    private boolean requireConnection() {
        if (!ssh.isConnected()) { toast("Сначала CONNECT"); return false; }
        return true;
    }

    private void setConnection(String s, int color) {
        connectionState.setText(s);
        connectionState.setTextColor(color);
    }

    private void error(String where, Exception e) {
        new AlertDialog.Builder(this)
                .setTitle(where)
                .setMessage(e.getMessage())
                .setPositiveButton("OK", null)
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void section(LinearLayout root, String name) {
        TextView v = text("\n[ " + name + " ]", 14, true);
        v.setPadding(0, dp(8), 0, dp(6));
        root.addView(v);
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(Color.WHITE);
        v.setTextSize(sp);
        v.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return v;
    }

    private EditText input(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Color.DKGRAY);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setTypeface(Typeface.MONOSPACE);
        e.setBackgroundColor(Color.rgb(12,12,12));
        e.setPadding(dp(8),0,dp(8),0);
        if (secret) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
        lp.setMargins(0,dp(4),0,dp(4));
        e.setLayoutParams(lp);
        return e;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setBackgroundColor(Color.rgb(24,24,24));
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0,dp(3),0,dp(3));
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,dp(48),1f);
        p.setMargins(dp(2),0,dp(2),0);
        return p;
    }

    private LinearLayout.LayoutParams match() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,dp(48));
        p.setMargins(0,dp(3),0,dp(3));
        return p;
    }

    private int dp(int v) {
        return (int)(v * getResources().getDisplayMetrics().density + .5f);
    }
}
