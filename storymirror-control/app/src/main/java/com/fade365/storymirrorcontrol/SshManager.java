package com.fade365.storymirrorcontrol;

import android.content.Context;
import android.net.Uri;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class SshManager {
    static final String SERVICE = "tg-story-mirror";
    static final String SESSION_FILE = "/var/lib/tg-story-mirror/stories_session.session";
    private final Context context;
    private Session session;
    private String host;
    private int port;
    private String user;

    SshManager(Context context) {
        this.context = context.getApplicationContext();
    }

    synchronized void connect(String host, int port, String user, String password) throws Exception {
        disconnect();
        this.host = host;
        this.port = port;
        this.user = user;

        JSch jsch = new JSch();
        String knownHosts = context.getFilesDir().getAbsolutePath() + "/known_hosts";
        java.io.File kh = new java.io.File(knownHosts);
        if (!kh.exists()) kh.createNewFile();
        jsch.setKnownHosts(knownHosts);

        com.jcraft.jsch.HostKey[] known = jsch.getHostKeyRepository().getHostKey(host, null);
        if (known == null || known.length == 0) {
            Session probe = jsch.getSession(user, host, port);
            probe.setPassword("storymirror-hostkey-probe-not-a-real-password");
            probe.setConfig("StrictHostKeyChecking", "no");
            probe.setConfig("PreferredAuthentications", "password");
            try {
                probe.connect(9000);
            } catch (Exception expectedAuthFailure) {
            } finally {
                try { probe.disconnect(); } catch (Exception ignored) {}
            }
            com.jcraft.jsch.HostKey[] nowKnown = jsch.getHostKeyRepository().getHostKey(host, null);
            if (nowKnown == null || nowKnown.length == 0) {
                throw new Exception("Не удалось сохранить SSH host key при первом подключении");
            }
        }

        session = jsch.getSession(user, host, port);
        session.setPassword(password);
        session.setConfig("StrictHostKeyChecking", "yes");
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive");
        session.setServerAliveInterval(15000);
        session.setServerAliveCountMax(3);
        session.connect(12000);
    }

    synchronized boolean isConnected() {
        return session != null && session.isConnected();
    }

    synchronized String endpoint() {
        return user + "@" + host + ":" + port;
    }

    synchronized void disconnect() {
        if (session != null) {
            try { session.disconnect(); } catch (Exception ignored) {}
        }
        session = null;
    }

    private void requireConnected() {
        if (!isConnected()) throw new IllegalStateException("SSH не подключён");
    }

    synchronized String exec(String command, int timeoutMs) throws Exception {
        requireConnected();
        ChannelExec ch = (ChannelExec) session.openChannel("exec");
        ch.setCommand(command);
        ch.setInputStream(null);
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ch.setErrStream(err);
        InputStream in = ch.getInputStream();
        ch.connect(6000);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            while (in.available() > 0) {
                int n = in.read(buf);
                if (n < 0) break;
                out.write(buf, 0, n);
            }
            if (ch.isClosed()) break;
            if (System.currentTimeMillis() > deadline) {
                ch.disconnect();
                throw new Exception("Команда превысила таймаут " + timeoutMs + " мс");
            }
            Thread.sleep(40);
        }
        int status = ch.getExitStatus();
        ch.disconnect();
        String stdout = new String(out.toByteArray(), StandardCharsets.UTF_8);
        String stderr = new String(err.toByteArray(), StandardCharsets.UTF_8);
        if (status != 0) {
            throw new Exception("exit=" + status + (stderr.trim().isEmpty() ? "" : "\n" + stderr.trim()) +
                    (stdout.trim().isEmpty() ? "" : "\n" + stdout.trim()));
        }
        return stdout.trim();
    }

    synchronized void upload(Context ctx, Uri uri, String remotePath) throws Exception {
        requireConnected();
        ChannelSftp sftp = (ChannelSftp) session.openChannel("sftp");
        sftp.connect(6000);
        try (InputStream input = ctx.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new Exception("Не удалось открыть выбранный файл");
            sftp.put(input, remotePath);
        } finally {
            sftp.disconnect();
        }
    }

    String statusCommand() {
        return "printf 'state='; systemctl is-active " + SERVICE + " || true; " +
                "printf 'enabled='; systemctl is-enabled " + SERVICE + " 2>/dev/null || true; " +
                "printf 'pid='; systemctl show -p MainPID --value " + SERVICE + "; " +
                "printf 'since='; systemctl show -p ActiveEnterTimestamp --value " + SERVICE + "; " +
                "printf 'session='; stat -c '%s bytes | %y | %U:%G | %a' " + SESSION_FILE + " 2>/dev/null || echo missing; " +
                "printf 'backups='; find /var/lib/tg-story-mirror -maxdepth 1 -type f -name 'stories_session.session.backup-*' 2>/dev/null | wc -l";
    }

    String logsCommand(int lines) {
        int safe = Math.max(20, Math.min(lines, 1000));
        return "journalctl -u " + SERVICE + " -n " + safe + " --no-pager -o short-iso";
    }

    String sourceCommand() {
        return "E='/etc/tg-story-mirror.env'; " +
                "test -f \"$E\" || { echo 'env file not found' >&2; exit 20; }; " +
                "sed -n 's/^TG_SOURCE=//p' \"$E\" | tail -n 1";
    }

    String listSourcesCommand() {
        return "set -eu; " +
                "E='/etc/tg-story-mirror.env'; test -f \"$E\"; set -a; . \"$E\"; set +a; " +
                "PID=$(systemctl show -p MainPID --value " + SERVICE + "); " +
                "PY=''; " +
                "if [ -n \"$PID\" ] && [ \"$PID\" != 0 ]; then PY=$(tr '\\000' '\\n' < \"/proc/$PID/cmdline\" 2>/dev/null | head -n1 || true); fi; " +
                "if [ -z \"$PY\" ] || [ ! -x \"$PY\" ]; then " +
                "for C in /opt/tg-story-mirror/.venv/bin/python /root/tg-story-mirror/.venv/bin/python $(command -v python3 2>/dev/null || true); do " +
                "if [ -n \"$C\" ] && [ -x \"$C\" ]; then PY=\"$C\"; break; fi; done; fi; " +
                "test -x \"$PY\"; " +
                "export SM_SESSION='/var/lib/tg-story-mirror/stories_session.session'; " +
                "\"$PY\" - <<'PY'\\n" +
                "import asyncio, os, sqlite3, tempfile\\n" +
                "from telethon import TelegramClient\\n" +
                "from telethon.tl.types import User\\n" +
                "from telethon.tl.functions.contacts import GetContactsRequest\\n" +
                "def clean(v):\\n" +
                "    return str(v or '').replace('\\t', ' ').replace('\\r', ' ').replace('\\n', ' ').strip()\\n" +
                "async def main():\\n" +
                "    src = os.environ['SM_SESSION']\\n" +
                "    fd, tmp = tempfile.mkstemp(prefix='storymirror-source-', suffix='.session', dir='/tmp')\\n" +
                "    os.close(fd)\\n" +
                "    try:\\n" +
                "        s = sqlite3.connect('file:' + src + '?mode=ro', uri=True)\\n" +
                "        d = sqlite3.connect(tmp)\\n" +
                "        s.backup(d); d.close(); s.close()\\n" +
                "        base = tmp[:-8] if tmp.endswith('.session') else tmp\\n" +
                "        c = TelegramClient(base, int(os.environ['TG_API_ID']), os.environ['TG_API_HASH'])\\n" +
                "        await c.connect()\\n" +
                "        if not await c.is_user_authorized():\\n" +
                "            raise RuntimeError('Telegram session is not authorized')\\n" +
                "        users = {}\\n" +
                "        async for dialog in c.iter_dialogs():\\n" +
                "            e = dialog.entity\\n" +
                "            if isinstance(e, User) and not getattr(e, 'bot', False):\\n" +
                "                users[e.id] = e\\n" +
                "        try:\\n" +
                "            contacts = await c(GetContactsRequest(hash=0))\\n" +
                "            for e in contacts.users:\\n" +
                "                if isinstance(e, User) and not getattr(e, 'bot', False): users[e.id] = e\\n" +
                "        except Exception:\\n" +
                "            pass\\n" +
                "        rows = []\\n" +
                "        for e in users.values():\\n" +
                "            username = clean(getattr(e, 'username', None))\\n" +
                "            name = clean(' '.join(x for x in [getattr(e, 'first_name', None), getattr(e, 'last_name', None)] if x))\\n" +
                "            rows.append((name.lower(), e.id, username, name))\\n" +
                "        for _, uid, username, name in sorted(rows)[:300]:\\n" +
                "            print(f'{uid}\\t{username}\\t{name}')\\n" +
                "        await c.disconnect()\\n" +
                "    finally:\\n" +
                "        for p in (tmp, tmp + '-journal', tmp + '-wal', tmp + '-shm'):\\n" +
                "            try: os.remove(p)\\n" +
                "            except FileNotFoundError: pass\\n" +
                "asyncio.run(main())\\n" +
                "PY";
    }

    String setSourceCommand(String source) {
        if (source == null || !source.matches("(@?[A-Za-z0-9_]{3,64}|-?[0-9]{1,20})")) {
            throw new IllegalArgumentException("Недопустимый TG_SOURCE");
        }

        return "set -eu; " +
                "E='/etc/tg-story-mirror.env'; test -f \"$E\"; " +
                "TS=$(date +%Y%m%d-%H%M%S); B=\"$E.backup-$TS\"; cp -a \"$E\" \"$B\"; " +
                "SOURCE='" + source + "'; " +
                "if grep -q '^TG_SOURCE=' \"$E\"; then " +
                "sed -i \"s|^TG_SOURCE=.*$|TG_SOURCE=$SOURCE|\" \"$E\"; " +
                "else printf '\\nTG_SOURCE=%s\\n' \"$SOURCE\" >> \"$E\"; fi; " +
                "systemctl restart " + SERVICE + "; sleep 3; " +
                "STATE=$(systemctl is-active " + SERVICE + " || true); " +
                "echo backup=$B; echo source=$SOURCE; echo state=$STATE; " +
                "if [ \"$STATE\" != active ]; then " +
                "cp -a \"$B\" \"$E\"; systemctl restart " + SERVICE + " || true; " +
                "echo rollback=true; echo 'StoryMirror failed after TG_SOURCE change; env restored' >&2; exit 21; fi; " +
                "journalctl -u " + SERVICE + " -n 18 --no-pager -o short-iso";
    }

    String actionCommand(String action) {
        if (!(action.equals("start") || action.equals("stop") || action.equals("restart"))) {
            throw new IllegalArgumentException("Недопустимое действие");
        }
        return "systemctl " + action + " " + SERVICE + "; sleep 1; systemctl is-active " + SERVICE + " || true";
    }

    String replaceSessionCommand() {
        String tmp = SESSION_FILE + ".upload";
        return "set -eu; " +
                "S='" + SESSION_FILE + "'; T='" + tmp + "'; " +
                "test -s \"$T\"; " +
                "python3 -c \"import sqlite3,sys; c=sqlite3.connect(sys.argv[1]); c.execute('PRAGMA schema_version').fetchone(); c.close()\" \"$T\"; " +
                "OWNER=$(stat -c '%U:%G' \"$S\" 2>/dev/null || echo root:root); " +
                "MODE=$(stat -c '%a' \"$S\" 2>/dev/null || echo 600); " +
                "TS=$(date +%Y%m%d-%H%M%S); B=\"$S.backup-$TS\"; " +
                "systemctl stop " + SERVICE + "; " +
                "if [ -f \"$S\" ]; then cp -a \"$S\" \"$B\"; fi; " +
                "chown \"$OWNER\" \"$T\"; chmod \"$MODE\" \"$T\"; mv -f \"$T\" \"$S\"; " +
                "systemctl start " + SERVICE + "; sleep 3; " +
                "echo backup=$B; echo state=$(systemctl is-active " + SERVICE + " || true); " +
                "journalctl -u " + SERVICE + " -n 12 --no-pager -o short-iso";
    }

    String rollbackLatestCommand() {
        return "set -eu; S='" + SESSION_FILE + "'; " +
                "B=$(find /var/lib/tg-story-mirror -maxdepth 1 -type f -name 'stories_session.session.backup-*' -printf '%T@ %p\\n' 2>/dev/null | sort -nr | head -n1 | cut -d' ' -f2-); " +
                "test -n \"$B\"; systemctl stop " + SERVICE + "; cp -a \"$B\" \"$S\"; systemctl start " + SERVICE + "; sleep 3; " +
                "echo restored=$B; echo state=$(systemctl is-active " + SERVICE + " || true); " +
                "journalctl -u " + SERVICE + " -n 12 --no-pager -o short-iso";
    }
}
