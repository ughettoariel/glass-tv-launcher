package com.glasstv.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal tvOS 26 Liquid Glass vertical launcher for Android TV.
 * Zero background servers, zero network permissions, and built-in Google TV QR codes for iOS and Android.
 */
public final class MainActivity extends Activity {

    public static final String GOOGLE_TV_IOS_URL = "https://apps.apple.com/app/id746894884";
    public static final String GOOGLE_TV_ANDROID_URL = "https://play.google.com/store/apps/details?id=com.google.android.videos";
    private static final int APPS_PER_ROW = 4;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService backgroundPool = Executors.newFixedThreadPool(2);
    private final Map<String, Integer> accentColorCache = new ConcurrentHashMap<>();

    private AppCatalog appCatalog;

    private AmbientBackdropView ambientBackdrop;
    private TextView clockView;
    private LinearLayout watchNextSection;
    private LinearLayout watchNextRow;
    private LinearLayout appsGridContainer;
    private TextView reorderBanner;
    private TextView toggleHiddenButton;
    private FrameLayout qrOverlay;
    private TextView qrCloseButton;

    private boolean showingHiddenApps = false;
    private String movingPackage = null;
    private String movingLabel = "";

    private final BroadcastReceiver timeTickReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClock();
        }
    };

    private final BroadcastReceiver packageChangeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshDashboard();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appCatalog = new AppCatalog(this);

        buildContentView();
        registerSystemReceivers();
        refreshDashboard();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateClock();
        refreshDashboard();
    }

    @Override
    protected void onPause() {
        if (ambientBackdrop != null) {
            ambientBackdrop.stopAnimations();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(timeTickReceiver);
            unregisterReceiver(packageChangeReceiver);
        } catch (Throwable ignored) {
        }
        backgroundPool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Consume Back on the Home screen so the launcher never exits.
        if (qrOverlay != null && qrOverlay.getVisibility() == View.VISIBLE) {
            qrOverlay.setVisibility(View.GONE);
            return;
        }
        if (movingPackage != null) {
            exitMoveMode();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                onBackPressed();
            }
            return true;
        }
        if (movingPackage != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    moveSelectedCard(-1);
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    moveSelectedCard(1);
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    moveSelectedCard(-APPS_PER_ROW);
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    moveSelectedCard(APPS_PER_ROW);
                } else if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                        && event.getRepeatCount() == 0) {
                    exitMoveMode();
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (qrOverlay != null && qrOverlay.getVisibility() == View.VISIBLE
                && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            qrOverlay.setVisibility(View.GONE);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void buildContentView() {
        FrameLayout rootFrame = new FrameLayout(this);

        ambientBackdrop = new AmbientBackdropView(this);
        rootFrame.addView(ambientBackdrop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFillViewport(true);

        LinearLayout contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setPadding(GlassUi.dp(this, 44), GlassUi.dp(this, 26), GlassUi.dp(this, 44), GlassUi.dp(this, 36));
        contentColumn.setClipChildren(false);
        contentColumn.setClipToPadding(false);

        contentColumn.addView(buildTopBar());

        watchNextSection = new LinearLayout(this);
        watchNextSection.setOrientation(LinearLayout.VERTICAL);
        watchNextSection.setClipChildren(false);
        watchNextSection.setClipToPadding(false);
        LinearLayout.LayoutParams watchSectionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        watchSectionParams.topMargin = GlassUi.dp(this, 22);
        watchNextSection.setLayoutParams(watchSectionParams);
        watchNextSection.addView(createSectionHeader("REPRODUCCIONES RECIENTES"));

        watchNextRow = new LinearLayout(this);
        watchNextRow.setOrientation(LinearLayout.HORIZONTAL);
        watchNextRow.setClipChildren(false);
        watchNextRow.setClipToPadding(false);
        watchNextSection.addView(watchNextRow);
        watchNextSection.setVisibility(View.GONE);
        contentColumn.addView(watchNextSection);

        LinearLayout appsSection = new LinearLayout(this);
        appsSection.setOrientation(LinearLayout.VERTICAL);
        appsSection.setClipChildren(false);
        appsSection.setClipToPadding(false);
        LinearLayout.LayoutParams appsSectionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        appsSectionParams.topMargin = GlassUi.dp(this, 22);
        appsSection.setLayoutParams(appsSectionParams);
        appsSection.addView(createSectionHeader("APLICACIONES"));

        reorderBanner = new TextView(this);
        reorderBanner.setTextColor(Color.parseColor("#E0F2FE"));
        reorderBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        reorderBanner.setTypeface(Typeface.DEFAULT_BOLD);
        reorderBanner.setBackground(GlassUi.solidRounded(this, Color.parseColor("#4438BDF8"), 12));
        reorderBanner.setPadding(GlassUi.dp(this, 14), GlassUi.dp(this, 8), GlassUi.dp(this, 14), GlassUi.dp(this, 8));
        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bannerParams.bottomMargin = GlassUi.dp(this, 12);
        reorderBanner.setLayoutParams(bannerParams);
        reorderBanner.setVisibility(View.GONE);
        appsSection.addView(reorderBanner);

        appsGridContainer = new LinearLayout(this);
        appsGridContainer.setOrientation(LinearLayout.VERTICAL);
        appsGridContainer.setClipChildren(false);
        appsGridContainer.setClipToPadding(false);
        appsSection.addView(appsGridContainer);

        toggleHiddenButton = createGlassPill("Mostrar apps ocultas", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showingHiddenApps = !showingHiddenApps;
                refreshAppsGrid();
            }
        });
        LinearLayout.LayoutParams hiddenParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hiddenParams.topMargin = GlassUi.dp(this, 18);
        toggleHiddenButton.setLayoutParams(hiddenParams);
        appsSection.addView(toggleHiddenButton);

        contentColumn.addView(appsSection);
        scrollView.addView(contentColumn);
        rootFrame.addView(scrollView);

        qrOverlay = buildDualQrOverlay();
        qrOverlay.setVisibility(View.GONE);
        rootFrame.addView(qrOverlay);

        setContentView(rootFrame);
        updateClock();
    }

    private LinearLayout buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);

        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        clockView.setTypeface(Typeface.DEFAULT_BOLD);
        clockView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        bar.addView(clockView);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setClipChildren(false);

        TextView hdmiButton = createGlassPill("HDMI", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openHdmiInputs();
            }
        });
        TextView qrButton = createGlassPill("Control QR", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showQrOverlay();
            }
        });
        TextView settingsButton = createGlassPill("Ajustes", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openTvSettings();
            }
        });

        LinearLayout.LayoutParams pillGap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillGap.leftMargin = GlassUi.dp(this, 10);

        actions.addView(hdmiButton);
        actions.addView(qrButton, pillGap);
        actions.addView(settingsButton, new LinearLayout.LayoutParams(pillGap));
        bar.addView(actions);
        return bar;
    }

    private TextView createGlassPill(String text, View.OnClickListener clickListener) {
        final TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(GlassUi.dp(this, 16), GlassUi.dp(this, 8), GlassUi.dp(this, 16), GlassUi.dp(this, 8));
        pill.setBackground(GlassUi.glassCapsule(this, false));
        pill.setFocusable(true);
        pill.setFocusableInTouchMode(false);
        pill.setOnClickListener(clickListener);
        pill.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                pill.setBackground(GlassUi.glassCapsule(MainActivity.this, hasFocus));
                GlassUi.animateFocusLift(pill, hasFocus, 1.07f);
            }
        });
        return pill;
    }

    private TextView createSectionHeader(String title) {
        TextView header = new TextView(this);
        header.setText(title);
        header.setTextColor(Color.parseColor("#99FFFFFF"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = GlassUi.dp(this, 12);
        header.setLayoutParams(params);
        return header;
    }

    private FrameLayout buildDualQrOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Color.parseColor("#EB060911"));
        overlay.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(GlassUi.glassCard(this, false, 24));
        card.setPadding(GlassUi.dp(this, 36), GlassUi.dp(this, 22), GlassUi.dp(this, 36), GlassUi.dp(this, 18));
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                GlassUi.dp(this, 820), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        card.setLayoutParams(cardParams);

        TextView headerTitle = new TextView(this);
        headerTitle.setText("Control y Fast Login desde el celular");
        headerTitle.setTextColor(Color.WHITE);
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerTitle.setGravity(Gravity.CENTER);
        headerTitle.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView headerSubtitle = new TextView(this);
        headerSubtitle.setText("Escaneá según tu teléfono para usar Google TV como control remoto y teclado con Face ID o Google.");
        headerSubtitle.setTextColor(Color.parseColor("#94A3B8"));
        headerSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        headerSubtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subParams.topMargin = GlassUi.dp(this, 4);
        subParams.bottomMargin = GlassUi.dp(this, 16);
        headerSubtitle.setLayoutParams(subParams);

        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setOrientation(LinearLayout.HORIZONTAL);
        qrRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams qrRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qrRowParams.bottomMargin = GlassUi.dp(this, 14);
        qrRow.setLayoutParams(qrRowParams);

        LinearLayout iosColumn = buildQrColumn(
                "iPhone · App Store",
                Color.parseColor("#1E3A5F"),
                Color.parseColor("#93C5FD"),
                GOOGLE_TV_IOS_URL,
                "Google TV para iOS");
        ((LinearLayout.LayoutParams) iosColumn.getLayoutParams()).rightMargin = GlassUi.dp(this, 32);

        LinearLayout androidColumn = buildQrColumn(
                "Android · Google Play",
                Color.parseColor("#14432A"),
                Color.parseColor("#86EFAC"),
                GOOGLE_TV_ANDROID_URL,
                "Google TV para Android");

        qrRow.addView(iosColumn);
        qrRow.addView(androidColumn);

        LinearLayout stepsRow = new LinearLayout(this);
        stepsRow.setOrientation(LinearLayout.HORIZONTAL);
        stepsRow.setGravity(Gravity.CENTER_VERTICAL);
        stepsRow.setBackground(GlassUi.solidRounded(this, Color.parseColor("#CC0E1524"), 14));
        stepsRow.setPadding(GlassUi.dp(this, 14), GlassUi.dp(this, 10), GlassUi.dp(this, 14), GlassUi.dp(this, 10));
        stepsRow.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        stepsRow.addView(createCompactStep("1", "Escaneá el QR e instalá Google TV."));
        stepsRow.addView(createCompactStep("2", "Conectate al Wi-Fi, tocá Control remoto y elegí Android TV."));
        stepsRow.addView(createCompactStep("3", "Usá flechas y teclado con Face ID o Google en cualquier app."));

        qrCloseButton = createGlassPill("Cerrar (Volver u OK)", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                qrOverlay.setVisibility(View.GONE);
            }
        });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = GlassUi.dp(this, 12);
        qrCloseButton.setLayoutParams(closeParams);

        card.addView(headerTitle);
        card.addView(headerSubtitle);
        card.addView(qrRow);
        card.addView(stepsRow);
        card.addView(qrCloseButton);
        overlay.addView(card);
        return overlay;
    }

    private LinearLayout buildQrColumn(String badgeText, int badgeBg, int badgeFg, String url, String captionText) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setBackground(GlassUi.glassCard(this, false, 18));
        column.setPadding(GlassUi.dp(this, 20), GlassUi.dp(this, 14), GlassUi.dp(this, 20), GlassUi.dp(this, 14));
        column.setLayoutParams(new LinearLayout.LayoutParams(
                GlassUi.dp(this, 248), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView badge = new TextView(this);
        badge.setText(badgeText);
        badge.setTextColor(badgeFg);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setBackground(GlassUi.solidRounded(this, badgeBg, 14));
        badge.setPadding(GlassUi.dp(this, 12), GlassUi.dp(this, 4), GlassUi.dp(this, 12), GlassUi.dp(this, 4));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeParams.bottomMargin = GlassUi.dp(this, 10);
        badge.setLayoutParams(badgeParams);

        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setGravity(Gravity.CENTER);
        qrBox.setBackground(GlassUi.solidRounded(this, Color.WHITE, 14));
        qrBox.setPadding(GlassUi.dp(this, 8), GlassUi.dp(this, 8), GlassUi.dp(this, 8), GlassUi.dp(this, 8));
        qrBox.setLayoutParams(new LinearLayout.LayoutParams(GlassUi.dp(this, 178), GlassUi.dp(this, 178)));

        ImageView qrImage = new ImageView(this);
        qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrImage.setLayoutParams(new LinearLayout.LayoutParams(GlassUi.dp(this, 162), GlassUi.dp(this, 162)));
        try {
            qrImage.setImageBitmap(GlassUi.renderQrBitmap(url, GlassUi.dp(this, 162)));
        } catch (Throwable ignored) {
        }
        qrBox.addView(qrImage);

        TextView caption = new TextView(this);
        caption.setText(captionText);
        caption.setTextColor(Color.parseColor("#CBD5E1"));
        caption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = GlassUi.dp(this, 10);
        caption.setLayoutParams(capParams);

        column.addView(badge);
        column.addView(qrBox);
        column.addView(caption);
        return column;
    }

    private LinearLayout createCompactStep(String stepNumber, String stepText) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        item.setPadding(GlassUi.dp(this, 6), 0, GlassUi.dp(this, 6), 0);

        TextView badge = new TextView(this);
        badge.setText(stepNumber);
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(GlassUi.solidRounded(this, Color.parseColor("#2563EB"), 12));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                GlassUi.dp(this, 24), GlassUi.dp(this, 24));
        badgeParams.rightMargin = GlassUi.dp(this, 8);
        badge.setLayoutParams(badgeParams);

        TextView label = new TextView(this);
        label.setText(stepText);
        label.setTextColor(Color.parseColor("#CBD5E1"));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        item.addView(badge);
        item.addView(label);
        return item;
    }

    private void showQrOverlay() {
        qrOverlay.setVisibility(View.VISIBLE);
        if (qrCloseButton != null) {
            qrCloseButton.requestFocus();
        }
    }

    private void refreshDashboard() {
        refreshAppsGrid();
        refreshWatchNextAsync();
    }

    private void refreshAppsGrid() {
        refreshAppsGrid(movingPackage);
    }

    private void refreshAppsGrid(String focusPackage) {
        appsGridContainer.removeAllViews();
        List<AppCatalog.TvApp> apps = appCatalog.loadApps(showingHiddenApps);

        if (reorderBanner != null) {
            if (movingPackage != null) {
                reorderBanner.setText("Moviendo " + movingLabel + "  ·  Flechas para mover  ·  OK o Atrás para fijar");
                reorderBanner.setVisibility(View.VISIBLE);
            } else {
                reorderBanner.setVisibility(View.GONE);
            }
        }

        LinearLayout currentRow = null;
        View firstAppTile = null;
        View targetFocusTile = null;
        int col = 0;
        for (final AppCatalog.TvApp app : apps) {
            if (col == 0) {
                currentRow = new LinearLayout(this);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                currentRow.setClipChildren(false);
                currentRow.setClipToPadding(false);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowParams.bottomMargin = GlassUi.dp(this, 16);
                currentRow.setLayoutParams(rowParams);
                appsGridContainer.addView(currentRow);
            }

            View tile = buildAppCard(app);
            if (firstAppTile == null) {
                firstAppTile = tile;
            }
            if (focusPackage != null && focusPackage.equals(app.packageName)) {
                targetFocusTile = tile;
            }
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(
                    0, GlassUi.dp(this, 122), 1.0f);
            if (col > 0) {
                cellParams.leftMargin = GlassUi.dp(this, 16);
            }
            tile.setLayoutParams(cellParams);
            currentRow.addView(tile);

            col = (col + 1) % APPS_PER_ROW;
        }

        if (currentRow != null && col != 0) {
            for (int pad = col; pad < APPS_PER_ROW; pad++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams spacerParams = new LinearLayout.LayoutParams(
                        0, GlassUi.dp(this, 122), 1.0f);
                spacerParams.leftMargin = GlassUi.dp(this, 16);
                currentRow.addView(spacer, spacerParams);
            }
        }

        int hiddenCount = appCatalog.countHiddenApps();
        if (hiddenCount > 0 || showingHiddenApps) {
            toggleHiddenButton.setVisibility(View.VISIBLE);
            toggleHiddenButton.setText(showingHiddenApps
                    ? "Ocultar apps de sistema"
                    : "Mostrar ocultas (" + hiddenCount + ")");
        } else {
            toggleHiddenButton.setVisibility(View.GONE);
        }

        View toFocus = targetFocusTile != null ? targetFocusTile : firstAppTile;
        if (toFocus != null) {
            toFocus.requestFocus();
        }
    }

    private void enterMoveMode(AppCatalog.TvApp app) {
        movingPackage = app.packageName;
        movingLabel = app.label;
        refreshAppsGrid(movingPackage);
    }

    private void moveSelectedCard(int delta) {
        if (movingPackage == null) {
            return;
        }
        if (appCatalog.moveApp(movingPackage, delta, showingHiddenApps)) {
            refreshAppsGrid(movingPackage);
        }
    }

    private void exitMoveMode() {
        String lastMoved = movingPackage;
        movingPackage = null;
        movingLabel = "";
        refreshAppsGrid(lastMoved);
    }

    private View buildAppCard(final AppCatalog.TvApp app) {
        final FrameLayout card = new FrameLayout(this);
        card.setBackground(GlassUi.glassCard(this, false, 16));
        card.setFocusable(true);
        card.setClickable(true);
        card.setClipToOutline(true);

        if (app.banner != null) {
            ImageView bannerView = new ImageView(this);
            bannerView.setImageDrawable(app.banner);
            bannerView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bannerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            card.addView(bannerView);
        } else {
            LinearLayout fallback = new LinearLayout(this);
            fallback.setOrientation(LinearLayout.VERTICAL);
            fallback.setGravity(Gravity.CENTER);
            fallback.setPadding(GlassUi.dp(this, 12), GlassUi.dp(this, 12), GlassUi.dp(this, 12), GlassUi.dp(this, 12));
            if (app.icon != null) {
                ImageView iconView = new ImageView(this);
                iconView.setImageDrawable(app.icon);
                iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                fallback.addView(iconView, new LinearLayout.LayoutParams(GlassUi.dp(this, 48), GlassUi.dp(this, 48)));
            }
            TextView nameView = new TextView(this);
            nameView.setText(app.label);
            nameView.setTextColor(Color.WHITE);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            nameView.setTypeface(Typeface.DEFAULT_BOLD);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nameParams.topMargin = GlassUi.dp(this, 8);
            fallback.addView(nameView, nameParams);
            card.addView(fallback);
        }

        if (app.hidden) {
            TextView hiddenTag = new TextView(this);
            hiddenTag.setText("Oculta");
            hiddenTag.setTextColor(Color.WHITE);
            hiddenTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            hiddenTag.setBackgroundColor(Color.parseColor("#AA000000"));
            hiddenTag.setPadding(GlassUi.dp(this, 8), GlassUi.dp(this, 3), GlassUi.dp(this, 8), GlassUi.dp(this, 3));
            card.addView(hiddenTag, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        }

        final boolean isBeingMoved = movingPackage != null && movingPackage.equals(app.packageName);
        final View borderOverlay = new View(this);
        borderOverlay.setBackground(isBeingMoved ? GlassUi.movingRing(this, 16) : GlassUi.focusRing(this, 16));
        borderOverlay.setAlpha(isBeingMoved ? 1.0f : 0.0f);
        card.addView(borderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (isBeingMoved) {
            card.setScaleX(1.09f);
            card.setScaleY(1.09f);
            card.setElevation(22f);
        }

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                if (isBeingMoved) {
                    borderOverlay.setAlpha(1.0f);
                    GlassUi.animateFocusLift(card, true, 1.09f);
                    return;
                }
                if (hasFocus) {
                    borderOverlay.setAlpha(1.0f);
                    if (ambientBackdrop != null) {
                        ambientBackdrop.transitionToAccent(resolveAccentColor(app));
                    }
                } else {
                    borderOverlay.setAlpha(0.0f);
                }
                GlassUi.animateFocusLift(card, hasFocus, 1.07f);
            }
        });

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (movingPackage != null) {
                    exitMoveMode();
                    return;
                }
                launchPackage(app.packageName);
            }
        });

        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                enterMoveMode(app);
                return true;
            }
        });

        return card;
    }

    private void showAppQuickMenu(final AppCatalog.TvApp app) {
        String pinOption = app.pinned ? "Quitar fijado arriba" : "Fijar arriba";
        String hideOption = app.hidden ? "Volver a mostrar app" : "Ocultar app";
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setItems(new String[]{pinOption, hideOption}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            appCatalog.togglePinned(app.packageName);
                        } else {
                            appCatalog.toggleHidden(app.packageName);
                        }
                        refreshAppsGrid();
                    }
                })
                .show();
    }

    private void refreshWatchNextAsync() {
        backgroundPool.execute(new Runnable() {
            @Override
            public void run() {
                final List<WatchNextRepository.WatchNextItem> items = WatchNextRepository.loadRecent(MainActivity.this, 3);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        renderWatchNext(items);
                    }
                });
            }
        });
    }

    private void renderWatchNext(List<WatchNextRepository.WatchNextItem> items) {
        watchNextRow.removeAllViews();
        if (items == null || items.isEmpty()) {
            watchNextSection.setVisibility(View.GONE);
            return;
        }
        watchNextSection.setVisibility(View.VISIBLE);
        for (int i = 0; i < items.size(); i++) {
            final WatchNextRepository.WatchNextItem item = items.get(i);
            View card = buildWatchNextCard(item);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, GlassUi.dp(this, 146), 1.0f);
            if (i > 0) {
                params.leftMargin = GlassUi.dp(this, 16);
            }
            watchNextRow.addView(card, params);
        }
    }

    private View buildWatchNextCard(final WatchNextRepository.WatchNextItem item) {
        final FrameLayout card = new FrameLayout(this);
        card.setBackground(GlassUi.glassCard(this, false, 16));
        card.setFocusable(true);
        card.setClickable(true);
        card.setClipToOutline(true);

        final ImageView artView = new ImageView(this);
        artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        card.addView(artView);

        if (!item.posterArtUri.isEmpty()) {
            loadWatchNextArtAsync(item.posterArtUri, artView);
        }

        LinearLayout scrim = new LinearLayout(this);
        scrim.setOrientation(LinearLayout.VERTICAL);
        scrim.setGravity(Gravity.BOTTOM);
        scrim.setBackgroundColor(Color.parseColor("#88070B14"));
        scrim.setPadding(GlassUi.dp(this, 14), GlassUi.dp(this, 12), GlassUi.dp(this, 14), GlassUi.dp(this, 12));

        TextView titleView = new TextView(this);
        titleView.setText(item.title);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        scrim.addView(titleView);

        int progress = item.progressPercent();
        if (progress > 0) {
            FrameLayout track = new FrameLayout(this);
            track.setBackground(GlassUi.solidRounded(this, Color.parseColor("#44FFFFFF"), 4));
            LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 4));
            trackParams.topMargin = GlassUi.dp(this, 8);
            View fill = new View(this);
            fill.setBackground(GlassUi.solidRounded(this, Color.WHITE, 4));
            track.addView(fill, new FrameLayout.LayoutParams(
                    GlassUi.dp(this, Math.max(12, progress * 2)), FrameLayout.LayoutParams.MATCH_PARENT));
            scrim.addView(track, trackParams);
        }

        card.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                card.setBackground(GlassUi.glassCard(MainActivity.this, hasFocus, 16));
                GlassUi.animateFocusLift(card, hasFocus, 1.05f);
            }
        });

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                try {
                    Intent launch = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                } catch (Throwable ignored) {
                    launchPackage(item.packageName);
                }
            }
        });

        return card;
    }

    private void loadWatchNextArtAsync(final String uriString, final ImageView target) {
        backgroundPool.execute(new Runnable() {
            @Override
            public void run() {
                try (InputStream stream = getContentResolver().openInputStream(Uri.parse(uriString))) {
                    if (stream == null) {
                        return;
                    }
                    final Bitmap bitmap = BitmapFactory.decodeStream(stream);
                    if (bitmap != null) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                target.setImageBitmap(bitmap);
                            }
                        });
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private int resolveAccentColor(AppCatalog.TvApp app) {
        Integer cached = accentColorCache.get(app.packageName);
        if (cached != null) {
            return cached;
        }
        Drawable source = app.banner != null ? app.banner : app.icon;
        int accent = AmbientBackdropView.sampleDrawableAccent(source);
        accentColorCache.put(app.packageName, accent);
        return accent;
    }

    public boolean launchPackage(String packageName) {
        try {
            Intent intent = getPackageManager().getLeanbackLaunchIntentForPackage(packageName);
            if (intent == null) {
                intent = getPackageManager().getLaunchIntentForPackage(packageName);
            }
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean openHdmiInputs() {
        try {
            Intent inputs = new Intent("com.android.tv.action.VIEW_INPUTS");
            inputs.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(inputs);
            return true;
        } catch (Throwable ignored) {
            Toast.makeText(this, "Usá el botón Input del control para HDMI.", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    public boolean openTvSettings() {
        try {
            Intent settings = new Intent(Settings.ACTION_SETTINGS);
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(settings);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void updateClock() {
        if (clockView != null) {
            clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        }
    }

    private void registerSystemReceivers() {
        try {
            registerReceiver(timeTickReceiver, new IntentFilter(Intent.ACTION_TIME_TICK));
            IntentFilter pkgFilter = new IntentFilter();
            pkgFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
            pkgFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
            pkgFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
            pkgFilter.addDataScheme("package");
            registerReceiver(packageChangeReceiver, pkgFilter);
        } catch (Throwable ignored) {
        }
    }
}
