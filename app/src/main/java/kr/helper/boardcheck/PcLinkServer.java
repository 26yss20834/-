package kr.helper.boardcheck;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kr.helper.boardcheck.DiagnosticModels.DiagnosticReport;

public final class PcLinkServer {

    public static final int HTTP_PORT = 8765;
    public static final int UDP_DISCOVERY_PORT = 8766;
    private static final String DISCOVER_REQUEST = "BOARDCHECK_DISCOVER";
    private static final int MAX_AUTH_FAILURES = 5;
    private static final long BLOCK_DURATION_MS = 60_000L;

    public interface Listener {
        void onShowBanner(String message);
        void onOpenSettings(String settingsAction);
        void onServerError(String errorMessage);
    }

    public static final class AuthRateLimiter {
        private static final class IpState {
            int failures;
            long blockedUntilMs;
        }

        private final ConcurrentHashMap<String, IpState> states = new ConcurrentHashMap<>();

        public synchronized boolean isBlocked(String ip, long nowMs) {
            IpState state = states.get(ip);
            if (state == null) return false;
            if (state.blockedUntilMs > nowMs) {
                return true;
            }
            if (state.blockedUntilMs > 0 && state.blockedUntilMs <= nowMs) {
                state.blockedUntilMs = 0L;
                state.failures = 0;
            }
            return false;
        }

        /**
         * Records a failed authentication attempt for an IP.
         * @return true if this failure triggered a 1-minute block (HTTP 429), false otherwise (HTTP 401).
         */
        public synchronized boolean recordFailure(String ip, long nowMs) {
            IpState state = states.get(ip);
            if (state == null) {
                state = new IpState();
                states.put(ip, state);
            }
            if (state.blockedUntilMs > nowMs) {
                return true;
            }
            state.failures++;
            if (state.failures >= MAX_AUTH_FAILURES) {
                state.blockedUntilMs = nowMs + BLOCK_DURATION_MS;
                state.failures = 0;
                return true;
            }
            return false;
        }

        public synchronized void recordSuccess(String ip) {
            states.remove(ip);
        }

        public synchronized void clear() {
            states.clear();
        }
    }

    private final Context appContext;
    private final Listener listener;
    private final SecureRandom secureRandom = new SecureRandom();
    private final AuthRateLimiter rateLimiter = new AuthRateLimiter();

    private volatile boolean running = false;
    private volatile boolean controlAllowed = false;
    private volatile String activeCode = null;

    private ServerSocket httpServerSocket;
    private DatagramSocket udpSocket;
    private WifiManager.MulticastLock multicastLock;
    private ExecutorService clientPool;
    private Thread httpAcceptThread;
    private Thread udpThread;

    public PcLinkServer(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    public synchronized String start() {
        if (running) {
            return activeCode;
        }
        String newCode = String.format(Locale.ROOT, "%06d", secureRandom.nextInt(1_000_000));
        activeCode = newCode;
        rateLimiter.clear();
        running = true;

        clientPool = Executors.newCachedThreadPool();

        try {
            httpServerSocket = new ServerSocket();
            httpServerSocket.setReuseAddress(true);
            httpServerSocket.bind(new InetSocketAddress(HTTP_PORT));
            httpServerSocket.setSoTimeout(1000);
        } catch (IOException e) {
            stop();
            if (listener != null) {
                listener.onServerError("HTTP 서버(포트 " + HTTP_PORT + ")를 열지 못했어요: " + e.getMessage());
            }
            return null;
        }

        acquireMulticastLock();
        startHttpThread();
        startUdpThread();
        return newCode;
    }

    public synchronized void stop() {
        running = false;
        activeCode = null;
        rateLimiter.clear();

        if (httpServerSocket != null) {
            try {
                httpServerSocket.close();
            } catch (IOException ignored) {}
            httpServerSocket = null;
        }
        if (udpSocket != null) {
            try {
                udpSocket.close();
            } catch (Exception ignored) {}
            udpSocket = null;
        }
        releaseMulticastLock();

        if (clientPool != null) {
            clientPool.shutdownNow();
            clientPool = null;
        }
        if (httpAcceptThread != null) {
            httpAcceptThread.interrupt();
            httpAcceptThread = null;
        }
        if (udpThread != null) {
            udpThread.interrupt();
            udpThread = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public String getActiveCode() {
        return activeCode;
    }

    public boolean isControlAllowed() {
        return controlAllowed;
    }

    public void setControlAllowed(boolean allowed) {
        this.controlAllowed = allowed;
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("BoardCheckDiscoveryLock");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {}
    }

    private void releaseMulticastLock() {
        if (multicastLock != null) {
            try {
                if (multicastLock.isHeld()) {
                    multicastLock.release();
                }
            } catch (Exception ignored) {}
            multicastLock = null;
        }
    }

    private void startHttpThread() {
        httpAcceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running && httpServerSocket != null && !httpServerSocket.isClosed()) {
                    try {
                        final Socket client = httpServerSocket.accept();
                        ExecutorService pool = clientPool;
                        if (pool != null && !pool.isShutdown()) {
                            pool.execute(new Runnable() {
                                @Override
                                public void run() {
                                    handleHttpClient(client);
                                }
                            });
                        } else {
                            try {
                                client.close();
                            } catch (IOException ignored) {}
                        }
                    } catch (SocketTimeoutException ignored) {
                        // Loop to check running flag
                    } catch (IOException e) {
                        if (running && listener != null) {
                            listener.onServerError("PC 연결 수신 중 오류가 발생했어요: " + e.getMessage());
                        }
                        break;
                    }
                }
            }
        }, "BoardCheck-HTTP-Accept");
        httpAcceptThread.start();
    }

    private void startUdpThread() {
        udpThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    udpSocket = new DatagramSocket(null);
                    udpSocket.setReuseAddress(true);
                    udpSocket.setBroadcast(true);
                    udpSocket.bind(new InetSocketAddress(UDP_DISCOVERY_PORT));
                    udpSocket.setSoTimeout(1000);
                } catch (Exception e) {
                    if (running && listener != null) {
                        listener.onServerError("UDP 찾기 포트(" + UDP_DISCOVERY_PORT + ")를 열지 못했어요: " + e.getMessage());
                    }
                    return;
                }

                byte[] buf = new byte[512];
                while (running && udpSocket != null && !udpSocket.isClosed()) {
                    try {
                        DatagramPacket packet = new DatagramPacket(buf, buf.length);
                        udpSocket.receive(packet);
                        String msg = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8).trim();
                        if (DISCOVER_REQUEST.equals(msg)) {
                            String safeName = BoardDiagnostics.getDeviceDisplayName()
                                    .replace('|', ' ')
                                    .replace('\n', ' ')
                                    .replace('\r', ' ');
                            String reply = "BOARDCHECK_HERE|" + safeName + "|" + HTTP_PORT;
                            byte[] replyBytes = reply.getBytes(StandardCharsets.UTF_8);
                            DatagramPacket response = new DatagramPacket(
                                    replyBytes,
                                    replyBytes.length,
                                    packet.getAddress(),
                                    packet.getPort());
                            udpSocket.send(response);
                        }
                    } catch (SocketTimeoutException ignored) {
                        // Loop to check running flag
                    } catch (Exception ignored) {
                        if (!running) break;
                    }
                }
            }
        }, "BoardCheck-UDP-Discovery");
        udpThread.start();
    }

    private void handleHttpClient(Socket socket) {
        try {
            socket.setSoTimeout(5000);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = socket.getOutputStream();

            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.trim().isEmpty()) {
                return;
            }
            // Drain headers up to empty line
            String headerLine;
            while ((headerLine = reader.readLine()) != null && !headerLine.isEmpty()) {
                // ignore headers
            }

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeJsonResponse(out, 400, "Bad Request",
                        JsonBuilder.errorJson("잘못된 HTTP 요청이에요."));
                return;
            }

            String method = parts[0].toUpperCase(Locale.ROOT);
            String rawTarget = parts[1];

            if (!"GET".equals(method)) {
                writeJsonResponse(out, 405, "Method Not Allowed",
                        JsonBuilder.errorJson("GET 요청만 지원해요."));
                return;
            }

            String path = rawTarget;
            String query = "";
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) {
                path = rawTarget.substring(0, qIdx);
                query = rawTarget.substring(qIdx + 1);
            }
            Map<String, String> params = parseQueryParams(query);

            InetAddress remoteAddr = socket.getInetAddress();
            String clientIp = remoteAddr != null ? remoteAddr.getHostAddress() : "unknown";

            if ("/hello".equals(path)) {
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.helloJson(BoardDiagnostics.getDeviceDisplayName(), HTTP_PORT));
                return;
            }

            if (!"/ping".equals(path) && !"/status".equals(path) && !"/action".equals(path)) {
                writeJsonResponse(out, 404, "Not Found",
                        JsonBuilder.errorJson("존재하지 않는 요청 경로예요."));
                return;
            }

            // Auth check + per-IP rate limiting
            long nowMs = System.currentTimeMillis();
            if (rateLimiter.isBlocked(clientIp, nowMs)) {
                writeJsonResponse(out, 429, "Too Many Requests",
                        JsonBuilder.errorJson("연결 코드를 5번 연속 틀려서 1분 동안 접속이 제한되었어요."));
                return;
            }

            String codeParam = params.get("code");
            String expectedCode = activeCode;
            if (expectedCode == null || codeParam == null || !constantTimeEquals(expectedCode, codeParam.trim())) {
                boolean blockedNow = rateLimiter.recordFailure(clientIp, nowMs);
                if (blockedNow) {
                    writeJsonResponse(out, 429, "Too Many Requests",
                            JsonBuilder.errorJson("연결 코드를 5번 연속 틀려서 1분 동안 접속이 차단되었어요."));
                } else {
                    writeJsonResponse(out, 401, "Unauthorized",
                            JsonBuilder.errorJson("연결 코드가 올바르지 않아요."));
                }
                return;
            }
            rateLimiter.recordSuccess(clientIp);

            if ("/ping".equals(path)) {
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.pingJson(
                                BoardDiagnostics.getDeviceDisplayName(),
                                System.currentTimeMillis(),
                                controlAllowed,
                                BoardDiagnostics.isDeviceAdminActive(appContext),
                                BoardDiagnostics.canWriteSystemSettings(appContext)));
                return;
            }

            if ("/status".equals(path)) {
                DiagnosticReport report = BoardDiagnostics.runAll(appContext);
                writeJsonResponse(out, 200, "OK", JsonBuilder.statusJson(report));
                return;
            }

            // /action
            if (!controlAllowed) {
                writeJsonResponse(out, 403, "Forbidden",
                        JsonBuilder.errorJson("칠판에서 허용 스위치를 켜 주세요."));
                return;
            }

            handleActionRequest(out, params);

        } catch (IOException ignored) {
            // Client disconnected or timed out
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {}
        }
    }

    private void handleActionRequest(OutputStream out, Map<String, String> params) throws IOException {
        String name = params.get("name");
        if (name == null || name.trim().isEmpty()) {
            writeJsonResponse(out, 400, "Bad Request",
                    JsonBuilder.errorJson("실행할 동작 이름(name)이 필요해요."));
            return;
        }
        String action = name.trim().toLowerCase(Locale.ROOT);
        switch (action) {
            case "beep": {
                boolean ok = BoardDiagnostics.playTestBeep();
                if (ok) {
                    writeJsonResponse(out, 200, "OK",
                            JsonBuilder.actionSuccessJson("beep", "칠판에서 소리 테스트음을 재생했어요."));
                } else {
                    writeJsonResponse(out, 500, "Internal Server Error",
                            JsonBuilder.errorJson("테스트음을 재생하지 못했어요."));
                }
                break;
            }
            case "unmute": {
                String result = BoardDiagnostics.unmuteAndEnsureVolume(appContext);
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("unmute", result));
                break;
            }
            case "volume": {
                String pctStr = params.get("percent");
                if (pctStr == null || pctStr.trim().isEmpty()) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("percent 파라미터(0~100)를 넣어 주세요."));
                    return;
                }
                int pct;
                try {
                    pct = Integer.parseInt(pctStr.trim());
                } catch (NumberFormatException e) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("percent는 0에서 100 사이의 숫자여야 해요."));
                    return;
                }
                if (pct < 0 || pct > 100) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("percent 범위는 0~100이에요."));
                    return;
                }
                String result = BoardDiagnostics.setVolumePercent(appContext, pct);
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("volume", result));
                break;
            }
            case "show": {
                String msg = params.get("msg");
                if (msg == null || msg.trim().isEmpty()) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("화면에 띄울 메시지(msg)를 넣어 주세요."));
                    return;
                }
                String cleanMsg = msg.trim();
                if (cleanMsg.length() > 200) {
                    cleanMsg = cleanMsg.substring(0, 200);
                }
                if (listener != null) {
                    listener.onShowBanner(cleanMsg);
                }
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("show", "칠판 화면 위쪽에 안내 배너를 띄웠어요."));
                break;
            }
            case "open_wifi": {
                if (listener != null) {
                    listener.onOpenSettings(Settings.ACTION_WIFI_SETTINGS);
                }
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("open_wifi", "칠판에서 Wi-Fi 설정 화면을 열었어요."));
                break;
            }
            case "open_sound": {
                if (listener != null) {
                    listener.onOpenSettings(Settings.ACTION_SOUND_SETTINGS);
                }
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("open_sound", "칠판에서 소리 설정 화면을 열었어요."));
                break;
            }
            case "open_display": {
                if (listener != null) {
                    listener.onOpenSettings(Settings.ACTION_DISPLAY_SETTINGS);
                }
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("open_display", "칠판에서 화면 설정 화면을 열었어요."));
                break;
            }
            case "brightness": {
                if (!BoardDiagnostics.canWriteSystemSettings(appContext)) {
                    writeJsonResponse(out, 403, "Forbidden",
                            JsonBuilder.errorJson("칠판에서 '시스템 설정 변경 권한(선택)'을 먼저 허용해 주세요."));
                    return;
                }
                String pctStr = params.get("percent");
                if (pctStr == null || pctStr.trim().isEmpty()) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("percent 파라미터(5~100)를 넣어 주세요."));
                    return;
                }
                int pct;
                try {
                    pct = Integer.parseInt(pctStr.trim());
                } catch (NumberFormatException e) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("percent는 5에서 100 사이의 숫자여야 해요."));
                    return;
                }
                if (pct < 5 || pct > 100) {
                    writeJsonResponse(out, 400, "Bad Request",
                            JsonBuilder.errorJson("안전한 화면 확인을 위해 percent 범위는 5~100이에요."));
                    return;
                }
                String result = BoardDiagnostics.setBrightnessPercent(appContext, pct);
                writeJsonResponse(out, 200, "OK",
                        JsonBuilder.actionSuccessJson("brightness", result));
                break;
            }
            case "lock": {
                if (!BoardDiagnostics.isDeviceAdminActive(appContext)) {
                    writeJsonResponse(out, 403, "Forbidden",
                            JsonBuilder.errorJson("칠판에서 '기기 관리자 권한(선택)'을 먼저 활성화해 주세요."));
                    return;
                }
                boolean locked = BoardDiagnostics.lockScreenWithAdmin(appContext);
                if (locked) {
                    writeJsonResponse(out, 200, "OK",
                            JsonBuilder.actionSuccessJson("lock", "기기 관리자 권한으로 칠판 화면을 잠갔어요."));
                } else {
                    writeJsonResponse(out, 500, "Internal Server Error",
                            JsonBuilder.errorJson("화면을 잠그지 못했어요."));
                }
                break;
            }
            default: {
                writeJsonResponse(out, 400, "Bad Request",
                        JsonBuilder.errorJson("허용되지 않은 동작이에요. 지정된 안전 동작만 실행할 수 있어요."));
                break;
            }
        }
    }

    public static Map<String, String> parseQueryParams(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) {
            return map;
        }
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                if (eq >= 0) {
                    String key = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String val = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    map.put(key, val);
                } else {
                    String key = URLDecoder.decode(pair, "UTF-8");
                    map.put(key, "");
                }
            } catch (Exception ignored) {}
        }
        return map;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= (a.charAt(i) ^ b.charAt(i));
        }
        return diff == 0;
    }

    private static void writeJsonResponse(OutputStream out, int code, String reason, String jsonBody) throws IOException {
        byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + bodyBytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Pragma: no-cache\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8));
        out.write(bodyBytes);
        out.flush();
    }
}
