package org.megler.droid;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Map;

/**
 * Megler's virtual root (tweaked fork): the daemon half of tools/su-client.c.
 *
 * The client binary (in the root at bin/su and xbin/su) connects here -- an abstract socket
 * in this app's own uid namespace, started by the player activity when the "Virtual root"
 * switch is on -- and the daemon runs what it asks on the phone's own shell, with the guest's
 * folders translated to their host paths (/data/data/ is the app's folder here, /sdcard the
 * shared storage, /system the unpacked root). Nothing is setuid: this process is already the
 * phone app every guest runs inside, so "root" is an identity the client and this daemon
 * agree on (uid=0 in `id`), not a privilege boundary crossed. Off is the default, and with
 * it off the client cannot connect at all -- an app then sees no su.
 */
final class VirtualSu {
    private VirtualSu() {}

    private static boolean started;

    /** Starts the listener once per process, when the switch is on. From the player activity. */
    static synchronized void startIfEnabled(final Library library) {
        if (started) return;
        SharedPreferences prefs = library.context.getSharedPreferences("virtual", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("su_enabled", false)) return;
        started = true;
        new Thread(new Runnable() {
            @Override public void run() { serve(library); }
        }, "megler-virtual-su").start();
    }

    private static void serve(Library library) {
        LocalServerSocket server;
        try {
            server = new LocalServerSocket("megler_virtual_su");
        } catch (IOException e) {
            return;
        }
        for (;;) {
            final LocalSocket socket;
            try {
                socket = server.accept();
            } catch (IOException e) {
                return;
            }
            final Library lib = library;
            new Thread(new Runnable() {
                @Override public void run() { handle(socket, lib); }
            }, "megler-virtual-su-conn").start();
        }
    }

    private static void handle(LocalSocket socket, Library library) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            OutputStream out = socket.getOutputStream();
            if (!"PING".equals(in.readLine()) || !peerIsOurs(socket)) {
                socket.close();
                return;
            }
            out.write("SU1_OK\n".getBytes("UTF-8"));
            out.flush();
            String request = in.readLine();
            if (request == null) {
                socket.close();
                return;
            }
            if ("SHELL".equals(request)) {
                shell(in, out, library);
            } else if (request.startsWith("CMD ")) {
                String cwd = in.readLine();
                String envs = in.readLine();
                exec(out, library, request.substring(4), cwd, envs);
            }
            socket.close();
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** The abstract namespace is shared device-wide: only this app's own processes may ask. */
    private static boolean peerIsOurs(LocalSocket socket) {
        try {
            Object credentials = socket.getClass().getMethod("getPeerCredentials").invoke(socket);
            Object uid = credentials.getClass().getMethod("getUid").invoke(credentials);
            return uid instanceof Number && ((Number) uid).intValue() == Process.myUid();
        } catch (Throwable t) {
            return true;
        }
    }

    private static ProcessBuilder rootShell(Library library, String cwd) {
        ProcessBuilder pb = new ProcessBuilder("/system/bin/sh");
        File dir = new File(translate(cwd != null ? cwd : "/", library));
        pb.directory(dir.isDirectory() ? dir : library.files);
        Map<String, String> env = pb.environment();
        env.put("HOME", "/root");
        env.put("USER", "root");
        env.put("LOGNAME", "root");
        env.put("PATH", "/system/xbin:/system/bin:/sbin:/system/sbin:/vendor/bin:/vendor/xbin");
        return pb;
    }

    private static void exec(OutputStream out, Library library, String cmd, String cwd, String envs) throws IOException {
        new File(library.storageDir(), "tmp").mkdirs();
        ProcessBuilder pb = rootShell(library, cwd);
        pb.command("/system/bin/sh", "-c", translate(cmd, library));
        Map<String, String> env = pb.environment();
        if (envs != null && envs.startsWith("ENV ")) {
            for (String pair : envs.substring(4).split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0) env.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
            // Ours stay ours, whatever the client forwarded.
            env.put("HOME", "/root");
            env.put("PATH", "/system/xbin:/system/bin:/sbin:/system/sbin:/vendor/bin:/vendor/xbin");
        }
        pb.redirectErrorStream(true);
        Process process = pb.start();
        InputStream pin = process.getInputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = pin.read(buf)) > 0) {
            out.write(buf, 0, n);
            out.flush();
        }
        int code;
        try {
            code = process.waitFor();
        } catch (InterruptedException e) {
            code = 1;
        }
        out.write(("\nSU1_EXIT " + code + "\n").getBytes("UTF-8"));
        out.flush();
    }

    private static void shell(final BufferedReader in, final OutputStream out, Library library) throws IOException {
        new File(library.storageDir(), "tmp").mkdirs();
        ProcessBuilder pb = rootShell(library, "/");
        pb.redirectErrorStream(true);
        final Process process = pb.start();
        final OutputStream pin = process.getOutputStream();
        Thread pump = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    char[] buf = new char[8192];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (n > 0) {
                            pin.write(new String(buf, 0, n).getBytes("UTF-8"));
                            pin.flush();
                        }
                    }
                } catch (IOException ignored) {
                }
                try { pin.close(); } catch (IOException ignored) {}
            }
        }, "megler-virtual-su-in");
        pump.start();
        InputStream pout = process.getInputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = pout.read(buf)) > 0) {
            out.write(buf, 0, n);
            out.flush();
        }
        try {
            process.waitFor();
        } catch (InterruptedException ignored) {
        }
    }

    /** Guest paths in a command or a working directory, as the host paths they mean here. */
    private static String translate(String s, Library library) {
        if (s == null) return "";
        String apps = new File(library.files, "apps").getPath();
        String storage = library.storageDir().getPath();
        String root = library.rootDir().getPath();
        s = s.replace("/data/data/", apps + "/");
        s = s.replace("/data/local/tmp", storage + "/tmp");
        s = s.replace("/storage/emulated/0/", storage + "/");
        s = s.replace("/mnt/sdcard/", storage + "/");
        s = s.replace("/sdcard/", storage + "/");
        s = s.replace("/system/", root + "/");
        return s;
    }
}
