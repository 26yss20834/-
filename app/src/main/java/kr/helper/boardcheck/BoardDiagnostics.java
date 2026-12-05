package kr.helper.boardcheck;

import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.InputDevice;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import kr.helper.boardcheck.DiagnosticModels.CauseCandidate;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticItem;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticReport;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticSection;
import kr.helper.boardcheck.DiagnosticModels.StatusLevel;

public final class BoardDiagnostics {

    private BoardDiagnostics() {}

    public static String getDeviceDisplayName() {
        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "Android";
        if (manufacturer.isEmpty()) {
            return model;
        }
        if (model.toLowerCase(Locale.ROOT).startsWith(manufacturer.toLowerCase(Locale.ROOT))) {
            return model;
        }
        return manufacturer + " " + model;
    }

    public static DiagnosticReport runAll(Context context) {
        Context appContext = context.getApplicationContext();
        long nowMs = System.currentTimeMillis();
        String deviceName = getDeviceDisplayName();

        List<DiagnosticSection> sections = new ArrayList<>();
        List<CauseCandidate> candidates = new ArrayList<>();
        Set<String> cannotVerify = new LinkedHashSet<>();
        Set<String> nextChecks = new LinkedHashSet<>();
        List<String> problemKeys = new ArrayList<>();

        sections.add(runSafeSection("sound", "소리", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkSound(appContext, candidates, cannotVerify, nextChecks, problemKeys);
            }
        }));
        sections.add(runSafeSection("display", "화면", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkDisplay(appContext, candidates, cannotVerify, nextChecks, problemKeys);
            }
        }));
        sections.add(runSafeSection("network", "네트워크", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkNetwork(appContext, candidates, cannotVerify, nextChecks, problemKeys);
            }
        }));
        sections.add(runSafeSection("input_usb", "터치·USB 장치", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkInputAndUsb(appContext, candidates, cannotVerify, nextChecks, problemKeys);
            }
        }));
        sections.add(runSafeSection("memory_storage", "메모리·저장공간", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkMemoryAndStorage(appContext, candidates, nextChecks, problemKeys);
            }
        }));
        sections.add(runSafeSection("system", "시스템", new SectionTask() {
            @Override
            public DiagnosticSection run() {
                return checkSystem(appContext, candidates, nextChecks, problemKeys);
            }
        }));

        // Sort cause candidates by likelihood: 높음 -> 중간 -> 낮음
        Collections.sort(candidates, new Comparator<CauseCandidate>() {
            @Override
            public int compare(CauseCandidate a, CauseCandidate b) {
                return Integer.compare(rank(a.likelihood), rank(b.likelihood));
            }

            private int rank(String likelihood) {
                if ("높음".equals(likelihood)) return 0;
                if ("중간".equals(likelihood)) return 1;
                return 2;
            }
        });

        if (nextChecks.isEmpty()) {
            nextChecks.add("칠판 자체의 주요 항목이 정상 범위로 보여요. 문제가 이어지면 '확인 불가' 항목(외부 케이블·입력 소스·PC 설정)을 차례로 살펴보세요.");
        }

        return new DiagnosticReport(
                deviceName,
                nowMs,
                sections,
                candidates,
                new ArrayList<>(cannotVerify),
                new ArrayList<>(nextChecks),
                problemKeys
        );
    }

    private interface SectionTask {
        DiagnosticSection run();
    }

    private static DiagnosticSection runSafeSection(String id, String title, SectionTask task) {
        try {
            return task.run();
        } catch (Throwable t) {
            List<DiagnosticItem> errItems = new ArrayList<>();
            errItems.add(new DiagnosticItem(
                    StatusLevel.INFO,
                    title + " 항목을 읽는 중 기기 제한이 발생했어요.",
                    t.getClass().getSimpleName() + (t.getMessage() != null ? ": " + t.getMessage() : ""),
                    "이 기기 환경에서는 해당 정보를 조회하지 못했을 수 있어요.",
                    ""));
            return new DiagnosticSection(id, title, errItems);
        }
    }

    private static DiagnosticSection checkSound(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> cannotVerify,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);

        if (am == null) {
            items.add(new DiagnosticItem(
                    StatusLevel.PROBLEM,
                    "오디오 서비스를 불러오지 못했어요.",
                    "AudioManager가 null로 반환되었어요.",
                    "시스템 오디오 서비스에 일시적인 오류가 있을 수 있어요.",
                    "sound_service_unavailable"));
            problemKeys.add("sound_service_unavailable");
            candidates.add(new CauseCandidate(
                    "안드로이드 오디오 서비스 비정상",
                    "높음",
                    "AudioManager를 가져오지 못했어요."));
        } else {
            int curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int percent = maxVol > 0 ? Math.round(curVol * 100f / maxVol) : 0;

            boolean muted = false;
            boolean muteChecked = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
                muteChecked = true;
            }

            String fact = "미디어(STREAM_MUSIC) 볼륨 " + curVol + "/" + maxVol + " (" + percent + "%)"
                    + (muteChecked ? ", 음소거: " + (muted ? "켜짐" : "꺼짐") : ", 음소거 여부: API 23 미만이라 직접 조회 불가");

            if (muted) {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "미디어 음소거가 켜져 있어요.",
                        fact,
                        "소리가 나지 않는 직접 원인일 가능성이 높아요.",
                        "sound_muted"));
                problemKeys.add("sound_muted");
                candidates.add(new CauseCandidate(
                        "칠판 미디어 음소거 켜짐",
                        "높음",
                        "STREAM_MUSIC 음소거 상태가 켜짐으로 확인되었어요."));
                nextChecks.add("'소리 테스트음'을 누르기 전에 음소거를 해제하거나 PC에서 음소거 해제를 요청해 보세요.");
            } else if (curVol == 0) {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "미디어 볼륨이 0이에요.",
                        fact,
                        "음소거는 아니지만 볼륨이 0이라 소리가 나지 않을 가능성이 있어요.",
                        "sound_volume_zero"));
                problemKeys.add("sound_volume_zero");
                candidates.add(new CauseCandidate(
                        "칠판 미디어 볼륨이 0으로 설정됨",
                        "높음",
                        "STREAM_MUSIC 현재 볼륨이 0/" + maxVol + "이에요."));
                nextChecks.add("칠판 측면/리모컨 볼륨 버튼을 올리거나 '소리 설정 열기'에서 미디어 볼륨을 높여 보세요.");
            } else if (percent <= 10) {
                items.add(new DiagnosticItem(
                        StatusLevel.CHECK,
                        "미디어 볼륨이 매우 낮아요 (" + percent + "%).",
                        fact,
                        "소리가 너무 작아서 안 들리는 것처럼 느껴질 수 있어요.",
                        "sound_volume_low"));
                problemKeys.add("sound_volume_low");
                candidates.add(new CauseCandidate(
                        "칠판 미디어 볼륨이 너무 낮음",
                        "중간",
                        "미디어 볼륨이 " + percent + "%(10% 이하)로 설정되어 있어요."));
                nextChecks.add("미디어 볼륨을 40% 이상으로 올린 뒤 '소리 테스트음' 버튼으로 소리가 들리는지 확인해 보세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.NORMAL,
                        "미디어 볼륨과 음소거 상태가 정상이에요 (" + percent + "%).",
                        fact,
                        "",
                        ""));
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioDeviceInfo[] outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                int count = outputs != null ? outputs.length : 0;
                List<String> deviceLabels = new ArrayList<>();
                boolean hasExternalAudio = false;
                if (outputs != null) {
                    for (AudioDeviceInfo info : outputs) {
                        String typeName = describeAudioDeviceType(info.getType());
                        CharSequence pName = info.getProductName();
                        String label = (pName != null && pName.length() > 0 && !pName.toString().equalsIgnoreCase(Build.MODEL))
                                ? typeName + "(" + pName + ")"
                                : typeName;
                        deviceLabels.add(label);
                        int t = info.getType();
                        if (t == AudioDeviceInfo.TYPE_HDMI
                                || t == AudioDeviceInfo.TYPE_HDMI_ARC
                                || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                                || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                                || t == AudioDeviceInfo.TYPE_USB_DEVICE
                                || t == AudioDeviceInfo.TYPE_USB_HEADSET
                                || t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                                || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                            hasExternalAudio = true;
                        }
                    }
                }
                if (count == 0) {
                    items.add(new DiagnosticItem(
                            StatusLevel.PROBLEM,
                            "인식된 소리 출력 장치가 0개예요.",
                            "AudioManager 출력 장치(GET_DEVICES_OUTPUTS) 개수가 0개예요.",
                            "출력 장치가 잡히지 않아 소리가 재생되지 않을 가능성이 있어요.",
                            "sound_no_output_device"));
                    problemKeys.add("sound_no_output_device");
                    candidates.add(new CauseCandidate(
                            "소리 출력 장치 미인식",
                            "높음",
                            "시스템에 등록된 오디오 출력 장치가 0개예요."));
                    nextChecks.add("외부 스피커·HDMI·USB 오디오 케이블 연결을 확인하고 필요하면 칠판을 재부팅해 보세요.");
                } else {
                    String listText = joinStrings(deviceLabels, ", ");
                    items.add(new DiagnosticItem(
                            StatusLevel.NORMAL,
                            "소리 출력 장치가 " + count + "개 인식되어 있어요.",
                            "감지된 출력 장치(" + count + "개): " + listText,
                            hasExternalAudio
                                    ? "HDMI·블루투스·유선/USB 등 외부 출력 장치가 잡혀 있어서 내장 스피커가 아닌 쪽으로 소리가 나갈 수도 있어요."
                                    : "",
                            ""));
                    if (hasExternalAudio) {
                        candidates.add(new CauseCandidate(
                                "외부 오디오 장치(HDMI/블루투스/USB 등)로 소리 출력 전환 가능성",
                                "낮음",
                                "출력 장치 목록에 외부 장치(" + listText + ")가 함께 감지되었어요."));
                    }
                }
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.INFO,
                        "안드로이드 5.x(API " + Build.VERSION.SDK_INT + ")에서는 출력 장치 목록을 읽을 수 없어요.",
                        "안드로이드 API 23 이상부터 AudioManager.getDevices()를 지원해요.",
                        "",
                        ""));
                cannotVerify.add("안드로이드 6.0 미만 기기라 소리 출력 장치(스피커/HDMI/블루투스) 목록을 확인할 수 없어요.");
            }
        }

        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "실제 소리 출력은 '소리 테스트음' 버튼으로 귀로 확인해 주세요.",
                "앱은 시스템 볼륨·장치 목록만 읽을 수 있고, 스피커에서 실제로 소리가 들리는지는 사람이 들어야 해요.",
                "",
                ""));

        cannotVerify.add("칠판 내장/외부 스피커의 물리적 고장, 전원 꺼짐, 오디오 케이블 단선 여부 및 교실 PC 쪽 음소거 상태");
        nextChecks.add("'소리 테스트음' 버튼을 눌러 칠판에서 삐 소리가 실제로 들리는지 확인해 보세요.");

        return new DiagnosticSection("sound", "소리", items);
    }

    private static DiagnosticSection checkDisplay(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> cannotVerify,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();

        DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        if (dm != null) {
            Display[] displays = dm.getDisplays();
            int count = displays != null ? displays.length : 0;
            Display primary = dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (primary != null) {
                DisplayMetrics metrics = new DisplayMetrics();
                primary.getRealMetrics(metrics);
                float refreshRate = primary.getRefreshRate();
                items.add(new DiagnosticItem(
                        StatusLevel.INFO,
                        String.format(Locale.KOREA, "기본 화면 해상도 %dx%d, %ddpi, %.1fHz",
                                metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, refreshRate),
                        String.format(Locale.KOREA, "실제 픽셀 %dx%d, 밀도 %ddpi, 주사율 %.2fHz",
                                metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, refreshRate),
                        "",
                        ""));
            }

            List<String> displayNames = new ArrayList<>();
            if (displays != null) {
                for (Display d : displays) {
                    displayNames.add("#" + d.getDisplayId() + " " + d.getName());
                }
            }
            items.add(new DiagnosticItem(
                    StatusLevel.INFO,
                    "인식된 디스플레이가 " + count + "개예요.",
                    "디스플레이 목록(" + count + "개): " + (displayNames.isEmpty() ? "없음" : joinStrings(displayNames, ", "))
                            + " (외부 출력이나 무선 디스플레이가 잡히면 2개 이상으로 보일 수 있어요)",
                    count >= 2 ? "외부 모니터·프로젝터·가상 화면이 연결되어 화면이 복제 또는 확장 중일 수 있어요." : "",
                    ""));
        }

        ContentResolver resolver = context.getContentResolver();
        int brightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1);
        int brightnessMode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1);
        String modeLabel = brightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC ? "자동 밝기"
                : (brightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL ? "수동 밝기" : "알 수 없음");

        if (brightness >= 0) {
            int pct = Math.round(brightness * 100f / 255f);
            String fact = "화면 밝기 값 " + brightness + "/255 (" + pct + "%), 모드: " + modeLabel;
            if (pct <= 8) {
                items.add(new DiagnosticItem(
                        StatusLevel.CHECK,
                        "화면 밝기가 매우 낮아요 (" + pct + "%).",
                        fact,
                        "밝기가 8% 이하로 내려가 있어 화면이 거의 검게 보이거나 어둡게 느껴질 수 있어요.",
                        "display_brightness_low"));
                problemKeys.add("display_brightness_low");
                candidates.add(new CauseCandidate(
                        "칠판 화면 밝기가 매우 낮게 설정됨",
                        "중간",
                        "시스템 밝기 값이 " + brightness + "/255 (" + pct + "%)로 8% 이하예요."));
                nextChecks.add("'화면 설정 열기'를 눌러 밝기를 50% 이상으로 올려 보세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.NORMAL,
                        "화면 밝기가 적정 수준이에요 (" + pct + "%).",
                        fact,
                        "",
                        ""));
            }
        } else {
            items.add(new DiagnosticItem(
                    StatusLevel.INFO,
                    "화면 밝기 설정 값을 읽지 못했어요.",
                    "SCREEN_BRIGHTNESS 조회 결과가 -1이에요.",
                    "",
                    ""));
        }

        int timeoutMs = Settings.System.getInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT, -1);
        String timeoutDesc = formatTimeout(timeoutMs);
        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "화면 꺼짐 시간 설정: " + timeoutDesc,
                "SCREEN_OFF_TIMEOUT = " + timeoutMs + "ms",
                "",
                ""));

        cannotVerify.add("칠판이 PC 화면을 어떤 입력 소스(HDMI1, HDMI2, OPS, USB-C 등)로 받고 있는지");
        cannotVerify.add("칠판 패널·백라이트의 물리적 고장이나 HDMI 케이블 접촉 불량 여부");
        nextChecks.add("PC 화면이 안 나온다면 칠판 리모컨/하단 버튼에서 입력 소스(HDMI1/HDMI2/OPS 등)와 케이블 연결을 확인해 보세요.");

        return new DiagnosticSection("display", "화면", items);
    }

    private static DiagnosticSection checkNetwork(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> cannotVerify,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();

        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);

        boolean wifiEnabled = wm != null && wm.isWifiEnabled();
        boolean connected = false;
        boolean viaWifi = false;
        boolean viaEthernet = false;
        String transportLabel = "없음";

        if (cm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                if (caps != null) {
                    connected = true;
                    List<String> transports = new ArrayList<>();
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        viaWifi = true;
                        transports.add("Wi-Fi");
                    }
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        viaEthernet = true;
                        transports.add("유선랜(Ethernet)");
                    }
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        transports.add("모바일 데이터");
                    }
                    if (transports.isEmpty()) {
                        transports.add("기타 네트워크");
                    }
                    transportLabel = joinStrings(transports, ", ");
                }
            } else {
                @SuppressWarnings("deprecation")
                NetworkInfo info = cm.getActiveNetworkInfo();
                if (info != null && info.isConnected()) {
                    connected = true;
                    viaWifi = info.getType() == ConnectivityManager.TYPE_WIFI;
                    viaEthernet = info.getType() == ConnectivityManager.TYPE_ETHERNET;
                    transportLabel = info.getTypeName();
                }
            }
        }

        if (!connected) {
            String fact = "활성 네트워크 연결 없음, Wi-Fi 전원: " + (wifiEnabled ? "켜짐" : "꺼짐");
            if (!wifiEnabled) {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "네트워크에 연결되어 있지 않고 Wi-Fi가 꺼져 있어요.",
                        fact,
                        "Wi-Fi가 꺼져 있고 유선랜도 연결되지 않아 인터넷 및 PC 연동이 안 될 가능성이 높아요.",
                        "network_wifi_off"));
                problemKeys.add("network_wifi_off");
                candidates.add(new CauseCandidate(
                        "칠판 Wi-Fi 꺼짐(미연결)",
                        "높음",
                        "WifiManager.isWifiEnabled()=false이며 유선랜 등 다른 활성 네트워크도 없어요."));
                nextChecks.add("'Wi-Fi 설정 열기'에서 Wi-Fi를 켜고 학교 와이파이(또는 유선랜)에 연결해 주세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "Wi-Fi는 켜져 있지만 네트워크 접속에 실패했어요.",
                        fact,
                        "와이파이 비밀번호 오류, 공유기 신호 범위 이탈, IP 할당(DHCP) 실패 등으로 접속이 안 되었을 가능성이 있어요.",
                        "network_connect_failed"));
                problemKeys.add("network_connect_failed");
                candidates.add(new CauseCandidate(
                        "Wi-Fi 접속 실패 또는 유선랜 미연결",
                        "높음",
                        "Wi-Fi는 켜져 있으나(isWifiEnabled=true) 활성 네트워크 연결이 없어요."));
                nextChecks.add("'Wi-Fi 설정 열기'에서 학교 와이파이 이름과 '연결됨' 표시를 확인하고, 안 되면 재연결해 보세요.");
            }
        } else {
            items.add(new DiagnosticItem(
                    StatusLevel.NORMAL,
                    "네트워크에 연결되어 있어요 (" + transportLabel + ").",
                    "활성 네트워크 방식: " + transportLabel + ", Wi-Fi 전원: " + (wifiEnabled ? "켜짐" : "꺼짐"),
                    "",
                    ""));

            // Real internet reachability test with bounded timeouts (DNS + TCP 1.1.1.1:443 + TCP 8.8.8.8:53)
            ExecutorService netPool = Executors.newFixedThreadPool(3);
            boolean dnsOk = false;
            String dnsDetail;
            SocketResult cfResult;
            SocketResult googleDnsResult;
            try {
                Future<DnsResult> dnsFuture = netPool.submit(new Callable<DnsResult>() {
                    @Override
                    public DnsResult call() {
                        long dnsStart = SystemClock.elapsedRealtime();
                        try {
                            InetAddress[] addrs = InetAddress.getAllByName("www.google.com");
                            long elapsed = SystemClock.elapsedRealtime() - dnsStart;
                            boolean ok = addrs != null && addrs.length > 0;
                            String detail = ok
                                    ? "www.google.com DNS 조회 성공 (" + elapsed + "ms, " + addrs[0].getHostAddress() + ")"
                                    : "www.google.com DNS 응답이 비어 있어요";
                            return new DnsResult(ok, detail);
                        } catch (Throwable e) {
                            long elapsed = SystemClock.elapsedRealtime() - dnsStart;
                            return new DnsResult(false,
                                    "www.google.com DNS 조회 실패 (" + elapsed + "ms, " + e.getClass().getSimpleName() + ")");
                        }
                    }
                });
                Future<SocketResult> cfFuture = netPool.submit(new Callable<SocketResult>() {
                    @Override
                    public SocketResult call() {
                        return tryTcpConnect("1.1.1.1", 443, 1800);
                    }
                });
                Future<SocketResult> gDnsFuture = netPool.submit(new Callable<SocketResult>() {
                    @Override
                    public SocketResult call() {
                        return tryTcpConnect("8.8.8.8", 53, 1800);
                    }
                });

                try {
                    DnsResult dr = dnsFuture.get(2200, TimeUnit.MILLISECONDS);
                    dnsOk = dr.ok;
                    dnsDetail = dr.detail;
                } catch (Throwable e) {
                    dnsOk = false;
                    dnsDetail = "www.google.com DNS 조회 시간 초과 (2200ms)";
                }
                try {
                    cfResult = cfFuture.get(2200, TimeUnit.MILLISECONDS);
                } catch (Throwable e) {
                    cfResult = new SocketResult(false, "시간 초과 (2200ms)");
                }
                try {
                    googleDnsResult = gDnsFuture.get(2200, TimeUnit.MILLISECONDS);
                } catch (Throwable e) {
                    googleDnsResult = new SocketResult(false, "시간 초과 (2200ms)");
                }
            } finally {
                netPool.shutdownNow();
            }

            String internetFact = dnsDetail + " / 1.1.1.1:443 " + cfResult.detail + " / 8.8.8.8:53 " + googleDnsResult.detail;

            if (dnsOk && (cfResult.ok || googleDnsResult.ok)) {
                items.add(new DiagnosticItem(
                        StatusLevel.NORMAL,
                        "실제 외부 인터넷 통신이 정상이에요.",
                        internetFact,
                        "",
                        ""));
            } else if (!dnsOk && !cfResult.ok && !googleDnsResult.ok) {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "네트워크는 연결됐지만 실제 인터넷이 안 돼요.",
                        internetFact,
                        "공유기/AP까지는 붙었지만 외부 인터넷 회선 단절, 로그인(캡티브 포털) 필요, 또는 방화벽 차단일 가능성이 있어요.",
                        "network_no_internet"));
                problemKeys.add("network_no_internet");
                candidates.add(new CauseCandidate(
                        "내부 네트워크만 연결되고 외부 인터넷 차단/단절",
                        "높음",
                        "DNS(www.google.com)와 1.1.1.1:443, 8.8.8.8:53 연결이 모두 실패했어요."));
                nextChecks.add("교실 공유기/인터넷 선 상태를 확인하거나 브라우저에서 학교 와이파이 인증 화면이 뜨는지 확인해 보세요.");
            } else if (!dnsOk) {
                items.add(new DiagnosticItem(
                        StatusLevel.PROBLEM,
                        "외부 IP 연결은 되지만 DNS 주소 변환이 실패해요.",
                        internetFact,
                        "DNS 서버 설정 문제로 일반 웹사이트(도메인 주소)가 열리지 않을 가능성이 있어요.",
                        "network_dns_failed"));
                problemKeys.add("network_dns_failed");
                candidates.add(new CauseCandidate(
                        "DNS 이름 해석 실패",
                        "높음",
                        "외부 IP 소켓 연결은 되지만 www.google.com DNS 조회가 실패했어요."));
                nextChecks.add("Wi-Fi를 껐다 켜거나 '날짜·시간' 및 학교 네트워크 DNS 설정을 확인해 보세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.CHECK,
                        "DNS는 되지만 일부 외부 서버 연결이 제한되어 있어요.",
                        internetFact,
                        "학교 방화벽·보안 장비에서 특정 포트(443/53) 직접 접속을 막고 있거나 회선이 불안정할 수 있어요.",
                        "network_partial_internet"));
                problemKeys.add("network_partial_internet");
                candidates.add(new CauseCandidate(
                        "학교 방화벽 제한 또는 회선 불안정",
                        "중간",
                        "DNS 조회는 되었으나 1.1.1.1:443과 8.8.8.8:53 TCP 연결이 모두 실패했어요."));
            }
        }

        // Wi-Fi RSSI check
        if (wm != null && wifiEnabled && (viaWifi || connected)) {
            int rssi = getWifiRssi(cm, wm);
            if (rssi >= -126 && rssi < 0) {
                String rssiFact = "Wi-Fi 신호 세기(RSSI): " + rssi + " dBm";
                if (rssi < -75) {
                    items.add(new DiagnosticItem(
                            StatusLevel.CHECK,
                            "Wi-Fi 신호가 약해요 (" + rssi + " dBm).",
                            rssiFact,
                            "-75 dBm보다 약해 인터넷 속도가 느리거나 PC 연동이 자주 끊길 수 있어요.",
                            "network_weak_wifi"));
                    problemKeys.add("network_weak_wifi");
                    candidates.add(new CauseCandidate(
                            "교실 Wi-Fi 수신 신호 약함",
                            "중간",
                            "측정된 Wi-Fi RSSI가 " + rssi + " dBm (-75 dBm 미만)이에요."));
                    nextChecks.add("칠판 안테나 상태나 공유기와의 거리를 확인하고, 가능하면 유선랜(LAN) 연결을 고려해 보세요.");
                } else {
                    items.add(new DiagnosticItem(
                            StatusLevel.NORMAL,
                            "Wi-Fi 신호 세기가 양호해요 (" + rssi + " dBm).",
                            rssiFact,
                            "",
                            ""));
                }
            }
        }

        // IPv4 addresses
        List<String> ipv4s = getLocalIpv4WithInterfaces();
        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "기기 IPv4 주소 " + ipv4s.size() + "개 확인",
                ipv4s.isEmpty() ? "할당된 비-루프백 IPv4 주소가 없어요." : joinStrings(ipv4s, ", "),
                "",
                ""));

        cannotVerify.add("교실 공유기·학내망 내부 라우터 설정, 교실 PC의 방화벽 차단 여부");

        return new DiagnosticSection("network", "네트워크", items);
    }

    private static DiagnosticSection checkInputAndUsb(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> cannotVerify,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();

        int[] ids = InputDevice.getDeviceIds();
        List<String> touchDevices = new ArrayList<>();
        List<String> mouseDevices = new ArrayList<>();
        List<String> keyboardDevices = new ArrayList<>();

        if (ids != null) {
            for (int id : ids) {
                InputDevice dev = InputDevice.getDevice(id);
                if (dev == null) continue;
                int sources = dev.getSources();
                String name = dev.getName() != null ? dev.getName() : ("장치#" + id);
                if ((sources & InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                    touchDevices.add(name);
                }
                if ((sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                        || (sources & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD) {
                    mouseDevices.add(name);
                }
                if ((sources & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
                        && dev.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                    keyboardDevices.add(name);
                }
            }
        }

        String inputFact = "터치스크린 " + touchDevices.size() + "개"
                + (touchDevices.isEmpty() ? "" : "(" + joinStrings(touchDevices, ", ") + ")")
                + ", 마우스/터치패드 " + mouseDevices.size() + "개"
                + ", 키보드 " + keyboardDevices.size() + "개";

        if (touchDevices.isEmpty()) {
            items.add(new DiagnosticItem(
                    StatusLevel.CHECK,
                    "터치스크린 입력 장치가 0개예요 (터치 없는 모델일 수도 있어요).",
                    inputFact,
                    "전자칠판 터치 기능이 없거나, 터치 USB 케이블이 안드로이드 보드가 아닌 PC 쪽에만 연결되었거나, 터치 장치 인식 오류일 수 있어요.",
                    "input_no_touch"));
            problemKeys.add("input_no_touch");
            candidates.add(new CauseCandidate(
                    "터치스크린 미인식 또는 터치 미지원 모델",
                    "낮음",
                    "InputDevice 목록에서 SOURCE_TOUCHSCREEN 장치가 0개로 조회되었어요."));
            nextChecks.add("터치 모델인데 터치가 안 되면 칠판 뒤쪽 터치 USB 케이블 연결 위치와 칠판 재부팅을 확인해 보세요.");
        } else {
            items.add(new DiagnosticItem(
                    StatusLevel.NORMAL,
                    "터치스크린(" + touchDevices.size() + "개) 및 입력 장치가 인식되어 있어요.",
                    inputFact,
                    "",
                    ""));
        }

        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager != null) {
            Map<String, UsbDevice> map = usbManager.getDeviceList();
            List<String> usbList = new ArrayList<>();
            if (map != null) {
                for (UsbDevice dev : map.values()) {
                    String prod = null;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        prod = dev.getProductName();
                    }
                    if (prod == null || prod.trim().isEmpty()) {
                        prod = dev.getDeviceName();
                    }
                    usbList.add(String.format(Locale.ROOT, "%s (%04X:%04X)",
                            prod, dev.getVendorId(), dev.getProductId()));
                }
            }
            items.add(new DiagnosticItem(
                    StatusLevel.INFO,
                    "연결된 USB 장치가 " + usbList.size() + "개예요.",
                    usbList.isEmpty() ? "연결된 USB 장치 없음" : joinStrings(usbList, ", "),
                    "",
                    ""));
        }

        cannotVerify.add("손가락 터치가 실제 화면 위치에 맞게 반응하는지 여부 및 PC-칠판 간 터치 USB 케이블 연결 방향");

        return new DiagnosticSection("input_usb", "터치·USB 장치", items);
    }

    private static DiagnosticSection checkMemoryAndStorage(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();

        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long totalMb = mi.totalMem / (1024L * 1024L);
            long availMb = mi.availMem / (1024L * 1024L);
            double usedPct = mi.totalMem > 0
                    ? ((mi.totalMem - mi.availMem) * 100.0 / mi.totalMem)
                    : 0.0;

            String memFact = String.format(Locale.KOREA,
                    "전체 %dMB / 여유 %dMB (사용률 %.1f%%), lowMemory=%s",
                    totalMb, availMb, usedPct, mi.lowMemory ? "true" : "false");

            if (usedPct >= 92.0 || mi.lowMemory) {
                items.add(new DiagnosticItem(
                        StatusLevel.CHECK,
                        String.format(Locale.KOREA, "메모리 사용량이 높아요 (%.1f%%).", usedPct),
                        memFact,
                        "실행 중인 앱이 많아 칠판이 버벅거리거나 앱이 갑자기 꺼질 수 있어요.",
                        "memory_low"));
                problemKeys.add("memory_low");
                candidates.add(new CauseCandidate(
                        "안드로이드 메모리(RAM) 부족",
                        "중간",
                        String.format(Locale.KOREA, "RAM 사용률이 %.1f%%이고 lowMemory=%s예요.", usedPct, mi.lowMemory)));
                nextChecks.add("안 쓰는 앱을 모두 닫거나 칠판을 한 번 재부팅해 메모리를 비워 보세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.NORMAL,
                        String.format(Locale.KOREA, "메모리 여유가 충분해요 (사용률 %.1f%%).", usedPct),
                        memFact,
                        "",
                        ""));
            }
        }

        try {
            StatFs statFs = new StatFs(Environment.getDataDirectory().getPath());
            long totalBytes = statFs.getTotalBytes();
            long availBytes = statFs.getAvailableBytes();
            double totalGb = totalBytes / (1024.0 * 1024.0 * 1024.0);
            double availGb = availBytes / (1024.0 * 1024.0 * 1024.0);
            double freePct = totalBytes > 0 ? (availBytes * 100.0 / totalBytes) : 0.0;

            String storageFact = String.format(Locale.KOREA,
                    "내부 저장공간 전체 %.2fGB / 여유 %.2fGB (여유 %.1f%%)",
                    totalGb, availGb, freePct);

            if (freePct < 10.0 || availBytes < 1024L * 1024L * 1024L) {
                items.add(new DiagnosticItem(
                        StatusLevel.CHECK,
                        String.format(Locale.KOREA, "내부 저장공간 여유가 부족해요 (%.2fGB, %.1f%%).", availGb, freePct),
                        storageFact,
                        "저장공간이 10% 미만이거나 1GB 미만이면 앱 실행 오류나 업데이트 실패가 날 수 있어요.",
                        "storage_low"));
                problemKeys.add("storage_low");
                candidates.add(new CauseCandidate(
                        "칠판 내부 저장공간 부족",
                        "중간",
                        String.format(Locale.KOREA, "여유 공간이 %.2fGB (%.1f%%)로 기준치 미만이에요.", availGb, freePct)));
                nextChecks.add("칠판에 쌓인 불필요한 다운로드 파일이나 안 쓰는 앱 캐시를 정리해 보세요.");
            } else {
                items.add(new DiagnosticItem(
                        StatusLevel.NORMAL,
                        String.format(Locale.KOREA, "저장공간 여유가 충분해요 (%.2fGB 남음).", availGb),
                        storageFact,
                        "",
                        ""));
            }
        } catch (Exception e) {
            items.add(new DiagnosticItem(
                    StatusLevel.INFO,
                    "저장공간 정보를 읽지 못했어요.",
                    e.getClass().getSimpleName() + ": " + e.getMessage(),
                    "",
                    ""));
        }

        return new DiagnosticSection("memory_storage", "메모리·저장공간", items);
    }

    private static DiagnosticSection checkSystem(
            Context context,
            List<CauseCandidate> candidates,
            Set<String> nextChecks,
            List<String> problemKeys) {
        List<DiagnosticItem> items = new ArrayList<>();

        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "기기 정보: " + getDeviceDisplayName() + " (Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT + ")",
                "제조사: " + Build.MANUFACTURER + ", 모델: " + Build.MODEL + ", 안드로이드: " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")",
                "",
                ""));

        long uptimeMs = SystemClock.elapsedRealtime();
        long days = uptimeMs / (24L * 60 * 60 * 1000);
        long hours = (uptimeMs / (60L * 60 * 1000)) % 24;
        long mins = (uptimeMs / (60L * 1000)) % 60;
        String uptimeFact = "마지막 부팅 후 경과 시간: " + days + "일 " + hours + "시간 " + mins + "분";
        if (days >= 14) {
            items.add(new DiagnosticItem(
                    StatusLevel.CHECK,
                    "칠판을 재부팅한 지 " + days + "일 지났어요 (재부팅 권장).",
                    uptimeFact,
                    "14일 이상 계속 켜져 있어 일시적인 시스템·네트워크·오디오 오류가 쌓여 있을 수 있어요.",
                    "system_long_uptime"));
            problemKeys.add("system_long_uptime");
            candidates.add(new CauseCandidate(
                    "장기간 미재부팅으로 인한 일시적 시스템 오류 누적 가능성",
                    "낮음",
                    "부팅 후 경과 시간이 " + days + "일(14일 이상)이에요."));
            nextChecks.add("수업 전후에 칠판 전원을 완전히 껐다가 다시 켜서(재부팅) 상태가 나아지는지 확인해 보세요.");
        } else {
            items.add(new DiagnosticItem(
                    StatusLevel.NORMAL,
                    "부팅 후 경과 시간이 양호해요 (" + days + "일 " + hours + "시간).",
                    uptimeFact,
                    "",
                    ""));
        }

        ContentResolver resolver = context.getContentResolver();
        int autoTime = Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME, -1);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA);
        String timeFact = "현재 기기 시각: " + sdf.format(new Date()) + ", 자동 날짜·시간 설정: "
                + (autoTime == 1 ? "켜짐" : (autoTime == 0 ? "꺼짐" : "알 수 없음"));

        if (autoTime == 0) {
            items.add(new DiagnosticItem(
                    StatusLevel.CHECK,
                    "자동 날짜·시간 설정이 꺼져 있어요.",
                    timeFact,
                    "날짜나 시각이 실제와 다르면 보안 인증서 오류로 HTTPS 웹페이지 접속이 실패할 수 있어요.",
                    "system_auto_time_off"));
            problemKeys.add("system_auto_time_off");
            candidates.add(new CauseCandidate(
                    "날짜·시간 어긋남으로 인한 HTTPS 접속 실패 가능성",
                    "중간",
                    "Settings.Global.AUTO_TIME이 꺼짐(0)으로 설정되어 있어요."));
            nextChecks.add("'날짜·시간 설정 열기'를 눌러 '자동 날짜 및 시간'을 켜고 현재 시각이 맞는지 확인해 보세요.");
        } else {
            items.add(new DiagnosticItem(
                    StatusLevel.NORMAL,
                    "자동 날짜·시간 설정이 켜져 있어요.",
                    timeFact,
                    "",
                    ""));
        }

        int devEnabled = Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
        int adbEnabled = Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0);
        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "개발자 옵션: " + (devEnabled == 1 ? "켜짐" : "꺼짐") + " / USB 디버깅: " + (adbEnabled == 1 ? "켜짐" : "꺼짐"),
                "DEVELOPMENT_SETTINGS_ENABLED=" + devEnabled + ", ADB_ENABLED=" + adbEnabled,
                "",
                ""));

        boolean adminActive = isDeviceAdminActive(context);
        boolean canWrite = canWriteSystemSettings(context);
        items.add(new DiagnosticItem(
                StatusLevel.INFO,
                "기기 관리자(선택): " + (adminActive ? "활성화됨" : "꺼짐")
                        + " / 시스템 설정 변경(선택): " + (canWrite ? "허용됨" : "꺼짐"),
                "DeviceAdmin=" + adminActive + ", WRITE_SETTINGS=" + canWrite,
                "",
                ""));

        return new DiagnosticSection("system", "시스템", items);
    }

    public static boolean isDeviceAdminActive(Context context) {
        DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm == null) {
            return false;
        }
        ComponentName admin = BoardDeviceAdminReceiver.getComponentName(context);
        return dpm.isAdminActive(admin);
    }

    public static boolean canWriteSystemSettings(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.System.canWrite(context);
        }
        return true;
    }

    public static String setBrightnessPercent(Context context, int percent) {
        if (!canWriteSystemSettings(context)) {
            return "시스템 설정 변경 권한이 꺼져 있어요.";
        }
        int clamped = Math.max(5, Math.min(100, percent));
        ContentResolver resolver = context.getContentResolver();
        int beforeVal = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1);
        int beforePct = beforeVal >= 0 ? Math.round(beforeVal * 100f / 255f) : -1;
        int targetVal = Math.max(1, Math.min(255, Math.round(clamped * 255f / 100f)));
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, targetVal);
        int afterPct = Math.round(targetVal * 100f / 255f);
        return String.format(Locale.KOREA,
                "화면 밝기 변경 전: %s → 변경 후: %d%%(%d/255)",
                beforePct >= 0 ? (beforePct + "%(" + beforeVal + "/255)") : "알 수 없음",
                afterPct, targetVal);
    }

    public static boolean lockScreenWithAdmin(Context context) {
        if (!isDeviceAdminActive(context)) {
            return false;
        }
        DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm == null) {
            return false;
        }
        dpm.lockNow();
        return true;
    }

    // --- Safe User/PC Action Helpers ---

    public static boolean playTestBeep() {
        ToneGenerator tg = null;
        try {
            tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 85);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 450);
            try {
                Thread.sleep(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            if (tg != null) {
                try {
                    tg.release();
                } catch (Exception ignored) {}
            }
        }
    }

    public static String unmuteAndEnsureVolume(Context context) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            return "오디오 서비스를 찾을 수 없어요.";
        }
        int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int beforeVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int beforePct = maxVol > 0 ? Math.round(beforeVol * 100f / maxVol) : 0;
        boolean beforeMute = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && am.isStreamMute(AudioManager.STREAM_MUSIC);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        } else {
            @SuppressWarnings("deprecation")
            boolean ignored = true;
            am.setStreamMute(AudioManager.STREAM_MUSIC, false);
        }

        if (maxVol > 0) {
            int curAfterUnmute = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int pctAfterUnmute = Math.round(curAfterUnmute * 100f / maxVol);
            if (pctAfterUnmute < 30) {
                int target = Math.max(1, Math.round(maxVol * 0.40f));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            }
        }

        int afterVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int afterPct = maxVol > 0 ? Math.round(afterVol * 100f / maxVol) : 0;
        boolean afterMute = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && am.isStreamMute(AudioManager.STREAM_MUSIC);

        return String.format(Locale.KOREA,
                "변경 전: 음소거 %s, 볼륨 %d%%(%d/%d) → 변경 후: 음소거 %s, 볼륨 %d%%(%d/%d)",
                beforeMute ? "켜짐" : "꺼짐", beforePct, beforeVol, maxVol,
                afterMute ? "켜짐" : "꺼짐", afterPct, afterVol, maxVol);
    }

    public static String setVolumePercent(Context context, int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            return "오디오 서비스를 찾을 수 없어요.";
        }
        int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int beforeVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int beforePct = maxVol > 0 ? Math.round(beforeVol * 100f / maxVol) : 0;

        int targetVol = maxVol > 0 ? Math.round(clamped * maxVol / 100f) : 0;
        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);

        int afterVol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int afterPct = maxVol > 0 ? Math.round(afterVol * 100f / maxVol) : 0;
        return String.format(Locale.KOREA,
                "볼륨 변경 전: %d%%(%d/%d) → 변경 후: %d%%(%d/%d)",
                beforePct, beforeVol, maxVol, afterPct, afterVol, maxVol);
    }

    public static boolean openSettings(Context context, String settingsAction) {
        try {
            Intent intent = new Intent(settingsAction);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    public static String getPrimaryLanIpv4() {
        String fallback = null;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                String ifName = iface.getName() != null ? iface.getName().toLowerCase(Locale.ROOT) : "";
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String ip = addr.getHostAddress();
                        if (ifName.startsWith("wlan") || ifName.startsWith("eth")) {
                            return ip;
                        }
                        if (fallback == null) {
                            fallback = ip;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return fallback != null ? fallback : "0.0.0.0";
    }

    public static List<String> getLocalIpv4WithInterfaces() {
        List<String> list = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        list.add(iface.getName() + ": " + addr.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {}
        return list;
    }

    private static int getWifiRssi(ConnectivityManager cm, WifiManager wm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
            Network active = cm.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                if (caps != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    if (caps.getTransportInfo() instanceof WifiInfo) {
                        return ((WifiInfo) caps.getTransportInfo()).getRssi();
                    }
                }
            }
        }
        try {
            @SuppressWarnings("deprecation")
            WifiInfo info = wm.getConnectionInfo();
            return info != null ? info.getRssi() : -127;
        } catch (Exception e) {
            return -127;
        }
    }

    private static SocketResult tryTcpConnect(String host, int port, int timeoutMs) {
        long start = SystemClock.elapsedRealtime();
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            long elapsed = SystemClock.elapsedRealtime() - start;
            return new SocketResult(true, "성공 (" + elapsed + "ms)");
        } catch (IOException e) {
            long elapsed = SystemClock.elapsedRealtime() - start;
            return new SocketResult(false, "실패 (" + elapsed + "ms, " + e.getClass().getSimpleName() + ")");
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {}
        }
    }

    private static final class SocketResult {
        final boolean ok;
        final String detail;

        SocketResult(boolean ok, String detail) {
            this.ok = ok;
            this.detail = detail;
        }
    }

    private static final class DnsResult {
        final boolean ok;
        final String detail;

        DnsResult(boolean ok, String detail) {
            this.ok = ok;
            this.detail = detail;
        }
    }

    private static String describeAudioDeviceType(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                return "내장 스피커";
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE:
                return "수화기 스피커";
            case AudioDeviceInfo.TYPE_HDMI:
                return "HDMI";
            case AudioDeviceInfo.TYPE_HDMI_ARC:
                return "HDMI ARC";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                return "블루투스(A2DP)";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                return "블루투스(통화)";
            case AudioDeviceInfo.TYPE_USB_DEVICE:
                return "USB 오디오";
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                return "USB 액세서리";
            case AudioDeviceInfo.TYPE_USB_HEADSET:
                return "USB 헤드셋";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                return "유선 헤드셋";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                return "유선 헤드폰";
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
                return "아날로그 라인 출력";
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                return "디지털 라인 출력";
            case AudioDeviceInfo.TYPE_TELEPHONY:
                return "통화 출력";
            default:
                return "기타 출력(" + type + ")";
        }
    }

    private static String formatTimeout(int timeoutMs) {
        if (timeoutMs < 0) {
            return "알 수 없음";
        }
        if (timeoutMs >= 1_800_000_000) {
            return "자동으로 꺼지지 않음";
        }
        int sec = timeoutMs / 1000;
        if (sec < 60) {
            return sec + "초";
        }
        int min = sec / 60;
        int remSec = sec % 60;
        if (remSec == 0) {
            return min + "분";
        }
        return min + "분 " + remSec + "초";
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
