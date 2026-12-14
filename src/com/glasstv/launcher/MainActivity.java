package com.glasstv.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal tvOS 26 Liquid Glass vertical launcher for Android TV.
 * Hosts a zero-dependency local HTTP companion for voice, movie search, and Fast Login.
 */
public final class MainActivity extends Activity {

    private static final String PREFS_NAME = "glass_tv_prefs";
    private static final String KEY_TOKEN = "session_token";
    private static final String KEY_TMDB = "tmdb_api_key";
    private static final String KEY_RAPID = "rapid_api_key";
    private static final int APPS_PER_ROW = 4;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService backgroundPool = Executors.newFixedThreadPool(2);
    private final Map<String, byte[]> iconPngCache = new ConcurrentHashMap<>();
    private final Map<String, Integer> accentColorCache = new ConcurrentHashMap<>();

    private AppCatalog appCatalog;
    private SharedPreferences prefs;
    private RemoteServer remoteServer;
    private String sessionToken;

    private AmbientBackdropView ambientBackdrop;
    private TextView clockView;
    private LinearLayout watchNextSection;
    private LinearLayout watchNextRow;
    private LinearLayout appsGridContainer;
    private TextView toggleHiddenButton;
    private FrameLayout qrOverlay;
    private ImageView qrImageView;
    private TextView qrUrlView;

    private boolean showingHiddenApps = false;
    private volatile boolean activityResumed = false;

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
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        appCatalog = new AppCatalog(this);
        sessionToken = loadOrCreateSessionToken();

        buildContentView();
        startRemoteServerSafely();
        registerSystemReceivers();
        refreshDashboard();
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        updateClock();
        refreshDashboard();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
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
        if (remoteServer != null) {
            remoteServer.stop();
        }
        backgroundPool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && qrOverlay != null && qrOverlay.getVisibility() == View.VISIBLE) {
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

        // Section 1: Reproducciones recientes (auto-hidden when Watch Next is empty).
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

        // Section 2: Vertical 4-column grid of big Apple TV cards.
        LinearLayout appsSection = new LinearLayout(this);
        appsSection.setOrientation(LinearLayout.VERTICAL);
        appsSection.setClipChildren(false);
        appsSection.setClipToPadding(false);
        LinearLayout.LayoutParams appsSectionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        appsSectionParams.topMargin = GlassUi.dp(this, 22);
        appsSection.setLayoutParams(appsSectionParams);
        appsSection.addView(createSectionHeader("APLICACIONES"));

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

        qrOverlay = buildQrOverlay();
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

    private FrameLayout buildQrOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Color.parseColor("#E6060911"));
        overlay.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(GlassUi.glassCard(this, false, 24));
        card.setPadding(GlassUi.dp(this, 36), GlassUi.dp(this, 30), GlassUi.dp(this, 36), GlassUi.dp(this, 30));
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                GlassUi.dp(this, 760), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        card.setLayoutParams(cardParams);

        LinearLayout qrBox = new LinearLayout(this);
        qrBox.setGravity(Gravity.CENTER);
        qrBox.setBackground(GlassUi.solidRounded(this, Color.WHITE, 18));
        qrBox.setPadding(GlassUi.dp(this, 10), GlassUi.dp(this, 10), GlassUi.dp(this, 10), GlassUi.dp(this, 10));
        LinearLayout.LayoutParams qrBoxParams = new LinearLayout.LayoutParams(
                GlassUi.dp(this, 240), GlassUi.dp(this, 240));
        qrBoxParams.rightMargin = GlassUi.dp(this, 34);
        qrBox.setLayoutParams(qrBoxParams);

        qrImageView = new ImageView(this);
        qrImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrImageView.setLayoutParams(new LinearLayout.LayoutParams(
                GlassUi.dp(this, 220), GlassUi.dp(this, 220)));
        qrBox.addView(qrImageView);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        TextView title = new TextView(this);
        title.setText("Control y Voz desde tu celular");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);

        TextView body = new TextView(this);
        body.setText("Escaneá con iPhone o Android sin instalar ninguna app.\n\n"
                + "• Abrí apps o hablá para buscar películas en tus plataformas.\n"
                + "• Enviá usuario y contraseña con Face ID directo al TV.\n"
                + "• Guardalo en inicio desde Safari o Chrome.");
        body.setTextColor(Color.parseColor("#CBD5E1"));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = GlassUi.dp(this, 12);
        body.setLayoutParams(bodyParams);

        qrUrlView = new TextView(this);
        qrUrlView.setTextColor(Color.parseColor("#93C5FD"));
        qrUrlView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        qrUrlView.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams urlParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        urlParams.topMargin = GlassUi.dp(this, 16);
        qrUrlView.setLayoutParams(urlParams);

        TextView closeButton = createGlassPill("Cerrar", new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                qrOverlay.setVisibility(View.GONE);
            }
        });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = GlassUi.dp(this, 18);
        closeButton.setLayoutParams(closeParams);

        textCol.addView(title);
        textCol.addView(body);
        textCol.addView(qrUrlView);
        textCol.addView(closeButton);

        card.addView(qrBox);
        card.addView(textCol);
        overlay.addView(card);
        return overlay;
    }

    private void showQrOverlay() {
        String ip = findLanIpv4Address();
        int port = remoteServer != null ? remoteServer.getBoundPort() : RemoteServer.DEFAULT_PORT;
        String url = "http://" + ip + ":" + port + "/?token=" + sessionToken;
        qrUrlView.setText("http://" + ip + ":" + port + "   ·   Código: " + sessionToken);
        try {
            Bitmap qrBitmap = GlassUi.renderQrBitmap(url, GlassUi.dp(this, 220));
            qrImageView.setImageBitmap(qrBitmap);
        } catch (Throwable ignored) {
        }
        qrOverlay.setVisibility(View.VISIBLE);
    }

    private void refreshDashboard() {
        refreshAppsGrid();
        refreshWatchNextAsync();
    }

    private void refreshAppsGrid() {
        appsGridContainer.removeAllViews();
        List<AppCatalog.TvApp> apps = appCatalog.loadApps(showingHiddenApps);

        LinearLayout currentRow = null;
        View firstAppTile = null;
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
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
            if (col > 0) {
                cellParams.leftMargin = GlassUi.dp(this, 16);
            }
            tile.setLayoutParams(cellParams);
            currentRow.addView(tile);

            col = (col + 1) % APPS_PER_ROW;
        }

        // Pad last row with invisible spacers so cards stay uniform width.
        if (currentRow != null && col != 0) {
            for (int pad = col; pad < APPS_PER_ROW; pad++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams spacerParams = new LinearLayout.LayoutParams(
                        0, GlassUi.dp(this, 138), 1.0f);
                spacerParams.leftMargin = GlassUi.dp(this, 16);
                currentRow.addView(spacer, spacerParams);
            }
        }

        if (firstAppTile != null) {
            firstAppTile.requestFocus();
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
    }

    private View buildAppCard(final AppCatalog.TvApp app) {
        final LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setGravity(Gravity.CENTER_HORIZONTAL);
        wrapper.setFocusable(true);
        wrapper.setClickable(true);
        wrapper.setClipChildren(false);
        wrapper.setClipToPadding(false);

        final FrameLayout card = new FrameLayout(this);
        card.setBackground(GlassUi.glassCard(this, false, 16));
        card.setClipToOutline(true);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, GlassUi.dp(this, 108)));

        if (app.banner != null) {
            ImageView bannerView = new ImageView(this);
            bannerView.setImageDrawable(app.banner);
            bannerView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bannerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            card.addView(bannerView);
        } else if (app.icon != null) {
            ImageView iconView = new ImageView(this);
            iconView.setImageDrawable(app.icon);
            iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(iconView, new FrameLayout.LayoutParams(
                    GlassUi.dp(this, 56), GlassUi.dp(this, 56), Gravity.CENTER));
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

        final View borderOverlay = new View(this);
        borderOverlay.setBackground(GlassUi.focusRing(this, 16));
        borderOverlay.setAlpha(0.0f);
        card.addView(borderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Always show both icon and app name underneath the artwork card, Apple TV style.
        LinearLayout captionRow = new LinearLayout(this);
        captionRow.setOrientation(LinearLayout.HORIZONTAL);
        captionRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        captionParams.topMargin = GlassUi.dp(this, 7);
        captionRow.setLayoutParams(captionParams);

        if (app.icon != null) {
            ImageView miniIcon = new ImageView(this);
            miniIcon.setImageDrawable(app.icon);
            miniIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                    GlassUi.dp(this, 18), GlassUi.dp(this, 18));
            iconParams.rightMargin = GlassUi.dp(this, 6);
            captionRow.addView(miniIcon, iconParams);
        }

        final TextView nameView = new TextView(this);
        nameView.setText(app.label);
        nameView.setTextColor(Color.parseColor("#CCFFFFFF"));
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        nameView.setTypeface(Typeface.DEFAULT_BOLD);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        captionRow.addView(nameView);

        wrapper.addView(card);
        wrapper.addView(captionRow);

        wrapper.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                if (hasFocus) {
                    borderOverlay.setAlpha(1.0f);
                    nameView.setTextColor(Color.WHITE);
                    if (ambientBackdrop != null) {
                        ambientBackdrop.transitionToAccent(resolveAccentColor(app));
                    }
                } else {
                    borderOverlay.setAlpha(0.0f);
                    nameView.setTextColor(Color.parseColor("#CCFFFFFF"));
                }
                GlassUi.animateFocusLift(wrapper, hasFocus, 1.06f);
            }
        });

        wrapper.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                launchPackage(app.packageName);
            }
        });

        wrapper.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                showAppQuickMenu(app);
                return true;
            }
        });

        return wrapper;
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

    private void startRemoteServerSafely() {
        try {
            RemoteServer.Handler serverHandler = new RemoteServer.Handler() {
                @Override
                public List<VoiceCommandRouter.AppEntry> listApps() {
                    return appCatalog.listRouterEntries();
                }

                @Override
                public byte[] loadAppIconPng(String packageName) {
                    return MainActivity.this.loadAppIconPng(packageName);
                }

                @Override
                public boolean launchPackage(final String packageName) {
                    return MainActivity.this.launchPackage(packageName);
                }

                @Override
                public boolean openDeepLink(final String packageName, final String deepLinkUrl) {
                    return MainActivity.this.openDeepLink(packageName, deepLinkUrl);
                }

                @Override
                public boolean openHdmiInputs() {
                    return MainActivity.this.openHdmiInputs();
                }

                @Override
                public boolean openTvSettings() {
                    return MainActivity.this.openTvSettings();
                }

                @Override
                public boolean sendNavAction(String action) {
                    return MainActivity.this.handleRemoteNavAction(action);
                }

                @Override
                public boolean sendTextToIme(String text, boolean submit, boolean replaceAll) {
                    if (RemoteKeyboardService.isInputActive()) {
                        return replaceAll
                                ? RemoteKeyboardService.syncRemoteText(text, submit)
                                : RemoteKeyboardService.commitRemoteText(text, submit);
                    }
                    return RemoteControlService.setFocusedText(text, submit);
                }

                @Override
                public boolean isImeActive() {
                    return RemoteKeyboardService.isInputActive() || RemoteControlService.isEditableFocused();
                }

                @Override
                public String getTmdbApiKey() {
                    return prefs.getString(KEY_TMDB, "");
                }

                @Override
                public String getRapidApiKey() {
                    return prefs.getString(KEY_RAPID, "");
                }

                @Override
                public void saveApiKeys(String tmdbApiKey, String rapidApiKey) {
                    SharedPreferences.Editor editor = prefs.edit();
                    if (tmdbApiKey != null && !tmdbApiKey.isEmpty()) {
                        editor.putString(KEY_TMDB, tmdbApiKey);
                    }
                    if (rapidApiKey != null && !rapidApiKey.isEmpty()) {
                        editor.putString(KEY_RAPID, rapidApiKey);
                    }
                    editor.apply();
                }
            };
            remoteServer = new RemoteServer(
                    RemoteServer.DEFAULT_PORT,
                    sessionToken,
                    serverHandler,
                    new StreamingCatalogClient());
            remoteServer.start();
        } catch (Throwable ignored) {
        }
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

    public byte[] loadAppIconPng(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        byte[] cached = iconPngCache.get(packageName);
        if (cached != null) {
            return cached;
        }
        try {
            Drawable drawable = getPackageManager().getApplicationIcon(packageName);
            int sizePx = 72;
            Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, sizePx, sizePx);
            drawable.draw(canvas);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, out);
            bitmap.recycle();
            byte[] bytes = out.toByteArray();
            iconPngCache.put(packageName, bytes);
            return bytes;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public boolean handleRemoteNavAction(final String action) {
        if ("vol_up".equals(action) || "vol_down".equals(action) || "mute".equals(action)) {
            AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) {
                return false;
            }
            if ("vol_up".equals(action)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
            } else if ("vol_down".equals(action)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
            } else {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
            }
            return true;
        }
        if ("play_pause".equals(action)) {
            AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) {
                return false;
            }
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
            return true;
        }
        if ("home".equals(action)) {
            if (RemoteControlService.isConnected()) {
                return RemoteControlService.performHome();
            }
            Intent homeIntent = new Intent(this, MainActivity.class);
            homeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(homeIntent);
            return true;
        }
        if ("back".equals(action)) {
            if (activityResumed && qrOverlay != null && qrOverlay.getVisibility() == View.VISIBLE) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        qrOverlay.setVisibility(View.GONE);
                    }
                });
                return true;
            }
            return RemoteControlService.performBack();
        }
        if (activityResumed) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    moveLocalFocus(action);
                }
            });
            return true;
        }
        return RemoteControlService.performDpad(action);
    }

    private void moveLocalFocus(String action) {
        View current = getCurrentFocus();
        if ("ok".equals(action)) {
            if (current != null) {
                current.performClick();
            }
            return;
        }
        int direction = 0;
        if ("up".equals(action)) {
            direction = View.FOCUS_UP;
        } else if ("down".equals(action)) {
            direction = View.FOCUS_DOWN;
        } else if ("left".equals(action)) {
            direction = View.FOCUS_LEFT;
        } else if ("right".equals(action)) {
            direction = View.FOCUS_RIGHT;
        }
        if (direction == 0) {
            return;
        }
        if (current != null) {
            View next = current.focusSearch(direction);
            if (next != null) {
                next.requestFocus();
                return;
            }
        }
        View decor = getWindow().getDecorView();
        if (decor != null) {
            decor.requestFocus();
        }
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

    public boolean openDeepLink(String packageName, String deepLinkUrl) {
        if (deepLinkUrl != null && !deepLinkUrl.isEmpty() && StreamingCatalogClient.isSafeDeepLink(deepLinkUrl)) {
            try {
                Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(deepLinkUrl));
                if (packageName != null && !packageName.isEmpty()) {
                    viewIntent.setPackage(packageName);
                }
                viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(viewIntent);
                return true;
            } catch (Throwable ignored) {
            }
        }
        return packageName != null && !packageName.isEmpty() && launchPackage(packageName);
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

    private String loadOrCreateSessionToken() {
        String existing = prefs.getString(KEY_TOKEN, "");
        if (existing != null && existing.length() >= 8) {
            return existing;
        }
        byte[] bytes = new byte[6];
        new SecureRandom().nextBytes(bytes);
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        String token = hex.toString();
        prefs.edit().putString(KEY_TOKEN, token).apply();
        return token;
    }

    private static String findLanIpv4Address() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return "127.0.0.1";
            }
            for (NetworkInterface netIf : Collections.list(interfaces)) {
                if (!netIf.isUp() || netIf.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(netIf.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress() && address.isSiteLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "127.0.0.1";
    }
}
