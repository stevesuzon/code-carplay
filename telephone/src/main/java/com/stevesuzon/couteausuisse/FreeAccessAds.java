package com.stevesuzon.couteausuisse;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class FreeAccessAds {
    private static final long CHECK_INTERVAL = 30000;
    private static final Uri APP = Uri.parse(MainActivity.ORIGIN);

    private final MainActivity activity;
    private final FrameLayout slot;
    private final Button privacy;
    private final ConsentInformation consent;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable periodic = this::refresh;
    private AdView banner;
    private long revision;
    private long failedAt;
    private boolean foreground;
    private boolean pageAllowsAds;
    private boolean freeAccount;
    private boolean consentRequested;
    private boolean consentReady;
    private boolean initializing;
    private boolean initialized;
    private boolean closed;
    private boolean consentPending;
    private Runnable rewardReady;
    private Runnable rewardDenied;

    FreeAccessAds(MainActivity activity, LinearLayout layout) {
        this.activity = activity;
        consent = UserMessagingPlatform.getConsentInformation(activity);
        privacy = new Button(activity);
        privacy.setText("Confidentialité des annonces");
        privacy.setVisibility(View.GONE);
        privacy.setOnClickListener(v -> openPrivacy());
        slot = new FrameLayout(activity);
        slot.setVisibility(View.GONE);
        layout.addView(privacy, new LinearLayout.LayoutParams(-1, -2));
        layout.addView(slot, new LinearLayout.LayoutParams(-1, -2));

    }

    private static boolean eligiblePage(String address) {
        if (address == null) return false;
        Uri uri = Uri.parse(address);
        if (!"https".equals(uri.getScheme()) || !APP.getHost().equals(uri.getHost()) ||
                (uri.getPort() != -1 && uri.getPort() != 443)) return false;
        String path = uri.getPath();
        return "/".equals(path) || "/index.html".equals(path) ||
                "/jours-gratuits.html".equals(path) || "/jours-gratuits".equals(path) ||
                "/nearby-markets.html".equals(path) || "/nearby-markets".equals(path) ||
                "/choix-marches-final.html".equals(path);
    }

    void setPage(String address) {
        pageAllowsAds = eligiblePage(address);
        freeAccount = false;
        ++revision;
        removeBanner();
        updatePrivacy();
        refresh();
    }

    void resume() {
        foreground = true;
        refresh();
    }

    void pause() {
        foreground = false;
        freeAccount = false;
        ++revision;
        ui.removeCallbacks(periodic);
        removeBanner();
    }

    private void refresh() {
        ui.removeCallbacks(periodic);
        if (closed || !foreground || !pageAllowsAds || BuildConfig.AD_MOB_BANNER.isEmpty()) return;
        String cookies = CookieManager.getInstance().getCookie(MainActivity.ORIGIN);
        long current = ++revision;
        if (cookies == null || cookies.isEmpty()) {
            freeAccount = false;
            removeBanner();
            return;
        }
        network.execute(() -> {
            boolean eligible = checkPlan(cookies);
            activity.runOnUiThread(() -> {
                if (closed || !foreground || current != revision) return;
                freeAccount = eligible;
                if (!freeAccount) removeBanner();
                else if (!consentRequested) updateConsent();
                else showIfAllowed();
                ui.postDelayed(periodic, CHECK_INTERVAL);
            });
        });
    }

    private static boolean checkPlan(String cookies) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(MainActivity.ORIGIN + "/api/document-plan").openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Cookie", cookies);
            conn.setRequestProperty("Cache-Control", "no-cache");
            if (conn.getResponseCode() != 200) return false;
            try (InputStream stream = conn.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024];
                int n;
                while ((n = stream.read(buffer)) != -1) {
                    if (body.size() + n > 8192) return false;
                    body.write(buffer,0,n);
                }
                JSONObject plan = new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
                return AdEligibility.banner(plan.opt("authenticated"),plan.opt("premium"),plan.opt("admin"));
            }
        } catch (Exception error) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void updateConsent() {
        consentRequested = true;
        consentPending = true;
        consent.requestConsentInfoUpdate(activity, new ConsentRequestParameters.Builder().build(),
            () -> {
                if (closed) return;
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity, error -> {
                    consentPending = false;
                    consentReady = error == null;
                    updatePrivacy();
                    showIfAllowed();
                    dispatchReward();
                });
            }, error -> {
                consentPending = false;
                consentReady = false;
                consentRequested = false;
                updatePrivacy();
                dispatchReward();
            });
    }

    private void openPrivacy() {
        removeBanner();
        if (consentRequested) {
            showPrivacy();
            return;
        }
        consentRequested = true;
        consent.requestConsentInfoUpdate(activity, new ConsentRequestParameters.Builder().build(),
            () -> { if (!closed) showPrivacy(); }, error -> {
                if (!closed) activity.message("Impossible d’ouvrir les choix de confidentialité.");
                consentRequested = false;
            });
    }

    private void showPrivacy() {
        UserMessagingPlatform.showPrivacyOptionsForm(activity, error -> {
            if (closed) return;
            if (error != null) activity.message("Impossible d’ouvrir les choix de confidentialité.");
            else consentReady = true;
            updatePrivacy();
            showIfAllowed();
        });
    }

    private void updatePrivacy() {
        var preferences = activity.getSharedPreferences("ad-privacy", 0);
        var required = consent.getPrivacyOptionsRequirementStatus();
        if (required != ConsentInformation.PrivacyOptionsRequirementStatus.UNKNOWN) {
            preferences.edit().putBoolean("show-options",
                required == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED).apply();
        }
        privacy.setVisibility(!closed && pageAllowsAds && (!BuildConfig.AD_MOB_BANNER.isEmpty() || !BuildConfig.AD_MOB_REWARD.isEmpty()) &&
            preferences.getBoolean("show-options",false) ? View.VISIBLE : View.GONE);
    }

    void authorizeReward(Runnable ready, Runnable denied) {
        if (closed) return;
        rewardReady = ready;
        rewardDenied = denied;
        if (!consentRequested) updateConsent();
        else dispatchReward();
    }

    private void dispatchReward() {
        if (closed || rewardReady == null || consentPending) return;
        if (consentReady && consent.canRequestAds()) {
            if (!initialized) {
                initialize();
                return;
            }
        }
        Runnable callback = consentReady && consent.canRequestAds() ? rewardReady : rewardDenied;
        rewardReady = null;
        rewardDenied = null;
        callback.run();
    }

    private void initialize() {
        if (initializing || initialized) return;
        initializing = true;
        MobileAds.initialize(activity.getApplicationContext(), status -> activity.runOnUiThread(() -> {
            initializing = false;
            initialized = true;
            showIfAllowed();
            dispatchReward();
        }));
    }

    private void showIfAllowed() {
        if (closed || !foreground || !pageAllowsAds || BuildConfig.AD_MOB_BANNER.isEmpty() || !freeAccount || !consentReady ||
                !consent.canRequestAds() || banner != null || failedAt + 60000 > System.currentTimeMillis()) return;
        if (!initialized) {
            initialize();
            return;
        }
        View parent = (View) slot.getParent();
        float density = activity.getResources().getDisplayMetrics().density;
        int available = (int) ((parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight()) / density);
        if (available < AdSize.BANNER.getWidth()) return;
        AdView view = new AdView(activity);
        banner = view;
        view.setAdSize(AdSize.BANNER);
        view.setAdUnitId(BuildConfig.AD_MOB_BANNER);
        view.setAdListener(new AdListener() {
            @Override public void onAdLoaded() {
                if (banner == view && freeAccount && foreground && pageAllowsAds) slot.setVisibility(View.VISIBLE);
            }

            @Override public void onAdFailedToLoad(LoadAdError error) {
                if (banner == view) {
                    failedAt = System.currentTimeMillis();
                    removeBanner();
                }
            }
        });
        slot.addView(view,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        view.loadAd(new AdRequest.Builder().build());
    }

    private void removeBanner() {
        if (banner == null) return;
        AdView view = banner;
        banner = null;
        slot.removeView(view);
        slot.setVisibility(View.GONE);
        view.destroy();
    }

    void close() {
        closed = true;
        pause();
        network.shutdownNow();
    }
}
