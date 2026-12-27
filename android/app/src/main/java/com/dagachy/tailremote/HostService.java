package com.dagachy.tailremote;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.DisplayMetrics;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/** Foreground service: holds the screen-capture consent and serves the viewer. */
public final class HostService extends Service {
    static final int PORT = 17580;
    private static final String MAGIC_DNS = "[a-z0-9-]+\\.[a-z0-9-]+\\.ts\\.net:" + PORT;
    static final String EXTRA_RESULT = "result", EXTRA_DATA = "data", ACTION_STOP = "stop";
    static volatile String status = "";
    static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay mirror;
    private HttpServer server;
    private long auth;
    private volatile String address;
    private Session session;
    private PowerManager.WakeLock cpuLock, screenLock;
    private WifiManager.WifiLock wifiLock;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(
                new NotificationChannel("host", "Remote access", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, HostService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, "host")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(getString(R.string.sharing))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop), stop).build())
                .build();
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, notification);

        try {
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(
                    intent.getIntExtra(EXTRA_RESULT, Activity.RESULT_CANCELED),
                    intent.getParcelableExtra(EXTRA_DATA));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, main);
            // Android 14 allows one VirtualDisplay per consent; sessions only swap its surface.
            DisplayMetrics m = screen();
            mirror = projection.createVirtualDisplay("TailRemote", m.widthPixels, m.heightPixels,
                    m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, null);
            auth = Native.authCreate(Password.record(this));
            cpuLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tailremote:host");
            cpuLock.acquire();
            wifiLock = getApplicationContext().getSystemService(WifiManager.class)
                    .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tailremote:host");
            wifiLock.acquire();
            // Android ends the capture when the device locks, so keep the screen from timing out.
            // The power button still locks it and ends sharing.
            screenLock = screenWakeLock();
            screenLock.acquire();
            running = true;
            listen.run();
        } catch (Exception e) {
            status = e.toString();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** Binds to the Tailscale address only, and follows it when the VPN comes and goes. */
    private final Runnable listen = new Runnable() {
        @Override public void run() {
            boolean emulator = BuildConfig.DEBUG && Build.HARDWARE.equals("ranchu");
            String now = emulator ? "0.0.0.0" : Net.tailnetAddress();
            if (now == null || !now.equals(address)) {
                if (server != null) server.close();
                server = null;
                address = null;
                closeSession();
                if (now == null) {
                    status = getString(R.string.need_tailscale);
                } else {
                    try {
                        server = new HttpServer(now, PORT, HostService.this::handle);
                        address = now;
                        status = "http://" + now + ":" + PORT;
                    } catch (IOException e) {
                        status = e.getMessage();
                    }
                }
            }
            main.postDelayed(this, 3000);
        }
    };

    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return m;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        Session current = current();
        if (current == null) return;
        DisplayMetrics m = screen();
        try {
            current.startEncoder(m.widthPixels, m.heightPixels, m.densityDpi);
        } catch (Exception e) {
            current.close();
        }
    }

    private synchronized Session current() { return session; }

    private void closeSession() {
        Session old = current();
        if (old != null) old.close();
    }

    @Override public void onDestroy() {
        running = false;
        status = "";
        main.removeCallbacksAndMessages(null);
        if (server != null) server.close();
        closeSession();
        if (mirror != null) mirror.release();
        if (projection != null) projection.stop();
        if (auth != 0) Native.authFree(auth);
        auth = 0;
        if (cpuLock != null && cpuLock.isHeld()) cpuLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (screenLock != null && screenLock.isHeld()) screenLock.release();
    }

    private static HttpServer.Response error(int status, String message) {
        return HttpServer.Response.json(status,
                "{\"error\":" + JSONObject.quote(message) + "}");
    }

    private HttpServer.Response handle(HttpServer.Request r) throws Exception {
        boolean emulator = BuildConfig.DEBUG && Build.HARDWARE.equals("ranchu");
        if (!emulator && !Net.isTailnet(java.net.InetAddress.getByName(r.peer)))
            return error(403, "Private same-origin connection required");
        // Host must be this device's address (no DNS rebinding); writes must be same-origin.
        String host = r.header("host");
        // MagicDNS names are safe too: only Tailscale can publish records under ts.net.
        if (!emulator && !host.equals(address + ":" + PORT) && !host.matches(MAGIC_DNS)) return error(403, "Private same-origin connection required");
        boolean read = r.method.equals("GET") || r.method.equals("HEAD");
        if (!read && !r.header("origin").equals("http://" + host))
            return error(403, "Private same-origin connection required");
        if (!r.path.startsWith("/api/")) return read ? asset(r.path) : error(404, "Not found");

        // Peer discovery and reverse control are desktop features; answer nothing without a password.
        if (r.path.equals("/api/device") || r.path.equals("/api/control-state") || r.path.equals("/api/wake"))
            return error(404, "Not found");
        String[] reply = Native.authRoute(auth, r.peer, r.method, r.path,
                r.header("x-tailremote-session"), r.body);
        int code = Integer.parseInt(reply[0]);
        if (code != 0) {
            HttpServer.Response out = HttpServer.Response.json(code, reply[3]);
            if (!reply[2].equals("0")) out.headers.put("Retry-After", reply[2]);
            return out;
        }
        long grant = Long.parseLong(reply[1]);

        if (read && r.path.equals("/api/status")) return HttpServer.Response.json(200, statusJson());
        if (r.method.equals("POST") && r.path.equals("/api/offer")) return offer(r, grant);
        if (r.path.startsWith("/api/sessions/")) {
            Session current = current();
            String rest = r.path.substring("/api/sessions/".length());
            if (current == null || !(rest.equals(current.id) || rest.startsWith(current.id + "/")))
                return error(404, "Session closed");
            if (r.method.equals("DELETE")) {
                current.close();
                return HttpServer.Response.json(200, "{}");
            }
            if (read && rest.endsWith("/stats")) return HttpServer.Response.json(200, "{}");
            if (rest.endsWith("/stream")) return HttpServer.Response.json(200, "{}");
        }
        return error(404, "Not supported by the Android host");
    }

    private HttpServer.Response offer(HttpServer.Request r, long grant) throws Exception {
        JSONObject body = new JSONObject(new String(r.body, StandardCharsets.UTF_8));
        String sdp = body.getString("sdp");
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        StringBuilder id = new StringBuilder();
        for (byte b : random) id.append(String.format("%02x", b & 0xff));

        synchronized (this) {
            if (session != null) {
                session.sendText("session-replaced");
                session.close();
            }
            Session[] created = new Session[1];
            created[0] = new Session(id.toString(), grant, mirror, () -> {
                synchronized (this) {
                    if (session == created[0]) session = null;
                }
            });
            session = created[0];
        }
        Session mine = current();
        wakeScreen();
        DisplayMetrics m = screen();
        boolean emulator = BuildConfig.DEBUG && Build.HARDWARE.equals("ranchu");
        // The emulator is only reachable through port redirection on the build machine.
        String answer = mine.answer(sdp, emulator ? "127.0.0.1" : address, !emulator,
                m.widthPixels, m.heightPixels, m.densityDpi);
        if (answer == null) {
            mine.close();
            return error(400, "Invalid SDP offer");
        }
        if (emulator) android.util.Log.i("TailRemote", "media port " + mine.port());
        if (!Native.authLive(auth, grant)) {
            mine.close();
            return error(401, "Authentication expired.");
        }
        main.post(() -> watch(mine));
        return HttpServer.Response.json(200,
                new JSONObject().put("sessionID", mine.id).put("sdp", answer).toString());
    }

    /** Ends the stream when the viewer's sign-in does (logout, idle or expiry). */
    private void watch(Session watched) {
        if (current() != watched || auth == 0) return;
        if (!Native.authLive(auth, watched.grant)) watched.close();
        else main.postDelayed(() -> watch(watched), 5000);
    }

    @SuppressWarnings("deprecation")
    private PowerManager.WakeLock screenWakeLock() {
        return getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "tailremote:screen");
    }

    @SuppressWarnings("deprecation")
    private void wakeScreen() {
        getSystemService(PowerManager.class).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "tailremote:wake").acquire(10_000);
    }

    private String statusJson() throws Exception {
        DisplayMetrics m = screen();
        JSONObject display = new JSONObject()
                .put("id", "main").put("name", "main")
                .put("width", Math.round(m.widthPixels / m.density))
                .put("height", Math.round(m.heightPixels / m.density))
                .put("pixelWidth", m.widthPixels).put("pixelHeight", m.heightPixels)
                .put("refreshRate", 60).put("primary", true).put("isVirtual", false);
        boolean tablet = getResources().getConfiguration().smallestScreenWidthDp >= 600;
        return new JSONObject()
                .put("name", Build.MODEL).put("platform", "android")
                .put("deviceType", tablet ? "tablet" : "phone")
                .put("url", "http://" + address + ":" + PORT)
                .put("screenRecording", true).put("accessibility", InputService.enabled())
                .put("codecs", new JSONArray().put("H264"))
                .put("sameDevice", false).put("localSettings", false)
                .put("displays", new JSONArray().put(display))
                .put("connections", current() == null ? 0 : 1)
                .put("displayModes", false).put("virtualDisplays", false)
                .put("sessions", new JSONArray()).put("lan", new JSONArray())
                .toString();
    }

    private HttpServer.Response asset(String path) throws IOException {
        if (path.equals("/") || path.startsWith("/display/")) path = "/index.html";
        if (path.contains("..")) return error(404, "Not found");
        HttpServer.Response out = new HttpServer.Response();
        try (InputStream in = getAssets().open("web" + path)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] chunk = new byte[16 * 1024];
            for (int n = in.read(chunk); n > 0; n = in.read(chunk)) bytes.write(chunk, 0, n);
            out.body = bytes.toByteArray();
        } catch (IOException missing) {
            return error(404, "Not found");
        }
        String extension = path.substring(path.lastIndexOf('.') + 1);
        out.type = extension.equals("html") ? "text/html; charset=utf-8"
                : extension.equals("js") ? "text/javascript; charset=utf-8"
                : extension.equals("css") ? "text/css; charset=utf-8"
                : extension.equals("svg") ? "image/svg+xml"
                : extension.equals("png") ? "image/png"
                : extension.equals("webmanifest") ? "application/manifest+json"
                : "application/octet-stream";
        return out;
    }
}
