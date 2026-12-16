package com.xsave.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQ_NOTIFICATIONS = 9001;

    private static final int C_BG = 0xFFF5F7FB;
    private static final int C_SURFACE = 0xFFFFFFFF;
    private static final int C_INK = 0xFF0F172A;
    private static final int C_MUTED = 0xFF64748B;
    private static final int C_SUBTLE = 0xFF94A3B8;
    private static final int C_PRIMARY = 0xFF1D9BF0;
    private static final int C_PRIMARY_DARK = 0xFF0A7ABF;
    private static final int C_PRIMARY_SOFT = 0xFFE8F4FE;
    private static final int C_BORDER = 0xFFE6ECF3;
    private static final int C_FIELD = 0xFFF3F6FA;
    private static final int C_SUCCESS = 0xFF059669;
    private static final int C_DANGER = 0xFFDC2626;
    private static final int C_DANGER_BG = 0xFFFFF1F2;
    private static final int C_DANGER_BORDER = 0xFFFECDD3;
    private static final int C_GIF = 0xFF8B5CF6;

    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final ExecutorService parseExecutor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Button> actionButtons = new ArrayList<>();

    private EditText urlInput;
    private Button pasteButton;
    private Button parseButton;
    private LinearLayout statusContainer;
    private LinearLayout resultContainer;
    private LinearLayout progressCard;
    private TextView progressTitle;
    private TextView progressPercent;
    private ProgressBar progressBar;
    private TextView progressDetail;

    private int parseSequence = 0;
    private boolean parsing = false;
    private boolean downloadActive = false;
    private boolean destroyed = false;
    private PendingTask pendingTask;
    private BroadcastReceiver downloadReceiver;
    private Runnable parseTimeout;

    private static final class PendingTask {
        final String url;
        final String format;
        final String name;

        PendingTask(String url, String format, String name) {
            this.url = url;
            this.format = format;
            this.name = name;
        }

        String fileName() {
            return name + ("gif".equals(format) ? ".gif" : ".mp4");
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            initAfterCreate(savedInstanceState);
        } catch (Throwable error) {
            CrashLog.write(this, "MainActivity.onCreate", error);
            showStartupFailure(error);
        }
    }

    private void initAfterCreate(Bundle savedInstanceState) {
        View root = buildUi();
        setContentView(root);
        setupWindow();
        applyInsets(root);
        registerDownloadReceiver();
        if (savedInstanceState != null) {
            urlInput.setText(savedInstanceState.getString("input_url", ""));
        } else {
            handleIncomingIntent(getIntent());
        }
    }

    private void showStartupFailure(Throwable error) {
        try {
            ScrollView scroll = new ScrollView(this);
            scroll.setBackgroundColor(Color.WHITE);
            TextView view = new TextView(this);
            view.setText("启动遇到问题\n\n" + error.getClass().getSimpleName() + ": "
                    + error.getMessage() + "\n\n" + CrashLog.stackTrace(error));
            view.setTextColor(0xFF111827);
            view.setTextSize(12);
            view.setPadding(dp(18), dp(64), dp(18), dp(24));
            view.setTextIsSelectable(true);
            scroll.addView(view);
            setContentView(scroll);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (DownloadService.active) {
            downloadActive = true;
            showProgressCard(DownloadService.activeTitle, DownloadService.activeDetail,
                    DownloadService.activeProgress, DownloadService.activeIndeterminate, 0);
            applyActionButtonState();
        } else if (downloadActive) {
            downloadActive = false;
            applyActionButtonState();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (urlInput != null) outState.putString("input_url", urlInput.getText().toString());
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        parseExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        if (downloadReceiver != null) {
            try {
                unregisterReceiver(downloadReceiver);
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }

    private void setupWindow() {
        Window window = getWindow();
        // HyperOS 4 / Android 16 throws if getInsetsController() is called
        // before a decor view exists, so force decor creation first.
        View decor = window.getDecorView();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(appearance, appearance);
            }
        } else {
            window.setStatusBarColor(C_BG);
            window.setNavigationBarColor(C_BG);
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void applyInsets(final View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                }
            });
        }
    }

    // --------------------------------------------------------------------- UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(C_BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(10), dp(18), dp(26));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        progressCard = buildProgressCard();
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progressLp.setMargins(dp(18), 0, dp(18), dp(10));
        progressCard.setLayoutParams(progressLp);
        progressCard.setVisibility(View.GONE);
        column.addView(progressCard);

        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        content.addView(buildHeader());

        content.addView(buildInputCard());

        statusContainer = new LinearLayout(this);
        statusContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(statusContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        resultContainer = new LinearLayout(this);
        resultContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(resultContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView footer = text("文件保存在相册 › XSaver · 解析无需登录", 11, C_SUBTLE, regular);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = dp(20);
        footer.setLayoutParams(footerLp);
        content.addView(footer);

        return root;
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout logo = new FrameLayout(this);
        GradientDrawable logoBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{0xFF0B1220, 0xFF1B3A5C});
        logoBg.setCornerRadius(dp(14));
        logo.setBackground(logoBg);
        TextView logoLetter = text("X", 24, Color.WHITE, medium);
        logoLetter.setGravity(Gravity.CENTER);
        logo.addView(logoLetter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(logo, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.leftMargin = dp(11);
        TextView title = text("X存", 23, C_INK, medium);
        title.setIncludeFontPadding(false);
        TextView subtitle = text("视频与 GIF 存到相册", 12, C_MUTED, regular);
        subtitle.setIncludeFontPadding(false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(3);
        titles.addView(title);
        titles.addView(subtitle, subLp);
        row.addView(titles, titlesLp);

        TextView chip = text("无需登录", 11, C_PRIMARY_DARK, medium);
        chip.setBackground(roundBg(C_PRIMARY_SOFT, 100));
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        chip.setIncludeFontPadding(false);
        row.addView(chip);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(6);
        rowLp.bottomMargin = dp(14);
        row.setLayoutParams(rowLp);
        return row;
    }

    private View buildInputCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(C_SURFACE, C_BORDER, 22, 1));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setElevation(dp(1));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text("推文链接", 14, C_INK, medium);
        TextView support = text("支持 x.com / twitter.com", 11, C_SUBTLE, regular);
        titleRow.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(support);
        card.addView(titleRow);

        urlInput = new EditText(this);
        urlInput.setHint("粘贴推文链接，例如 https://x.com/…/status/…");
        urlInput.setHintTextColor(C_SUBTLE);
        urlInput.setTextColor(C_INK);
        urlInput.setTextSize(13);
        urlInput.setTypeface(regular);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setBackground(roundBg(C_FIELD, 14));
        urlInput.setPadding(dp(12), 0, dp(12), 0);
        urlInput.setMinHeight(dp(48));
        urlInput.setSelectAllOnFocus(false);
        urlInput.setIncludeFontPadding(false);
        urlInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        inputLp.topMargin = dp(10);
        card.addView(urlInput, inputLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = dp(10);

        pasteButton = styledButton("粘贴", false);
        pasteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        buttons.addView(pasteButton, pasteLp);

        parseButton = styledButton("解析", true);
        parseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                parseInput();
            }
        });
        LinearLayout.LayoutParams parseLp = new LinearLayout.LayoutParams(0, dp(46), 1.35f);
        parseLp.leftMargin = dp(9);
        buttons.addView(parseButton, parseLp);
        card.addView(buttons, buttonsLp);

        TextView help = text("在 X 点分享 → 复制链接，回来点「粘贴」即可；也可把推文直接分享给「X存」；国内用户需开启VPN",
                11, C_SUBTLE, regular);
        help.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpLp.topMargin = dp(9);
        card.addView(help, helpLp);

        urlInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    parseInput();
                    return true;
                }
                return false;
            }
        });

        return card;
    }

    private LinearLayout buildProgressCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(C_SURFACE, C_BORDER, 20, 1));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setElevation(dp(8));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        progressTitle = text("正在保存…", 13, C_INK, medium);
        progressTitle.setSingleLine(true);
        progressTitle.setEllipsize(TextUtils.TruncateAt.END);
        progressPercent = text("", 13, C_PRIMARY_DARK, medium);
        progressPercent.setIncludeFontPadding(false);
        LinearLayout.LayoutParams percentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        percentLp.leftMargin = dp(10);
        topRow.addView(progressTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(progressPercent, percentLp);
        card.addView(topRow);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(C_PRIMARY));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFFE2E8F0));
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(C_PRIMARY));
        progressBar.setMinimumHeight(0);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(7));
        barLp.topMargin = dp(8);
        card.addView(progressBar, barLp);

        progressDetail = text("", 11, C_MUTED, regular);
        progressDetail.setSingleLine(true);
        progressDetail.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = dp(6);
        card.addView(progressDetail, detailLp);
        return card;
    }

    private void showProgressCard(String title, String detail, int progress,
                                  boolean indeterminate, int mode) {
        progressCard.setVisibility(View.VISIBLE);
        progressTitle.setText(title == null ? "" : title);
        progressDetail.setText(detail == null ? "" : detail);
        if (mode == 1) {
            progressTitle.setTextColor(C_SUCCESS);
            progressPercent.setTextColor(C_SUCCESS);
            progressPercent.setText("完成");
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setIndeterminate(false);
            progressBar.setProgress(100);
        } else if (mode == 2) {
            progressTitle.setTextColor(C_DANGER);
            progressPercent.setTextColor(C_DANGER);
            progressPercent.setText("×");
            progressBar.setVisibility(View.GONE);
        } else {
            progressTitle.setTextColor(C_INK);
            progressPercent.setTextColor(C_PRIMARY_DARK);
            progressBar.setVisibility(View.VISIBLE);
            if (indeterminate) {
                progressPercent.setText("");
                if (!progressBar.isIndeterminate()) progressBar.setIndeterminate(true);
            } else {
                progressBar.setIndeterminate(false);
                int clamped = Math.max(0, Math.min(100, progress));
                progressBar.setProgress(clamped);
                progressPercent.setText(clamped + "%");
            }
        }
    }

    // ---------------------------------------------------------------- Actions

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action) && "text/plain".equals(intent.getType())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (shared == null) shared = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            if (shared == null || shared.trim().isEmpty()) return;
            String statusId = TwitterParser.findStatusId(shared);
            String input;
            if (statusId != null) {
                input = "https://x.com/i/status/" + statusId;
            } else {
                String url = TwitterParser.extractFirstUrl(shared);
                input = url != null ? url : shared.trim();
            }
            urlInput.setText(input);
            urlInput.setSelection(urlInput.getText().length());
            parseInput();
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            String value = intent.getData().toString();
            urlInput.setText(value);
            urlInput.setSelection(urlInput.getText().length());
            parseInput();
        }
    }

    private void pasteFromClipboard() {
        try {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null || !clipboard.hasPrimaryClip()) {
                toast("剪贴板里没有内容");
                return;
            }
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                toast("剪贴板里没有内容");
                return;
            }
            String value = clip.getItemAt(0).coerceToText(this).toString().trim();
            if (value.isEmpty()) {
                toast("剪贴板里没有文字");
                return;
            }
            String statusId = TwitterParser.findStatusId(value);
            String input;
            if (statusId != null) {
                input = "https://x.com/i/status/" + statusId;
            } else {
                String url = TwitterParser.extractFirstUrl(value);
                input = url != null ? url : value;
            }
            urlInput.setText(input);
            urlInput.setSelection(urlInput.getText().length());
            parseInput();
        } catch (Exception e) {
            toast("读取剪贴板失败，请长按输入框手动粘贴");
        }
    }

    private void parseInput() {
        String raw = urlInput.getText().toString().trim();
        if (raw.isEmpty()) {
            toast("请先粘贴推文链接");
            urlInput.requestFocus();
            return;
        }
        hideKeyboard();
        if (parseTimeout != null) mainHandler.removeCallbacks(parseTimeout);
        final int sequence = ++parseSequence;
        setParsingState(true);
        if (!downloadActive) progressCard.setVisibility(View.GONE);
        resultContainer.removeAllViews();
        actionButtons.clear();
        showLoading();

        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                if (destroyed || sequence != parseSequence || !parsing) return;
                parseTimeout = null;
                parseSequence++; // ignore any late response from this request
                setParsingState(false);
                showVpnError();
            }
        };
        parseTimeout = timeout;
        mainHandler.postDelayed(timeout, 10_000L);

        parseExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final TweetData data = TwitterParser.parse(raw);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || sequence != parseSequence) return;
                            mainHandler.removeCallbacks(timeout);
                            if (parseTimeout == timeout) parseTimeout = null;
                            setParsingState(false);
                            clearStatus();
                            renderResult(data);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || sequence != parseSequence) return;
                            mainHandler.removeCallbacks(timeout);
                            if (parseTimeout == timeout) parseTimeout = null;
                            setParsingState(false);
                            String message = friendlyParseError(e);
                            if (isVpnError(message)) {
                                showVpnError();
                            } else {
                                showError(message);
                            }
                        }
                    });
                }
            }
        });
    }

    private boolean isVpnError(String message) {
        if (message == null) return false;
        return message.contains("VPN") || message.contains("网络") || message.contains("超时")
                || message.contains("解析受限") || message.contains("解析服务")
                || message.contains("解析失败");
    }

    private String friendlyParseError(Exception e) {
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return "解析失败，请检查链接与网络 / VPN 后重试";
        }
        if (message.contains("Unable to resolve host") || message.contains("Failed to connect")
                || message.contains("Network is unreachable") || message.contains("timeout")) {
            return "网络连接失败，请检查网络 / VPN 后再试";
        }
        return message;
    }

    private void setParsingState(boolean value) {
        parsing = value;
        parseButton.setEnabled(!value);
        parseButton.setAlpha(value ? 0.55f : 1f);
        parseButton.setText(value ? "解析中" : "解析");
    }

    private void showVpnError() {
        statusContainer.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(C_SURFACE, C_BORDER, 20, 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);

        TextView label = text("请检查VPN连接", 14, C_DANGER, medium);
        card.addView(label);
        statusContainer.addView(card, cardLp);
    }

    private void showLoading() {
        statusContainer.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(strokeBg(C_SURFACE, C_BORDER, 20, 1));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);

        ProgressBar spinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(C_PRIMARY));
        card.addView(spinner, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView label = text("正在解析推文…", 13, C_INK, medium);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.leftMargin = dp(10);
        card.addView(label, labelLp);

        statusContainer.addView(card, cardLp);
    }

    private void showError(String message) {
        statusContainer.removeAllViews();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(C_DANGER_BG, C_DANGER_BORDER, 20, 1));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);

        TextView title = text("解析失败", 14, C_DANGER, medium);
        card.addView(title);
        TextView body = text(message, 13, 0xFF7F1D1D, regular);
        body.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(4);
        card.addView(body, bodyLp);

        statusContainer.addView(card, cardLp);
    }

    private void clearStatus() {
        statusContainer.removeAllViews();
    }

    // --------------------------------------------------------------- Rendering

    private void renderResult(final TweetData data) {
        resultContainer.removeAllViews();
        actionButtons.clear();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(C_SURFACE, C_BORDER, 22, 1));
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        card.setElevation(dp(1));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);

        LinearLayout authorRow = new LinearLayout(this);
        authorRow.setOrientation(LinearLayout.HORIZONTAL);
        authorRow.setGravity(Gravity.CENTER_VERTICAL);

        int[] avatarColors = {0xFF1D9BF0, 0xFF8B5CF6, 0xFFEC4899, 0xFFF59E0B,
                0xFF10B981, 0xFF06B6D4};
        int colorIndex = Math.abs((data.screenName + data.authorName).hashCode()) % avatarColors.length;
        TextView avatar = text(firstCharacter(data.authorName), 17, Color.WHITE, medium);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(avatarColors[colorIndex]);
        avatar.setBackground(avatarBg);
        avatar.setGravity(Gravity.CENTER);
        avatar.setIncludeFontPadding(false);
        authorRow.addView(avatar, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.leftMargin = dp(10);
        TextView name = text(data.authorName, 15, C_INK, medium);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setIncludeFontPadding(false);
        String handle = data.screenName.isEmpty() ? "X" : "@" + data.screenName;
        TextView handleView = text(handle, 12, C_MUTED, regular);
        handleView.setSingleLine(true);
        handleView.setEllipsize(TextUtils.TruncateAt.END);
        handleView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        handleLp.topMargin = dp(3);
        nameCol.addView(name);
        nameCol.addView(handleView, handleLp);
        authorRow.addView(nameCol, nameLp);

        TextView original = text("原推 ↗", 11, C_PRIMARY_DARK, medium);
        original.setBackground(ripple(roundBg(C_PRIMARY_SOFT, 100), 0x221D9BF0));
        original.setPadding(dp(10), dp(6), dp(10), dp(6));
        original.setIncludeFontPadding(false);
        original.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOriginal(data.canonicalUrl());
            }
        });
        authorRow.addView(original);
        card.addView(authorRow);

        if (data.text != null && !data.text.trim().isEmpty()) {
            TextView postText = text(data.text.trim(), 14, C_INK, regular);
            postText.setLineSpacing(dp(2), 1f);
            postText.setMaxLines(6);
            postText.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textLp.topMargin = dp(11);
            card.addView(postText, textLp);
        }

        TextView sectionTitle = text("视频与 GIF · " + data.media.size() + " 项", 12, C_MUTED, medium);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sectionLp.topMargin = dp(14);
        card.addView(sectionTitle, sectionLp);

        for (int i = 0; i < data.media.size(); i++) {
            MediaItem item = data.media.get(i);
            View mediaView = buildMediaCard(data, item);
            LinearLayout.LayoutParams mediaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mediaLp.topMargin = dp(10);
            card.addView(mediaView, mediaLp);
        }

        TextView note = text("GIF 推文推荐「保存 GIF」；「通用 MP4」会重封装成微信可发的标准 MP4。GIF 转换最长 30 秒。",
                11, C_SUBTLE, regular);
        note.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(11);
        card.addView(note, noteLp);

        resultContainer.addView(card, cardLp);
        applyActionButtonState();
    }

    private View buildMediaCard(final TweetData data, final MediaItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(0xFFF8FAFC, 0xFFE7EEF6, 18, 1));
        card.setPadding(dp(10), dp(10), dp(10), dp(10));

        FrameLayout thumb = new FrameLayout(this);
        GradientDrawable thumbBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{0xFF111827, 0xFF243447});
        thumbBg.setCornerRadius(dp(14));
        thumb.setBackground(thumbBg);
        setRoundedClip(thumb, dp(14));

        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(item.gif ? "GIF 预览图" : "视频预览图");
        thumb.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.load(image, item.thumbUrl);

        FrameLayout playWrap = new FrameLayout(this);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(0x73000000);
        playWrap.setBackground(playBg);
        TextView play = text("▶", 17, Color.WHITE, regular);
        play.setGravity(Gravity.CENTER);
        play.setIncludeFontPadding(false);
        play.setPadding(dp(3), 0, 0, 0);
        playWrap.addView(play, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams playLp = new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER);
        thumb.addView(playWrap, playLp);

        TextView badge = text(item.gif ? "GIF" : "视频", 11, Color.WHITE, medium);
        badge.setBackground(roundBg(item.gif ? C_GIF : C_PRIMARY, 8));
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        badge.setIncludeFontPadding(false);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        badgeLp.setMargins(dp(10), dp(10), 0, 0);
        thumb.addView(badge, badgeLp);

        String cornerText = null;
        if (item.durationMs > 0) {
            cornerText = item.durationText();
        } else if (item.gif) {
            cornerText = "循环";
        }
        if (cornerText != null) {
            TextView corner = text(cornerText, 11, Color.WHITE, medium);
            corner.setBackground(roundBg(0x99000000, 8));
            corner.setPadding(dp(8), dp(4), dp(8), dp(4));
            corner.setIncludeFontPadding(false);
            FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            cornerLp.setMargins(0, dp(10), dp(10), 0);
            thumb.addView(corner, cornerLp);
        }

        LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(186));
        card.addView(thumb, thumbLp);

        TextView info = text(item.infoText(), 12, C_MUTED, regular);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(8);
        infoLp.leftMargin = dp(3);
        card.addView(info, infoLp);

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams buttonRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonRowLp.topMargin = dp(9);

        final String primaryFormat = item.gif ? "gif" : "mp4";
        String primaryLabel = item.gif ? "保存 GIF" : "保存视频";
        Button primary = mediaButton(primaryLabel, true);
        primary.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startDownload(data, item, primaryFormat);
            }
        });
        buttonRow.addView(primary, new LinearLayout.LayoutParams(0, dp(44), 1f));

        String secondaryFormat = null;
        String secondaryLabel = null;
        if (item.gif) {
            secondaryFormat = "mp4";
            secondaryLabel = "通用 MP4";
        } else if (item.canConvertToGif()) {
            secondaryFormat = "gif";
            secondaryLabel = "转成 GIF";
        }
        if (secondaryFormat != null) {
            final String format = secondaryFormat;
            Button secondary = mediaButton(secondaryLabel, false);
            secondary.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startDownload(data, item, format);
                }
            });
            LinearLayout.LayoutParams secondaryLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            secondaryLp.leftMargin = dp(8);
            buttonRow.addView(secondary, secondaryLp);
        }

        card.addView(buttonRow, buttonRowLp);
        return card;
    }

    private Button mediaButton(String label, boolean primary) {
        Button button = styledButton(label, primary);
        actionButtons.add(button);
        return button;
    }

    private Button styledButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(medium);
        button.setTextColor(primary ? Color.WHITE : C_PRIMARY_DARK);
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setStateListAnimator(null);
        Drawable bg = roundBg(primary ? C_PRIMARY : C_PRIMARY_SOFT, 14);
        button.setBackground(ripple(bg, primary ? 0x33FFFFFF : 0x221D9BF0));
        return button;
    }

    private void applyActionButtonState() {
        for (Button button : actionButtons) {
            button.setEnabled(!downloadActive);
            button.setAlpha(downloadActive ? 0.45f : 1f);
        }
    }

    private void startDownload(TweetData data, MediaItem item, String format) {
        if (downloadActive) {
            toast("已有保存任务，请稍候");
            return;
        }
        if (item.videoUrl == null || item.videoUrl.isEmpty()) {
            toast("没有可用的媒体链接，请重新解析");
            return;
        }
        PendingTask task = new PendingTask(item.videoUrl, format, safeBaseName(data, item));
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            pendingTask = task;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        launchDownload(task);
    }

    private void launchDownload(PendingTask task) {
        try {
            Intent intent = new Intent(this, DownloadService.class);
            intent.setAction(DownloadService.ACTION_START);
            intent.putExtra(DownloadService.EXTRA_URL, task.url);
            intent.putExtra(DownloadService.EXTRA_FORMAT, task.format);
            intent.putExtra(DownloadService.EXTRA_NAME, task.name);
            startForegroundService(intent);
            downloadActive = true;
            applyActionButtonState();
            showProgressCard("准备保存…", task.fileName(), 0, true, 0);
        } catch (Exception e) {
            downloadActive = false;
            applyActionButtonState();
            toast("启动保存任务失败，请重试");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            PendingTask task = pendingTask;
            pendingTask = null;
            if (task != null) launchDownload(task);
        }
    }

    private void registerDownloadReceiver() {
        downloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !DownloadService.ACTION_EVENT.equals(intent.getAction())) return;
                String state = intent.getStringExtra(DownloadService.EVENT_STATE);
                String title = intent.getStringExtra(DownloadService.EVENT_TITLE);
                String detail = intent.getStringExtra(DownloadService.EVENT_DETAIL);
                int progress = intent.getIntExtra(DownloadService.EVENT_PROGRESS, 0);
                boolean indeterminate = intent.getBooleanExtra(DownloadService.EVENT_INDETERMINATE, false);
                if (DownloadService.STATE_DONE.equals(state)) {
                    downloadActive = false;
                    applyActionButtonState();
                    showProgressCard(title, detail, 100, false, 1);
                    toast("已保存：" + detail);
                } else if (DownloadService.STATE_ERROR.equals(state)) {
                    downloadActive = false;
                    applyActionButtonState();
                    showProgressCard(title, detail, -1, false, 2);
                    toast(title + "：" + detail);
                } else {
                    downloadActive = true;
                    applyActionButtonState();
                    showProgressCard(title, detail, progress, indeterminate, 0);
                }
            }
        };
        IntentFilter filter = new IntentFilter(DownloadService.ACTION_EVENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(downloadReceiver, filter);
        }
    }

    // ---------------------------------------------------------------- Helpers

    private void openOriginal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast("没有可打开链接的浏览器");
        } catch (Exception e) {
            toast("打开原推失败");
        }
    }

    private String safeBaseName(TweetData data, MediaItem item) {
        String screen = data.screenName == null ? "" : data.screenName;
        screen = screen.replaceAll("[^A-Za-z0-9_]", "_");
        if (screen.isEmpty()) screen = "x";
        if (screen.length() > 30) screen = screen.substring(0, 30);
        String id = data.id == null ? "" : data.id.replaceAll("[^0-9]", "");
        if (id.isEmpty()) id = "media";
        return screen + "_" + id + "_" + (item.index + 1);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
        urlInput.clearFocus();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private TextView text(String value, float sizeSp, int color, Typeface typeface) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        tv.setTypeface(typeface);
        return tv;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundBg(int color, float radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(color);
        bg.setCornerRadius(dp(radiusDp));
        return bg;
    }

    private GradientDrawable strokeBg(int color, int strokeColor, float radiusDp, float strokeDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(color);
        bg.setCornerRadius(dp(radiusDp));
        bg.setStroke(dp(strokeDp), strokeColor);
        return bg;
    }

    private Drawable ripple(Drawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    private void setRoundedClip(final View view, final float radiusPx) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
            }
        });
        view.setClipToOutline(true);
    }

    private static String firstCharacter(String value) {
        if (value == null || value.isEmpty()) return "X";
        int codePoint = value.codePointAt(0);
        return new String(Character.toChars(codePoint)).toUpperCase();
    }
}
