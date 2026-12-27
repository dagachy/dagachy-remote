package com.dagachy.tailremote;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Minimal HTTP/1.1: one request per connection, bounded size and concurrency. */
final class HttpServer {
    static final class Request {
        String method, path, peer;
        final Map<String, String> headers = new HashMap<>();
        byte[] body = new byte[0];
        String header(String name) { return headers.getOrDefault(name.toLowerCase(Locale.ROOT), ""); }
    }

    static final class Response {
        int status = 200;
        String type = "application/json";
        byte[] body = new byte[0];
        final Map<String, String> headers = new LinkedHashMap<>();
        static Response json(int status, String json) {
            Response r = new Response();
            r.status = status;
            r.body = json.getBytes(StandardCharsets.UTF_8);
            return r;
        }
    }

    interface Handler { Response handle(Request r) throws Exception; }

    private final ServerSocket socket = new ServerSocket();
    private final ExecutorService pool =
            new ThreadPoolExecutor(2, 16, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final Handler handler;

    HttpServer(String address, int port, Handler handler) throws IOException {
        this.handler = handler;
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(InetAddress.getByName(address), port));
        new Thread(this::accept, "http-accept").start();
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                try {
                    pool.execute(() -> serve(client));
                } catch (RuntimeException busy) {
                    client.close();
                }
            } catch (IOException closed) {
                if (socket.isClosed()) return;
            }
        }
    }

    void close() {
        try { socket.close(); } catch (IOException ignored) { }
        pool.shutdownNow();
    }

    private void serve(Socket client) {
        try (Socket c = client) {
            c.setSoTimeout(10_000);
            InputStream in = new BufferedInputStream(c.getInputStream());
            Request r = new Request();
            r.peer = c.getInetAddress().getHostAddress();
            int[] budget = {16 * 1024};
            String[] first = line(in, budget).split(" ");
            if (first.length != 3) return;
            r.method = first[0];
            int query = first[1].indexOf('?');
            r.path = query < 0 ? first[1] : first[1].substring(0, query);
            for (String h = line(in, budget); !h.isEmpty(); h = line(in, budget)) {
                int colon = h.indexOf(':');
                if (colon < 1) return;
                r.headers.put(h.substring(0, colon).toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            Response response;
            int length = r.header("content-length").isEmpty() ? 0 : Integer.parseInt(r.header("content-length"));
            if (!r.header("transfer-encoding").isEmpty() || length < 0 || length > 512 * 1024) {
                response = Response.json(413, "{\"error\":\"Request body too large\"}");
            } else {
                r.body = new byte[length];
                for (int at = 0; at < length; ) {
                    int n = in.read(r.body, at, length - at);
                    if (n < 0) return;
                    at += n;
                }
                try {
                    response = handler.handle(r);
                } catch (Exception e) {
                    android.util.Log.w("TailRemote", "request failed", e);
                    response = Response.json(500, "{\"error\":\"Host error\"}");
                }
            }
            StringBuilder head = new StringBuilder("HTTP/1.1 ").append(response.status).append(" X\r\n")
                    .append("Content-Type: ").append(response.type).append("\r\n")
                    .append("Content-Length: ").append(response.body.length).append("\r\n")
                    .append("Cache-Control: no-store\r\nConnection: close\r\n")
                    .append("X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n");
            for (Map.Entry<String, String> h : response.headers.entrySet())
                head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
            OutputStream out = c.getOutputStream();
            out.write(head.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            if (!r.method.equals("HEAD")) out.write(response.body);
            out.flush();
        } catch (IOException | NumberFormatException ignored) {
        }
    }

    private static String line(InputStream in, int[] budget) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0 || --budget[0] < 0) throw new IOException("bad request");
            if (c != '\r') bytes.write(c);
        }
        return new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
    }
}
