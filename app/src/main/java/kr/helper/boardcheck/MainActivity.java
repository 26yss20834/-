package kr.helper.boardcheck;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kr.helper.boardcheck.DiagnosticModels.DiagnosticReport;

public class MainActivity extends Activity {

    private static final int COLOR_PRIMARY = Color.parseColor("#1B365D");
    private static final int COLOR_PRIMARY_DARK = Color.parseColor("#122643");
    private static final int COLOR_BG = Color.parseColor("#F4F6F9");
    private static final int COLOR_CARD = Color.parseColor("#FFFFFF");
    private static final int COLOR_BORDER = Color.parseColor("#D0D7DE");
    private static final int COLOR_TEXT_MAIN = Color.parseColor("#1F2328");
    private static final int COLOR_TEXT_SUB = Color.parseColor("#57606A");
    private static final int COLOR_BTN_SECONDARY = Color.parseColor("#EAF0F6");
    private static final int COLOR_BANNER_BG = Color.parseColor("#FFF8D6");
    private static final int COLOR_BANNER_BORDER = Color.parseColor("#D4A72C");
    private static final int COLOR_BANNER_TEXT = Color.parseColor("#5C3D00");

    private static final int REQ_DEVICE_ADMIN = 1001;
    private static final int REQ_WRITE_SETTINGS = 1002;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService workerExecutor = Executors.newCachedThreadPool();

    private PcLinkServer pcLinkServer;
    private DiagnosticReport latestReport;

    private volatile boolean isChecking = false;
    private ScrollView mainScrollView;
    private View reportPaneView;
    private LinearLayout bannerBox;
    private TextView bannerTextView;
    private Button startCheckButton;
    private TextView inlineCheckStatusView;
    private Button copyResultButton;
    private Button saveResultButton;
    private TextView pcInfoTextView;
    private Switch pcLinkSwitch;
    private Switch pcControlSwitch;
    private TextView deviceAdminStatusView;
    private Button deviceAdminButton;
    private TextView writeSettingsStatusView;
    private Button writeSettingsButton;
    private TextView reportTextView;
    private TextView statusSummaryBadge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(COLOR_PRIMARY_DARK);
            getWindow().setNavigationBarColor(COLOR_BG);
        }

        pcLinkServer = new PcLinkServer(this, new PcLinkServer.Listener() {
            @Override
            public void onShowBanner(final String message) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        showYellowBanner(message);
                    }
                });
            }

            @Override
            public void onOpenSettings(final String settingsAction) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        boolean ok = BoardDiagnostics.openSettings(MainActivity.this, settingsAction);
                        if (!ok) {
                            Toast.makeText(MainActivity.this, "설정 화면을 열지 못했어요.", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }

            @Override
            public void onServerError(final String errorMessage) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this, errorMessage, Toast.LENGTH_LONG).show();
                        if (pcLinkSwitch != null && pcLinkSwitch.isChecked() && !pcLinkServer.isRunning()) {
                            pcLinkSwitch.setChecked(false);
                        }
                    }
                });
            }
        });

        setContentView(buildRootView());
        refreshOptionalPermissionUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshOptionalPermissionUi();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DEVICE_ADMIN || requestCode == REQ_WRITE_SETTINGS) {
            refreshOptionalPermissionUi();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pcLinkServer != null) {
            pcLinkServer.stop();
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        workerExecutor.shutdownNow();
    }

    private View buildRootView() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        final int basePad = dp(16);
        root.setPadding(basePad, basePad, basePad, basePad);

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                int left = insets.getSystemWindowInsetLeft();
                int right = insets.getSystemWindowInsetRight();
                v.setPadding(basePad + left, basePad + top, basePad + right, basePad + bottom);
                return insets;
            }
        });

        // Yellow dismissible banner (hidden until PC sends show&msg=...)
        bannerBox = new LinearLayout(this);
        bannerBox.setOrientation(LinearLayout.VERTICAL);
        bannerBox.setBackground(makeCardBackground(COLOR_BANNER_BG, COLOR_BANNER_BORDER, dp(2), dp(12)));
        bannerBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        bannerBox.setVisibility(View.GONE);
        bannerBox.setClickable(true);
        bannerBox.setFocusable(true);
        bannerBox.setContentDescription("PC에서 보낸 안내 배너, 누르면 닫혀요");
        bannerBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bannerBox.setVisibility(View.GONE);
            }
        });

        bannerTextView = new TextView(this);
        bannerTextView.setTextColor(COLOR_BANNER_TEXT);
        bannerTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        bannerTextView.setTypeface(Typeface.DEFAULT_BOLD);
        bannerBox.addView(bannerTextView);

        TextView bannerHint = new TextView(this);
        bannerHint.setText("눌러서 닫기");
        bannerHint.setTextColor(Color.parseColor("#8A6100"));
        bannerHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bannerHint.setPadding(0, dp(4), 0, 0);
        bannerBox.addView(bannerHint);

        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.bottomMargin = dp(12);
        root.addView(bannerBox, bannerLp);

        // Header block
        LinearLayout headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setPadding(dp(4), dp(2), dp(4), dp(12));

        TextView titleView = new TextView(this);
        titleView.setText("칠판 점검 도구");
        titleView.setTextColor(COLOR_PRIMARY);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        headerBox.addView(titleView);

        TextView descView = new TextView(this);
        descView.setText("이 칠판(안드로이드) 자체를 점검해요. 점검 중에는 설정을 바꾸지 않고, 결과는 저장하지 않아요(직접 저장할 때만 파일로 저장).");
        descView.setTextColor(COLOR_TEXT_SUB);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        descView.setLineSpacing(dp(3), 1.0f);
        descView.setPadding(0, dp(4), 0, 0);
        headerBox.addView(descView);

        root.addView(headerBox);

        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        boolean wideLayout = screenWidthDp >= 760;

        View controlsPane = buildControlsPane();
        reportPaneView = buildReportPane(wideLayout);

        if (wideLayout) {
            mainScrollView = null;
            LinearLayout split = new LinearLayout(this);
            split.setOrientation(LinearLayout.HORIZONTAL);

            ScrollView leftScroll = new ScrollView(this);
            leftScroll.setFillViewport(true);
            leftScroll.addView(controlsPane);

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 0.47f);
            leftLp.rightMargin = dp(14);
            split.addView(leftScroll, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 0.53f);
            split.addView(reportPaneView, rightLp);

            root.addView(split, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            mainScrollView = new ScrollView(this);
            mainScrollView.setFillViewport(true);

            LinearLayout stack = new LinearLayout(this);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(controlsPane);

            LinearLayout.LayoutParams reportLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            reportLp.topMargin = dp(14);
            stack.addView(reportPaneView, reportLp);

            mainScrollView.addView(stack);
            root.addView(mainScrollView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        return root;
    }

    private View buildControlsPane() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // Big Start Check button
        startCheckButton = makePrimaryButton("점검 시작");
        startCheckButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runDiagnosticsAsync();
            }
        });
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        startLp.bottomMargin = dp(6);
        container.addView(startCheckButton, startLp);

        inlineCheckStatusView = new TextView(this);
        inlineCheckStatusView.setText("준비 완료 — 버튼을 누르면 바로 점검을 시작해요.");
        inlineCheckStatusView.setTextColor(COLOR_TEXT_SUB);
        inlineCheckStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        inlineCheckStatusView.setPadding(dp(4), 0, dp(4), dp(10));
        container.addView(inlineCheckStatusView);

        // Row 1: Copy / Save
        LinearLayout copySaveRow = new LinearLayout(this);
        copySaveRow.setOrientation(LinearLayout.HORIZONTAL);

        copyResultButton = makeSecondaryButton("결과 복사");
        copyResultButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyReportToClipboard();
            }
        });

        saveResultButton = makeSecondaryButton("결과 저장");
        saveResultButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveReportToInternalFile();
            }
        });

        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        halfLeft.rightMargin = dp(8);
        LinearLayout.LayoutParams halfRight = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        copySaveRow.addView(copyResultButton, halfLeft);
        copySaveRow.addView(saveResultButton, halfRight);

        LinearLayout.LayoutParams row1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row1Lp.bottomMargin = dp(12);
        container.addView(copySaveRow, row1Lp);

        // Quick test & settings card
        LinearLayout toolsCard = makeCard();
        TextView toolsTitle = new TextView(this);
        toolsTitle.setText("빠른 확인 및 설정 바로가기");
        toolsTitle.setTextColor(COLOR_TEXT_MAIN);
        toolsTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        toolsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        toolsTitle.setPadding(0, 0, 0, dp(10));
        toolsCard.addView(toolsTitle);

        List<Button> toolButtons = new ArrayList<>();
        Button beepBtn = makeSecondaryButton("소리 테스트음");
        beepBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playBeepAsync();
            }
        });
        toolButtons.add(beepBtn);

        toolButtons.add(makeSettingsButton("소리 설정 열기", Settings.ACTION_SOUND_SETTINGS));
        toolButtons.add(makeSettingsButton("화면 설정 열기", Settings.ACTION_DISPLAY_SETTINGS));
        toolButtons.add(makeSettingsButton("Wi-Fi 설정 열기", Settings.ACTION_WIFI_SETTINGS));
        toolButtons.add(makeSettingsButton("날짜·시간 설정 열기", Settings.ACTION_DATE_SETTINGS));

        toolsCard.addView(buildWrappedButtons(toolButtons));

        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolsLp.bottomMargin = dp(12);
        container.addView(toolsCard, toolsLp);

        // PC Link Card
        LinearLayout pcCard = makeCard();
        TextView pcTitle = new TextView(this);
        pcTitle.setText("교실 PC 연동");
        pcTitle.setTextColor(COLOR_TEXT_MAIN);
        pcTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        pcTitle.setTypeface(Typeface.DEFAULT_BOLD);
        pcCard.addView(pcTitle);

        TextView pcSecurityNote = new TextView(this);
        pcSecurityNote.setText("같은 학교 Wi-Fi에서만 켜 주세요. 암호화되지 않은 HTTP 통신을 쓰므로 필요할 때만 켜고 사용 후에는 꺼 주세요.");
        pcSecurityNote.setTextColor(COLOR_TEXT_SUB);
        pcSecurityNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pcSecurityNote.setLineSpacing(dp(2), 1.0f);
        pcSecurityNote.setPadding(0, dp(4), 0, dp(10));
        pcCard.addView(pcSecurityNote);

        pcLinkSwitch = makeLargeSwitch("PC와 연결 켜기");
        pcLinkSwitch.setChecked(false);
        pcLinkSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                togglePcLink(isChecked);
            }
        });
        pcCard.addView(pcLinkSwitch);

        pcInfoTextView = new TextView(this);
        pcInfoTextView.setText("연결이 꺼져 있어요.");
        pcInfoTextView.setTextColor(COLOR_TEXT_SUB);
        pcInfoTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pcInfoTextView.setBackground(makeCardBackground(
                Color.parseColor("#F6F8FA"), COLOR_BORDER, dp(1), dp(8)));
        pcInfoTextView.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(6);
        infoLp.bottomMargin = dp(10);
        pcCard.addView(pcInfoTextView, infoLp);

        pcControlSwitch = makeLargeSwitch("PC가 칠판을 조작하도록 허용");
        pcControlSwitch.setChecked(false);
        pcControlSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                pcLinkServer.setControlAllowed(isChecked);
            }
        });
        pcCard.addView(pcControlSwitch);

        TextView controlHint = new TextView(this);
        controlHint.setText("기본값은 꺼짐이에요. 켜면 PC가 테스트음, 음소거 해제, 볼륨 조절, 배너 표시, 설정 열기 등을 요청할 수 있어요.");
        controlHint.setTextColor(COLOR_TEXT_SUB);
        controlHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        controlHint.setLineSpacing(dp(2), 1.0f);
        controlHint.setPadding(0, dp(4), 0, 0);
        pcCard.addView(controlHint);

        LinearLayout.LayoutParams pcCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcCardLp.bottomMargin = dp(12);
        container.addView(pcCard, pcCardLp);

        // Optional Device Admin & System Write Settings Card
        LinearLayout permCard = makeCard();
        TextView permTitle = new TextView(this);
        permTitle.setText("기기 관리자 · 설정 변경 권한 (선택)");
        permTitle.setTextColor(COLOR_TEXT_MAIN);
        permTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        permTitle.setTypeface(Typeface.DEFAULT_BOLD);
        permCard.addView(permTitle);

        TextView permDesc = new TextView(this);
        permDesc.setText("점검만 할 때는 필요하지 않아요. PC 조작 허용 시 화면 밝기 변경이나 화면 잠금까지 쓰려면 아래 선택 권한을 켜 주세요.");
        permDesc.setTextColor(COLOR_TEXT_SUB);
        permDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        permDesc.setLineSpacing(dp(2), 1.0f);
        permDesc.setPadding(0, dp(4), 0, dp(10));
        permCard.addView(permDesc);

        deviceAdminStatusView = new TextView(this);
        deviceAdminStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        deviceAdminStatusView.setTypeface(Typeface.DEFAULT_BOLD);
        deviceAdminStatusView.setPadding(0, 0, 0, dp(6));
        permCard.addView(deviceAdminStatusView);

        deviceAdminButton = makeSecondaryButton("기기 관리자 권한 요청 (선택)");
        deviceAdminButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onDeviceAdminButtonClicked();
            }
        });
        LinearLayout.LayoutParams daBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        daBtnLp.bottomMargin = dp(10);
        permCard.addView(deviceAdminButton, daBtnLp);

        writeSettingsStatusView = new TextView(this);
        writeSettingsStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        writeSettingsStatusView.setTypeface(Typeface.DEFAULT_BOLD);
        writeSettingsStatusView.setPadding(0, 0, 0, dp(6));
        permCard.addView(writeSettingsStatusView);

        writeSettingsButton = makeSecondaryButton("시스템 설정 변경 권한 요청 (선택)");
        writeSettingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onWriteSettingsButtonClicked();
            }
        });
        permCard.addView(writeSettingsButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        container.addView(permCard);
        return container;
    }

    private void refreshOptionalPermissionUi() {
        if (deviceAdminStatusView == null || writeSettingsStatusView == null) {
            return;
        }
        boolean adminActive = BoardDiagnostics.isDeviceAdminActive(this);
        if (adminActive) {
            deviceAdminStatusView.setText("기기 관리자 권한: 활성화됨");
            deviceAdminStatusView.setTextColor(Color.parseColor("#1a7f37"));
            deviceAdminButton.setText("기기 관리자 해제");
        } else {
            deviceAdminStatusView.setText("기기 관리자 권한: 꺼짐 (선택 사항)");
            deviceAdminStatusView.setTextColor(COLOR_TEXT_SUB);
            deviceAdminButton.setText("기기 관리자 권한 요청 (선택)");
        }

        boolean canWrite = BoardDiagnostics.canWriteSystemSettings(this);
        if (canWrite) {
            writeSettingsStatusView.setText("시스템 설정 변경 권한: 허용됨");
            writeSettingsStatusView.setTextColor(Color.parseColor("#1a7f37"));
            writeSettingsButton.setText("시스템 설정 변경 권한 화면 열기");
        } else {
            writeSettingsStatusView.setText("시스템 설정 변경 권한: 꺼짐 (선택 사항)");
            writeSettingsStatusView.setTextColor(COLOR_TEXT_SUB);
            writeSettingsButton.setText("시스템 설정 변경 권한 요청 (선택)");
        }
    }

    private void onDeviceAdminButtonClicked() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (dpm == null) {
            Toast.makeText(this, "기기 관리자 기능을 지원하지 않는 기기예요.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (BoardDiagnostics.isDeviceAdminActive(this)) {
            dpm.removeActiveAdmin(BoardDeviceAdminReceiver.getComponentName(this));
            refreshOptionalPermissionUi();
            Toast.makeText(this, "기기 관리자 권한을 해제했어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    BoardDeviceAdminReceiver.getComponentName(this));
            intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "칠판 점검 도구에서 선택적으로 화면 잠금 등 관리 기능을 쓸 때 필요해요.");
            startActivityForResult(intent, REQ_DEVICE_ADMIN);
        } catch (Exception e) {
            Toast.makeText(this, "기기 관리자 요청 화면을 열지 못했어요.", Toast.LENGTH_SHORT).show();
        }
    }

    private void onWriteSettingsButtonClicked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Toast.makeText(this, "이 기기 버전에서는 이미 설정 변경 권한이 허용되어 있어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_WRITE_SETTINGS);
        } catch (Exception e) {
            BoardDiagnostics.openSettings(this, Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        }
    }

    private View buildReportPane(boolean wideLayout) {
        LinearLayout reportCard = makeCard();
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, dp(8));

        TextView reportTitle = new TextView(this);
        reportTitle.setText("점검 결과");
        reportTitle.setTextColor(COLOR_TEXT_MAIN);
        reportTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        reportTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(reportTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusSummaryBadge = new TextView(this);
        statusSummaryBadge.setText("대기 중");
        statusSummaryBadge.setTextColor(COLOR_TEXT_SUB);
        statusSummaryBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusSummaryBadge.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(statusSummaryBadge);

        reportCard.addView(headerRow);

        View divider = new View(this);
        divider.setBackgroundColor(COLOR_BORDER);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        divLp.bottomMargin = dp(10);
        reportCard.addView(divider, divLp);

        reportTextView = new TextView(this);
        reportTextView.setText("위의 '점검 시작' 버튼을 누르면 소리, 화면, 네트워크, 터치·USB, 메모리·저장공간, 시스템을 순서대로 점검해요.\n\n"
                + "• 관측한 값은 '사실'로, 짐작한 내용은 '추정'으로 구분해서 보여드려요.\n"
                + "• 점검 중에는 기기 설정을 바꾸지 않아요.");
        reportTextView.setTextColor(COLOR_TEXT_SUB);
        reportTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        reportTextView.setLineSpacing(dp(4), 1.08f);
        reportTextView.setTextIsSelectable(true);

        if (wideLayout) {
            ScrollView reportScroll = new ScrollView(this);
            reportScroll.setFillViewport(true);
            reportScroll.addView(reportTextView);
            reportCard.addView(reportScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            reportTextView.setMinimumHeight(dp(260));
            reportCard.addView(reportTextView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        return reportCard;
    }

    private void runDiagnosticsAsync() {
        if (isChecking) {
            return;
        }
        isChecking = true;
        startCheckButton.setEnabled(false);
        startCheckButton.setText("점검 중이에요...");
        inlineCheckStatusView.setText("소리·화면·네트워크·터치·메모리·시스템을 차례로 확인하고 있어요...");
        inlineCheckStatusView.setTextColor(Color.parseColor("#9a6700"));
        statusSummaryBadge.setText("점검 중");
        statusSummaryBadge.setTextColor(Color.parseColor("#9a6700"));

        final Context appContext = getApplicationContext();
        workerExecutor.execute(new Runnable() {
            @Override
            public void run() {
                DiagnosticReport report = null;
                Throwable error = null;
                try {
                    report = BoardDiagnostics.runAll(appContext);
                } catch (Throwable t) {
                    error = t;
                }

                final DiagnosticReport finalReport = report;
                final Throwable finalError = error;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        isChecking = false;
                        startCheckButton.setEnabled(true);
                        startCheckButton.setText("점검 시작");

                        if (finalReport == null) {
                            String errMsg = finalError != null
                                    ? (finalError.getClass().getSimpleName() + ": " + finalError.getMessage())
                                    : "알 수 없는 오류";
                            inlineCheckStatusView.setText("점검 중 오류가 발생했어요: " + errMsg);
                            inlineCheckStatusView.setTextColor(Color.parseColor("#cf222e"));
                            statusSummaryBadge.setText("오류");
                            statusSummaryBadge.setTextColor(Color.parseColor("#cf222e"));
                            reportTextView.setText("점검을 실행하지 못했어요.\n오류: " + errMsg);
                            Toast.makeText(MainActivity.this, "점검 중 오류가 발생했어요.", Toast.LENGTH_LONG).show();
                            return;
                        }

                        latestReport = finalReport;
                        reportTextView.setText(finalReport.toSpannable());

                        String summaryText;
                        int summaryColor;
                        if (finalReport.problemCount > 0) {
                            summaryText = "문제 " + finalReport.problemCount + "건 · 확인 " + finalReport.checkCount + "건";
                            summaryColor = Color.parseColor("#cf222e");
                        } else if (finalReport.checkCount > 0) {
                            summaryText = "확인 " + finalReport.checkCount + "건 · 정상 " + finalReport.normalCount + "건";
                            summaryColor = Color.parseColor("#9a6700");
                        } else {
                            summaryText = "모두 정상 (" + finalReport.normalCount + "건)";
                            summaryColor = Color.parseColor("#1a7f37");
                        }
                        statusSummaryBadge.setText(summaryText);
                        statusSummaryBadge.setTextColor(summaryColor);
                        inlineCheckStatusView.setText("점검 완료 (" + summaryText + ") — 아래 결과 영역을 확인해 주세요.");
                        inlineCheckStatusView.setTextColor(summaryColor);

                        if (mainScrollView != null && reportPaneView != null) {
                            mainScrollView.post(new Runnable() {
                                @Override
                                public void run() {
                                    mainScrollView.smoothScrollTo(0, reportPaneView.getTop());
                                }
                            });
                        }
                    }
                });
            }
        });
    }

    private void copyReportToClipboard() {
        if (latestReport == null) {
            Toast.makeText(this, "먼저 '점검 시작'을 눌러 점검을 실행해 주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("칠판 점검 결과", latestReport.toPlainText()));
            Toast.makeText(this, "점검 결과를 클립보드에 복사했어요.", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveReportToInternalFile() {
        if (latestReport == null) {
            Toast.makeText(this, "먼저 '점검 시작'을 눌러 점검을 실행해 주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        final String text = latestReport.toPlainText();
        final String fileName = "boardcheck_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date())
                + ".txt";

        workerExecutor.execute(new Runnable() {
            @Override
            public void run() {
                File outFile = new File(getFilesDir(), fileName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(text.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                    final String path = outFile.getAbsolutePath();
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                    "내부 저장소에 저장했어요: " + path,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (final IOException e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                    "파일을 저장하지 못했어요: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        });
    }

    private void playBeepAsync() {
        workerExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final boolean ok = BoardDiagnostics.playTestBeep();
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this,
                                ok ? "테스트음을 재생했어요. 스피커에서 소리가 들리는지 확인해 주세요."
                                        : "테스트음을 재생하지 못했어요.",
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void togglePcLink(boolean enabled) {
        if (enabled) {
            String code = pcLinkServer.start();
            if (code == null) {
                pcLinkSwitch.setChecked(false);
                return;
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            String ip = BoardDiagnostics.getPrimaryLanIpv4();
            pcInfoTextView.setText("칠판 IP: " + ip
                    + "\n연결 코드: " + code
                    + "   |   포트: " + PcLinkServer.HTTP_PORT);
            pcInfoTextView.setTextColor(COLOR_PRIMARY);
            pcInfoTextView.setTypeface(Typeface.DEFAULT_BOLD);
            pcInfoTextView.setBackground(makeCardBackground(
                    Color.parseColor("#EAF5EE"), Color.parseColor("#1a7f37"), dp(1), dp(8)));
        } else {
            pcLinkServer.stop();
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            pcInfoTextView.setText("연결이 꺼져 있어요.");
            pcInfoTextView.setTextColor(COLOR_TEXT_SUB);
            pcInfoTextView.setTypeface(Typeface.DEFAULT);
            pcInfoTextView.setBackground(makeCardBackground(
                    Color.parseColor("#F6F8FA"), COLOR_BORDER, dp(1), dp(8)));
        }
    }

    private void showYellowBanner(String message) {
        bannerTextView.setText("교실 PC 안내: " + message);
        bannerBox.setVisibility(View.VISIBLE);
    }

    // --- UI Helper Methods ---

    private Button makePrimaryButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(false);
        btn.setMinimumHeight(dp(60));
        btn.setPadding(dp(18), dp(14), dp(18), dp(14));
        btn.setBackground(makeRippleBackground(COLOR_PRIMARY, Color.parseColor("#3B6399"), dp(12)));
        return btn;
    }

    private Button makeSecondaryButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(COLOR_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(false);
        btn.setMinimumHeight(dp(52));
        btn.setPadding(dp(14), dp(10), dp(14), dp(10));
        btn.setBackground(makeRippleBackground(COLOR_BTN_SECONDARY, Color.parseColor("#CBD8E6"), dp(10)));
        return btn;
    }

    private Button makeSettingsButton(String label, final String settingsAction) {
        Button btn = makeSecondaryButton(label);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean ok = BoardDiagnostics.openSettings(MainActivity.this, settingsAction);
                if (!ok) {
                    Toast.makeText(MainActivity.this, "해당 설정 화면을 열지 못했어요.", Toast.LENGTH_SHORT).show();
                }
            }
        });
        return btn;
    }

    private Switch makeLargeSwitch(String label) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(COLOR_TEXT_MAIN);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        sw.setTypeface(Typeface.DEFAULT_BOLD);
        sw.setMinimumHeight(dp(52));
        sw.setSwitchPadding(dp(12));
        return sw;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeCardBackground(COLOR_CARD, COLOR_BORDER, dp(1), dp(12)));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        return card;
    }

    private View buildWrappedButtons(List<Button> buttons) {
        // Group buttons cleanly in 2-column rows so touch targets are large and never overflow
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < buttons.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i + 2 < buttons.size()) {
                rowLp.bottomMargin = dp(8);
            }

            Button left = buttons.get(i);
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i + 1 < buttons.size()) {
                leftLp.rightMargin = dp(8);
                row.addView(left, leftLp);

                Button right = buttons.get(i + 1);
                LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                row.addView(right, rightLp);
            } else {
                row.addView(left, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            rows.addView(row, rowLp);
        }
        return rows;
    }

    private GradientDrawable makeCardBackground(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setStroke(strokePx, strokeColor);
        gd.setCornerRadius(radiusPx);
        return gd;
    }

    private android.graphics.drawable.Drawable makeRippleBackground(int fillColor, int rippleColor, int radiusPx) {
        GradientDrawable content = new GradientDrawable();
        content.setColor(fillColor);
        content.setCornerRadius(radiusPx);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, content);
        }
        return content;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
