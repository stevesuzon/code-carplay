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
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private boolean page,foreground,busy,closed,earned,inAd;
    private long revision;
    private int days;

    RewardAccessAds(MainActivity activity, FreeAccessAds consent) {
        this.activity=activity;
        this.consent=consent;
    }
    void setPage(String address) {
        Uri uri=Uri.parse(address==null?"":address);
        page="https".equals(uri.getScheme()) && APP.getAuthority().equals(uri.getAuthority())
            && ("/jours-gratuits".equals(uri.getPath()) || "/jours-gratuits.html".equals(uri.getPath()));
        ++revision;
        busy=false;
    }
    boolean onBonusPage(){return page && !closed;}
    void resume(){foreground=true;}
    void pause(){foreground=false;}
    void select(int slot){
        if(!onBonusPage() || !foreground || busy)return;
        days=slot;
        confirm();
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
        if(busy || !onBonusPage() || !foreground)return;
        busy = true;
        request("start?slot="+expectedDays, result -> {
            String nonce = result.optString("nonce");
            if (!result.optBoolean("allowed") || result.optInt("days")!=expectedDays || !nonce.matches("[a-f0-9-]{36}")) {
                busy = false;
                activity.message(result.optLong("retryMs")>0 ? "Cette pub a déjà été regardée aujourd’hui." : "Cette pub est indisponible pour le moment.");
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
                        if(earned)activity.message("Vidéo terminée. Les jours validés seront récupérables à minuit.");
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
            if (action.startsWith("start?slot=")) {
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
