package com.stevesuzon.couteausuisse;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class RewardAccessAds {
    private static final String API = "/api/reward-ad/";
    private static final Uri APP = Uri.parse(MainActivity.ORIGIN);
    private final MainActivity activity;
    private final FreeAccessAds consent;
    private final LinearLayout panel;
    private final Button button;
    private final TextView state;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::paint;
    private boolean page, foreground, busy, closed, earned, inAd;
    private long revision, retryAt, checkingUntil;
    private int days;

    RewardAccessAds(MainActivity activity, LinearLayout layout, FreeAccessAds consent) {
        this.activity = activity;
        this.consent = consent;
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setVisibility(View.GONE);
        button = new Button(activity);
        button.setOnClickListener(v -> confirm());
        state = new TextView(activity);
        state.setGravity(android.view.Gravity.CENTER);
        state.setPadding(8,4,8,8);
        panel.addView(button,new LinearLayout.LayoutParams(-1,-2));
        panel.addView(state,new LinearLayout.LayoutParams(-1,-2));
        layout.addView(panel,new LinearLayout.LayoutParams(-1,-2));
    }

    void setPage(String address) {
        Uri uri = Uri.parse(address == null ? "" : address);
        page = "https".equals(uri.getScheme()) && APP.getHost().equals(uri.getHost()) &&
            ("/jours-gratuits".equals(uri.getPath()) || "/jours-gratuits.html".equals(uri.getPath()));
        ++revision;
        days = 0;
        retryAt = 0;
        busy = false;
        paint();
        refresh();
    }

    void resume() {
        foreground = true;
        paint();
        refresh();
    }

    void pause() {
        foreground = false;
        if (!inAd) ++revision;
        ui.removeCallbacks(tick);
    }

    private void refresh() {
        if (closed || !foreground || !page || BuildConfig.AD_MOB_REWARD.isEmpty()) return;
        request("status", result -> {
            if (!result.optBoolean("ok")) {
                days = 0;
                retryAt = 0;
                paint();
                return;
            }
            apply(result);
            if (result.optLong("retryMs") > 0 && checkingUntil > 0) {
                checkingUntil = 0;
                activity.message("Tes jours gratuits ont été ajoutés.");
                activity.refreshFreeDays();
            }
            if (checkingUntil > SystemClock.elapsedRealtime()) {
                ui.postDelayed(this::refresh,4000);
            }
            paint();
        });
    }

    private void apply(JSONObject data) {
        int duration = data.optInt("days");
        days = data.optBoolean("allowed") && (duration == 1 || duration == 5) ? duration : 0;
        retryAt = SystemClock.elapsedRealtime() + Math.max(0,data.optLong("retryMs"));
    }

    private static String timeLeft(long ms) {
        long minutes = Math.max(1,(ms + 59999) / 60000);
        long day = minutes / 1440;
        long hour = minutes / 60 % 24;
        if (day > 0) return day + (day == 1 ? " jour" : " jours") + (hour == 0 ? "" : " et " + hour + " h");
        if (hour > 0) return hour + " h " + minutes % 60 + " min";
        return minutes + " min";
    }

    private void paint() {
        ui.removeCallbacks(tick);
        long now = SystemClock.elapsedRealtime();
        long left = retryAt - now;
        boolean confirming = checkingUntil > now;
        panel.setVisibility(!closed && page && foreground && (days > 0 || left > 0 || confirming)
            ? View.VISIBLE : View.GONE);
        button.setVisibility(days > 0 && !confirming ? View.VISIBLE : View.GONE);
        button.setEnabled(days > 0 && !busy && !confirming);
        if (days > 0) button.setText("Regarder une pub pour gagner " + days + (days == 1 ? " jour d’accès" : " jours d’accès"));
        if (left > 0) state.setText("Prochaine annonce dans " + timeLeft(left));
        else if (confirming) state.setText("Vérification de la récompense…");
        else if (busy) state.setText("Chargement de l’annonce…");
        else state.setText("");
        state.setVisibility(state.length() == 0 ? View.GONE : View.VISIBLE);
        if (left > 0 || confirming) ui.postDelayed(() -> {
            if (retryAt > 0 && retryAt <= SystemClock.elapsedRealtime()) {
                retryAt = 0;
                refresh();
            }
            paint();
        },Math.min(Math.max(1000,left > 0 ? left : 1000),30000));
    }

    private void confirm() {
        if (busy || days == 0) return;
        int expectedDays = days;
        new AlertDialog.Builder(activity)
            .setTitle("Gagner " + days + (days == 1 ? " jour d’accès" : " jours d’accès"))
            .setMessage("Regardez une annonce pour obtenir cette récompense sur votre compte.")
            .setNegativeButton("Plus tard", null)
            .setPositiveButton("Regarder", (dialog, which) -> start(expectedDays))
            .show();
    }

    private void start(int expectedDays) {
        busy = true;
        paint();
        request("start", result -> {
            apply(result);
            String nonce = result.optString("nonce");
            if (days != expectedDays || !nonce.matches("[a-f0-9-]{36}")) {
                busy = false;
                paint();
                if (days > 0) activity.message("L’offre a changé. Vérifiez le nombre de jours et réessayez.");
                return;
            }
            final long launched = revision;
            consent.authorizeReward(() -> {
                if (relevant(launched)) load(nonce,launched);
            }, () -> {
                if (relevant(launched)) unavailable();
            });
        });
    }

    private boolean relevant(long expected) {
        return !closed && page && expected == revision;
    }

    private void load(String nonce,long launched) {
        RewardedAd.load(activity,BuildConfig.AD_MOB_REWARD,new AdRequest.Builder().build(),new RewardedAdLoadCallback() {
            @Override public void onAdLoaded(RewardedAd ad) {
                if (!relevant(launched)) return;
                if (!foreground) {
                    busy = false;
                    return;
                }
                earned=false;
                ad.setServerSideVerificationOptions(new ServerSideVerificationOptions.Builder().setCustomData(nonce).build());
                ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                    @Override public void onAdDismissedFullScreenContent() {
                        inAd = false;
                        if (!relevant(launched)) return;
                        busy=false;
                        if (earned) checkingUntil=SystemClock.elapsedRealtime()+45000;
                        paint();
                        refresh();
                    }

                    @Override public void onAdFailedToShowFullScreenContent(AdError error) {
                        inAd = false;
                        if (relevant(launched)) unavailable();
                    }
                });
                inAd = true;
                ad.show(activity,reward -> earned=true);
            }

            @Override public void onAdFailedToLoad(LoadAdError error) {
                if (relevant(launched)) unavailable();
            }
        });
    }

    private void unavailable() {
        busy = false;
        paint();
        activity.message("Aucune annonce disponible pour le moment.");
    }

    private interface Reply { void done(JSONObject data); }

    private void request(String action,Reply reply) {
        final long expected=revision;
        String cookie=CookieManager.getInstance().getCookie(MainActivity.ORIGIN);
        if (cookie == null || cookie.isEmpty()) {
            reply.done(new JSONObject());
            return;
        }
        network.execute(() -> {
            JSONObject data=read(action,cookie);
            activity.runOnUiThread(() -> { if (relevant(expected)) reply.done(data); });
        });
    }

    private static JSONObject read(String action,String cookie) {
        HttpURLConnection conn=null;
        try {
            conn=(HttpURLConnection)new URL(MainActivity.ORIGIN+API+action).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Cookie",cookie);
            conn.setRequestProperty("Cache-Control","no-cache");
            if ("start".equals(action)) {
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Origin",MainActivity.ORIGIN);
            }
            if (conn.getResponseCode()!=200)return new JSONObject();
            try(InputStream stream=conn.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[512];
                int n;
                while ((n=stream.read(buffer))!=-1) {
                    if(out.size()+n>4096)return new JSONObject();
                    out.write(buffer,0,n);
                }
                return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        } catch(Exception error) { return new JSONObject(); }
        finally { if(conn!=null)conn.disconnect(); }
    }

    void close() {
        closed=true;
        pause();
        network.shutdownNow();
    }
}
