package themythofcrawl.web;

import themythofcrawl.core.Json;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * WCrawl web UI local HTTP/1.1 server on 127.0.0.1 using pure {@code java.base} ({@link ServerSocket}).
 * <p>
 * Never depends on {@code jdk.httpserver} ({@code com.sun.net.httpserver.HttpServer}), which is omitted from Burp
 * Suite's bundled jlink OpenJDK runtime. Serves static assets from {@code /web/} on the classpath and JSON from a
 * {@link WebModel}. Started on demand, stopped on unload. Every thread is named {@code JCrawl-web-*}.
 */
public final class WebServer {
    /** URL path -> classpath resource. Nothing else is served. */
    static final Map<String, String> FILES = Map.ofEntries(
            Map.entry("/", "/web/index.html"), Map.entry("/index.html", "/web/index.html"),
            Map.entry("/app.css", "/web/app.css"), Map.entry("/app.js", "/web/app.js"),
            Map.entry("/favicon.svg", "/web/favicon.svg"),
            Map.entry("/fonts/be-400.ttf", "/fonts/BeVietnamPro-Regular.ttf"),
            Map.entry("/fonts/be-500.ttf", "/fonts/BeVietnamPro-Medium.ttf"),
            Map.entry("/fonts/be-600.ttf", "/fonts/BeVietnamPro-SemiBold.ttf"),
            Map.entry("/fonts/mono-400.ttf", "/fonts/JetBrainsMono-Regular.ttf"),
            Map.entry("/fonts/mono-600.ttf", "/fonts/JetBrainsMono-SemiBold.ttf"));

    private static final int MAX_HEADER_BYTES = 16 * 1024;
    private static final int DRAIN_LIMIT = 256 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 15_000;

    private final WebModel model;
    private final String secret;
    private final int requestedPort;
    private final boolean directLoopbackAccess;
    private final Map<String, byte[]> assets = new LinkedHashMap<>();
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService pool;
    private int port;

    /** Production constructor: random loopback port, allows direct manual {@code http://127.0.0.1:<port>} access. */
    public WebServer(WebModel model) {
        this(model, WebGuard.newSecret(), 0, true);
    }

    /** Production constructor with optional user-chosen port ({@code 0} = automatic free port). */
    public WebServer(WebModel model, int requestedPort, boolean directLoopbackAccess) {
        this(model, WebGuard.newSecret(), requestedPort, directLoopbackAccess);
    }

    /** Tests pass a known secret (strict key-first mode). */
    public WebServer(WebModel model, String secret) {
        this(model, secret, 0, false);
    }

    public WebServer(WebModel model, String secret, int requestedPort, boolean directLoopbackAccess) {
        if (requestedPort < 0 || requestedPort > 65535) {
            throw new IllegalArgumentException("Port không hợp lệ: " + requestedPort);
        }
        this.model = model;
        this.secret = secret;
        this.requestedPort = requestedPort;
        this.directLoopbackAccess = directLoopbackAccess;
    }

    public synchronized boolean running() {
        return serverSocket != null && !serverSocket.isClosed();
    }

    /** Starts once (idempotent). */
    public synchronized void start() throws IOException {
        if (serverSocket != null && !serverSocket.isClosed()) {
            return;
        }
        for (String f : FILES.values()) {
            if (!assets.containsKey(f)) {
                assets.put(f, load(f));
            }
        }
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort), 64);

        AtomicInteger n = new AtomicInteger();
        ThreadPoolExecutor p = new ThreadPoolExecutor(2, 8, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(128), r -> {
            Thread t = new Thread(r, "JCrawl-web-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.CallerRunsPolicy());
        p.allowCoreThreadTimeOut(true);

        int boundPort = ss.getLocalPort();
        Thread acc = new Thread(() -> acceptLoop(ss, p, boundPort), "JCrawl-web-accept");
        acc.setDaemon(true);
        serverSocket = ss;
        pool = p;
        acceptThread = acc;
        port = boundPort;
        acc.start();
    }

    /** Stops the server and every {@code JCrawl-web*} thread cleanly. */
    public synchronized void stop() {
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
                // closing
            }
        }
        for (Socket s : activeSockets) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing
            }
        }
        activeSockets.clear();
        Thread acc = acceptThread;
        acceptThread = null;
        if (acc != null) {
            acc.interrupt();
            try {
                acc.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        ExecutorService p = pool;
        pool = null;
        if (p != null) {
            p.shutdownNow();
            try {
                p.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public synchronized int port() {
        return port;
    }

    /** Direct loopback URL without query parameters ({@code http://127.0.0.1:<port>}). */
    public synchronized String directUrl() {
        return "http://127.0.0.1:" + port;
    }

    /** Keyed link ({@code http://127.0.0.1:<port>/?k=<secret>}); sets the HttpOnly cookie and redirects to {@code /}. */
    public synchronized String url() {
        return "http://127.0.0.1:" + port + "/?k=" + secret;
    }

    private static byte[] load(String name) throws IOException {
        try (InputStream in = WebServer.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("thiếu tài nguyên web: " + name);
            }
            return in.readAllBytes();
        }
    }

    // ------------------------------------------------------------------------------------------------ socket loop
    private void acceptLoop(ServerSocket ss, ExecutorService exec, int myPort) {
        while (!ss.isClosed()) {
            Socket client;
            try {
                client = ss.accept();
            } catch (SocketException closed) {
                return;
            } catch (IOException e) {
                if (ss.isClosed()) {
                    return;
                }
                continue;
            }
            activeSockets.add(client);
            try {
                exec.execute(() -> handleClient(client, myPort));
            } catch (RejectedExecutionException rejected) {
                activeSockets.remove(client);
                try {
                    client.close();
                } catch (IOException ignored) {
                    // shutting down
                }
            }
        }
    }

    private void handleClient(Socket client, int myPort) {
        try (client) {
            client.setSoTimeout(SOCKET_TIMEOUT_MS);
            client.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(client.getInputStream(), 8192);
            OutputStream out = client.getOutputStream();
            ParsedRequest req = readHeaders(in);
            if (req == null) {
                return;
            }
            handle(req, in, out, myPort);
            out.flush();
        } catch (IOException | RuntimeException ignored) {
            // broken client socket must never kill a worker thread
        } finally {
            activeSockets.remove(client);
        }
    }

    private record ParsedRequest(String method, String rawTarget, Map<String, String> headers) {
        String header(String lowerName) {
            return headers.get(lowerName);
        }
    }

    private static ParsedRequest readHeaders(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream headBuf = new ByteArrayOutputStream(512);
        int state = 0; // matches \r\n\r\n
        while (headBuf.size() < MAX_HEADER_BYTES) {
            int b = in.read();
            if (b < 0) {
                if (headBuf.size() == 0) {
                    return null;
                }
                break;
            }
            headBuf.write(b);
            if ((state == 0 || state == 2) && b == '\r') {
                state++;
            } else if ((state == 1 || state == 3) && b == '\n') {
                state++;
                if (state == 4) {
                    break;
                }
            } else {
                state = (b == '\r') ? 1 : 0;
            }
        }
        if (state != 4) {
            return null;
        }
        String rawHead = headBuf.toString(StandardCharsets.ISO_8859_1);
        String[] lines = rawHead.split("\r\n");
        if (lines.length == 0 || lines[0].isBlank()) {
            return null;
        }
        String[] parts = lines[0].split(" ");
        if (parts.length < 2) {
            return null;
        }
        String method = parts[0].trim();
        String target = parts[1].trim();
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                break;
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(colon + 1).trim();
                headers.merge(k, v, (oldV, newV) -> "cookie".equals(k) ? oldV + "; " + newV : oldV + ", " + newV);
            }
        }
        return new ParsedRequest(method, target, headers);
    }

    // ------------------------------------------------------------------------------------------------ request routing
    private void handle(ParsedRequest req, BufferedInputStream in, OutputStream out, int myPort) throws IOException {
        if (!WebGuard.hostOk(req.header("host"), myPort)) {
            text(out, 421, "Host không hợp lệ", Map.of());
            return;
        }
        URI uri;
        try {
            String t = req.rawTarget();
            if (t.startsWith("http://") || t.startsWith("https://")) {
                URI abs = URI.create(t);
                String p = abs.getRawPath() == null || abs.getRawPath().isEmpty() ? "/" : abs.getRawPath();
                uri = URI.create(abs.getRawQuery() == null ? p : p + "?" + abs.getRawQuery());
            } else {
                uri = URI.create(t);
            }
        } catch (IllegalArgumentException badUri) {
            text(out, 400, "URL không hợp lệ", Map.of());
            return;
        }
        String method = req.method();
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        String query = uri.getRawQuery();
        String k = WebGuard.param(query, "k");

        if ("GET".equals(method) && "/".equals(path) && k != null) {
            if (WebGuard.same(k, secret)) {
                Map<String, List<String>> extra = new LinkedHashMap<>();
                extra.put("Set-Cookie", List.of(WebGuard.setCookie(myPort, secret)));
                extra.put("Location", List.of("/"));
                send(out, 303, null, new byte[0], extra, null);
            } else {
                text(out, 401, "Khóa không đúng. Mở lại bản web từ Burp (WCrawl > Mở bản web).", Map.of());
            }
            return;
        }

        Map<String, List<String>> extraHeaders = new LinkedHashMap<>();
        if (!WebGuard.cookieOk(req.header("cookie"), myPort, secret)) {
            String fetchSite = req.header("sec-fetch-site");
            boolean crossSite = fetchSite != null && "cross-site".equalsIgnoreCase(fetchSite.trim());
            if (!directLoopbackAccess || crossSite) {
                text(out, 401, "Chưa mở từ Burp. Trong Burp bấm \"Mở WCrawl Web\" để mở lại trang này.", Map.of());
                return;
            }
            extraHeaders.put("Set-Cookie", List.of(WebGuard.setCookie(myPort, secret)));
        }

        if (path.startsWith("/api/")) {
            api(req, in, out, myPort, method, path.substring(5), query, extraHeaders);
            return;
        }
        if (!"GET".equals(method)) {
            text(out, 405, "Không hỗ trợ", extraHeaders);
            return;
        }
        String file = FILES.get(path);
        if (file == null) {
            text(out, 404, "Không có trang này", extraHeaders);
            return;
        }
        String cacheOverride = file.endsWith(".ttf") ? "private, max-age=86400" : null;
        send(out, 200, type(file), assets.get(file), extraHeaders, cacheOverride);
    }

    private void api(ParsedRequest req, BufferedInputStream in, OutputStream out, int myPort,
                     String method, String what, String query, Map<String, List<String>> extra) throws IOException {
        if (!what.matches("[a-z][a-z0-9-]{0,31}")) {
            json(out, 404, Map.of("error", "Không có"), extra);
            return;
        }
        try {
            if ("GET".equals(method)) {
                Map<String, String> q = new LinkedHashMap<>();
                if (query != null) {
                    for (String p : query.split("&")) {
                        int eq = p.indexOf('=');
                        if (eq > 0) {
                            q.put(p.substring(0, eq), java.net.URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8));
                        }
                    }
                }
                Object v = model.read(what, q);
                if (v == null) {
                    json(out, 404, Map.of("error", "Không có"), extra);
                } else {
                    json(out, 200, v, extra);
                }
                return;
            }
            if (!"POST".equals(method)) {
                json(out, 405, Map.of("error", "Không hỗ trợ"), extra);
                return;
            }
            if (!WebGuard.postOk(req.header(WebGuard.HEADER.toLowerCase(Locale.ROOT)), req.header("origin"), myPort)) {
                drainBodyQuietly(req, in);
                json(out, 403, Map.of("error", "Thiếu header của WCrawl hoặc sai nguồn"), extra);
                return;
            }
            byte[] body = readBody(req, in);
            if (body == null) {
                json(out, 413, Map.of("error", "Dữ liệu quá lớn"), extra);
                return;
            }
            Map<String, Object> parsed = body.length == 0 ? new LinkedHashMap<>()
                    : Json.parseObject(new String(body, StandardCharsets.UTF_8));
            Map<String, Object> res = model.act(what, parsed == null ? new LinkedHashMap<>() : parsed);
            if (res == null) {
                json(out, 404, Map.of("error", "Không có"), extra);
            } else {
                json(out, 200, res, extra);
            }
        } catch (TimeoutException e) {
            json(out, 503, Map.of("error", "Burp đang bận, thử lại sau giây lát"), extra);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            json(out, 503, Map.of("error", "Đang dừng"), extra);
        } catch (Exception e) {
            json(out, 500, Map.of("error", "Lỗi xử lý (" + e.getClass().getSimpleName() + ")"), extra);
        }
    }

    /** Reads POST body up to {@link WebGuard#MAX_BODY}; returns {@code null} (after draining safely) if too large. */
    private static byte[] readBody(ParsedRequest req, BufferedInputStream in) throws IOException {
        String te = req.header("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
            return readChunkedBody(in);
        }
        String cl = req.header("content-length");
        if (cl == null || cl.isBlank()) {
            return new byte[0];
        }
        long len;
        try {
            len = Long.parseLong(cl.trim());
        } catch (NumberFormatException e) {
            throw new IOException("Content-Length không hợp lệ");
        }
        if (len < 0) {
            throw new IOException("Content-Length âm");
        }
        if (len > WebGuard.MAX_BODY) {
            if (len <= DRAIN_LIMIT) {
                in.readNBytes((int) len);
            }
            return null;
        }
        byte[] b = in.readNBytes((int) len);
        if (b.length < len) {
            throw new EOFException("Thiếu dữ liệu body");
        }
        return b;
    }

    private static void drainBodyQuietly(ParsedRequest req, BufferedInputStream in) {
        String cl = req.header("content-length");
        if (cl == null) {
            return;
        }
        try {
            long len = Long.parseLong(cl.trim());
            if (len > 0 && len <= DRAIN_LIMIT) {
                in.readNBytes((int) len);
            }
        } catch (IOException | NumberFormatException ignored) {
            // best-effort drain to avoid TCP RST before sending 403
        }
    }

    private static byte[] readChunkedBody(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String line = readCrLfLine(in);
            int semi = line.indexOf(';');
            String hex = (semi >= 0 ? line.substring(0, semi) : line).trim();
            int size = Integer.parseInt(hex, 16);
            if (size == 0) {
                readCrLfLine(in);
                return out.toByteArray();
            }
            if (out.size() + size > WebGuard.MAX_BODY) {
                return null;
            }
            byte[] chunk = in.readNBytes(size);
            if (chunk.length < size) {
                throw new EOFException("Chunk thiếu byte");
            }
            out.write(chunk);
            readCrLfLine(in);
        }
    }

    private static String readCrLfLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(32);
        while (buf.size() < 256) {
            int b = in.read();
            if (b < 0) {
                throw new EOFException();
            }
            if (b == '\r') {
                int n = in.read();
                if (n == '\n') {
                    return buf.toString(StandardCharsets.ISO_8859_1);
                }
                buf.write(b);
                if (n >= 0) {
                    buf.write(n);
                }
            } else {
                buf.write(b);
            }
        }
        throw new IOException("Dòng chunk quá dài");
    }

    private static String reasonPhrase(int code) {
        return switch (code) {
            case 200 -> "OK";
            case 303 -> "See Other";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 413 -> "Payload Too Large";
            case 421 -> "Misdirected Request";
            case 500 -> "Internal Server Error";
            case 503 -> "Service Unavailable";
            default -> "Status";
        };
    }

    private static String type(String file) {
        if (file.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (file.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (file.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (file.endsWith(".ttf")) {
            return "font/ttf";
        }
        return "text/javascript; charset=utf-8";
    }

    private static void json(OutputStream out, int code, Object v, Map<String, List<String>> extra) throws IOException {
        send(out, code, "application/json; charset=utf-8", Json.write(v).getBytes(StandardCharsets.UTF_8), extra, null);
    }

    private static void text(OutputStream out, int code, String s, Map<String, List<String>> extra) throws IOException {
        send(out, code, "text/plain; charset=utf-8", s.getBytes(StandardCharsets.UTF_8), extra, null);
    }

    private static void send(OutputStream out, int code, String contentType, byte[] body,
                             Map<String, List<String>> extra, String cacheControlOverride) throws IOException {
        byte[] b = body == null ? new byte[0] : body;
        StringBuilder sb = new StringBuilder(512);
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reasonPhrase(code)).append("\r\n");
        if (contentType != null) {
            sb.append("Content-Type: ").append(contentType).append("\r\n");
        }
        sb.append("Content-Length: ").append(b.length).append("\r\n");
        sb.append("Connection: close\r\n");
        sb.append("Content-Security-Policy: ").append(WebGuard.CSP).append("\r\n");
        sb.append("X-Frame-Options: DENY\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");
        sb.append("Cache-Control: ").append(cacheControlOverride != null ? cacheControlOverride : "no-store").append("\r\n");
        sb.append("Referrer-Policy: no-referrer\r\n");
        sb.append("Cross-Origin-Resource-Policy: same-origin\r\n");
        sb.append("Cross-Origin-Opener-Policy: same-origin\r\n");
        if (extra != null) {
            for (Map.Entry<String, List<String>> e : extra.entrySet()) {
                List<String> vals = e.getValue() == null ? new ArrayList<>() : e.getValue();
                for (String val : vals) {
                    sb.append(e.getKey()).append(": ").append(val).append("\r\n");
                }
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        if (b.length > 0) {
            out.write(b);
        }
    }
}
