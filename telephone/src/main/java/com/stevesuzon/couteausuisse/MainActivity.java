package com.stevesuzon.couteausuisse;

import android.Manifest;
import android.content.ClipData;
import android.graphics.Bitmap;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.WindowInsets;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.widget.LinearLayout;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends ComponentActivity {
    static final String ORIGIN = "https://couteau-suisse.appli-suzon.workers.dev";
    private static final String HOST = Uri.parse(ORIGIN).getHost();
    private static final int CAPTURE = 20;
    private static final int GPS = 21;
    private static final int MEDIA = 22;
    private WebView web;
    private PlayAccess play;
    private FreeAccessAds ads;
    private RewardAccessAds rewards;
    private ValueCallback<Uri[]> fileResult;
    private File cameraFile;
    private Uri cameraUri;
    private GeolocationPermissions.Callback locationResult;
    private String locationOrigin;
    private PermissionRequest mediaRequest;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.BLACK);
        layout.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        setContentView(layout);
        ads = new FreeAccessAds(this, layout);
        rewards = new RewardAccessAds(this, ads);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setUserAgentString(settings.getUserAgentString() + " CouteauSuisseGooglePlay/1");
        settings.setGeolocationEnabled(true);
        play = new PlayAccess(this);
        OnBackPressedCallback back = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                web.goBack();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, back);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                ads.setPage(null);
                rewards.setPage(null);
            }

            @Override public void onPageFinished(WebView view, String url) {
                rememberReturnPlace();
                ads.setPage(url);
                rewards.setPage(url);
                if (rewards.onBonusPage()) {
                    view.evaluateJavascript("(function(){if(window.csRewardClicks)return;window.csRewardClicks=true;document.addEventListener('click',function(e){var b=e.target.closest('button');if(!b||b.disabled||!['csAdOne','csAdTwo'].includes(b.id))return;e.preventDefault();e.stopImmediatePropagation();location.href='/android-reward/'+(b.id==='csAdOne'?'1':'2');},true);var s=document.getElementById('csAdAvailability');if(s)s.textContent='Choisissez une pub. Les jours validés seront disponibles à minuit.';})();",null);
                }
            }

            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                back.setEnabled(view.canGoBack());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri dest=request.getUrl();
                if (trusted(dest) && ("/android-reward/1".equals(dest.getPath()) || "/android-reward/2".equals(dest.getPath()))) {
                    if (request.isForMainFrame() && request.hasGesture() && rewards.onBonusPage())
                        rewards.select(dest.getPath().endsWith("/2") ? 2 : 1);
                    return true;
                }
                return request.isForMainFrame() && openLink(dest);
            }
        });
        web.setDownloadListener((url, agent, disposition, type, length) -> {
            Uri uri = Uri.parse(url);
            if ("https".equals(uri.getScheme())) openExternal(uri);
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if (!trusted(Uri.parse(origin)) || locationResult != null) {
                    callback.invoke(origin, false, false);
                } else if (hasLocation()) {
                    callback.invoke(origin, true, false);
                } else {
                    locationOrigin = origin;
                    locationResult = callback;
                    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, GPS);
                }
            }

            @Override public void onPermissionRequest(PermissionRequest request) {
                if (!trusted(request.getOrigin()) || mediaRequest != null) {
                    request.deny();
                    return;
                }
                List<String> needed = new ArrayList<>();
                for (String resource : request.getResources()) {
                    String permission = mediaPermission(resource);
                    if (permission != null && !allowed(permission)) needed.add(permission);
                }
                if (needed.isEmpty()) grantMedia(request);
                else {
                    mediaRequest = request;
                    requestPermissions(needed.toArray(new String[0]), MEDIA);
                }
            }

            @Override public void onPermissionRequestCanceled(PermissionRequest request) {
                if (mediaRequest == request) mediaRequest = null;
            }

            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileResult != null) finishFile(null);
                if (!trusted(Uri.parse(view.getUrl() == null ? "" : view.getUrl()))) return false;
                fileResult = callback;
                try {
                    Intent picker = params.createIntent();
                    boolean imageOnly = params.getAcceptTypes().length > 0;
                    for (String type : params.getAcceptTypes()) imageOnly &= type.startsWith("image/");
                    if (imageOnly) {
                        Intent camera = cameraIntent();
                        if (camera != null) {
                            if (params.isCaptureEnabled()) picker = camera;
                            else picker = Intent.createChooser(picker, "Choisir une photo")
                                .putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                        }
                    }
                    startActivityForResult(picker, CAPTURE);
                } catch (Exception error) {
                    finishFile(null);
                    message("Impossible d’ouvrir l’appareil photo ou les fichiers.");
                }
                return true;
            }
        });
        if (state == null || web.restoreState(state) == null) web.loadUrl(ORIGIN + "/");
        back.setEnabled(web.canGoBack());
    }

    private boolean openLink(Uri uri) {
        if (trusted(uri)) {
            if ("/android/achat".equals(uri.getPath())) {
                play.buy();
                return true;
            }
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host != null && (host.equals("checkout.stripe.com") || host.equals("buy.stripe.com"))) {
            message("Utilisez le bouton Google Play dans l’application.");
            return true;
        }
        if ("https".equals(scheme) || "geo".equals(scheme) || "waze".equals(scheme) ||
                "google.navigation".equals(scheme) || "tel".equals(scheme) ||
                "sms".equals(scheme) || "mailto".equals(scheme)) openExternal(uri);
        return true;
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (android.content.ActivityNotFoundException error) {
            message("Aucune application ne peut ouvrir ce lien.");
        }
    }

    private static boolean trusted(Uri uri) {
        return "https".equals(uri.getScheme()) && HOST.equals(uri.getHost()) &&
                (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasLocation() {
        return allowed(Manifest.permission.ACCESS_FINE_LOCATION) || allowed(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    private static String mediaPermission(String resource) {
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) return Manifest.permission.CAMERA;
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) return Manifest.permission.RECORD_AUDIO;
        return null;
    }

    private void grantMedia(PermissionRequest request) {
        List<String> granted = new ArrayList<>();
        for (String resource : request.getResources()) {
            String permission = mediaPermission(resource);
            if (permission != null && allowed(permission)) granted.add(resource);
        }
        if (granted.isEmpty()) request.deny();
        else request.grant(granted.toArray(new String[0]));
    }

    private Intent cameraIntent() throws IOException {
        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (camera.resolveActivity(getPackageManager()) == null) return null;
        File capture = new File(getCacheDir(), "capture");
        if (!capture.isDirectory() && !capture.mkdirs()) return null;
        File[] expired = capture.listFiles(file -> file.lastModified() < System.currentTimeMillis() - 86400000L);
        if (expired != null) for (File file : expired) file.delete();
        cameraFile = File.createTempFile("marche-", ".jpg", capture);
        cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".photos", cameraFile);
        camera.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
        camera.setClipData(ClipData.newRawUri("Couteau Suisse", cameraUri));
        camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        return camera;
    }

    private void finishFile(Uri[] result) {
        boolean keepCapture = result != null && result.length > 0 && result[0].equals(cameraUri);
        if (!keepCapture && cameraFile != null) cameraFile.delete();
        cameraFile = null;
        cameraUri = null;
        if (fileResult != null) {
            ValueCallback<Uri[]> callback = fileResult;
            fileResult = null;
            callback.onReceiveValue(result);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == GPS && locationResult != null) {
            locationResult.invoke(locationOrigin, hasLocation(), false);
            locationResult = null;
            locationOrigin = null;
        } else if (code == MEDIA && mediaRequest != null) {
            grantMedia(mediaRequest);
            mediaRequest = null;
        }
    }

    @Override protected void onActivityResult(int code, int resultCode, Intent data) {
        super.onActivityResult(code, resultCode, data);
        if (code != CAPTURE) return;
        Uri[] result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
        if (resultCode == RESULT_OK && result == null && cameraFile != null && cameraFile.length() > 0) {
            result = new Uri[]{cameraUri};
        }
        finishFile(result);
    }

    void message(String text) {
        if (!isFinishing() && !isDestroyed()) Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    void refreshFreeDays() {
        ads.setPage(null);
        if (!isFinishing() && !isDestroyed()) web.reload();
    }

    void refreshAccess() {
        ads.setPage(null);
        if (!isFinishing() && !isDestroyed()) web.loadUrl(ORIGIN + "/index.html#reglages");
    }

    @Override protected void onResume() {
        super.onResume();
        if (play != null) play.restore();
        if (ads != null) ads.resume();
        if (rewards != null) rewards.resume();
    }

    private void rememberReturnPlace() {
        if (web == null || web.getUrl() == null || !trusted(Uri.parse(web.getUrl()))) return;
        web.evaluateJavascript("[localStorage.getItem('return_lat'),localStorage.getItem('return_lon')]", raw -> {
            android.content.SharedPreferences.Editor edit = getSharedPreferences("car-place", MODE_PRIVATE).edit();
            try {
                org.json.JSONArray point = new org.json.JSONArray(raw);
                double lat = point.getDouble(0), lon = point.getDouble(1);
                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    edit.putString("point", lat + "," + lon).apply();
                    return;
                }
            } catch (org.json.JSONException ignored) { }
            edit.remove("point").apply();
        });
    }

    @Override protected void onPause() {
        if (ads != null) ads.pause();
        if (rewards != null) rewards.pause();
        rememberReturnPlace();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        web.saveState(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        rewards.close();
        ads.close();
        play.close();
        finishFile(null);
        web.destroy();
        super.onDestroy();
    }
}
