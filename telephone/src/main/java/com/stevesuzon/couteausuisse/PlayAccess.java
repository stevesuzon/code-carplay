package com.stevesuzon.couteausuisse;

import android.app.AlertDialog;
import android.webkit.CookieManager;

import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class PlayAccess {
    static final String PRODUCT = "couteau_suisse_acces_365_jours";
    private final MainActivity activity;
    private final BillingClient billing;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Set<String> inProgress = new HashSet<>();
    private final List<Runnable> onConnected = new ArrayList<>();
    private boolean connecting;
    private boolean checkout;
    private boolean closed;

    PlayAccess(MainActivity activity) {
        this.activity = activity;
        billing = BillingClient.newBuilder(activity)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .setListener((result, purchases) -> activity.runOnUiThread(() -> {
                if (closed) return;
                checkout = false;
                int code = result.getResponseCode();
                if (code == BillingClient.BillingResponseCode.OK && purchases != null) {
                    for (Purchase purchase : purchases) process(purchase, true);
                } else if (code == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                    restore();
                } else if (code != BillingClient.BillingResponseCode.USER_CANCELED) {
                    activity.message("L’achat n’a pas abouti. Réessayez dans Google Play.");
                }
            }))
            .build();
    }

    private void connect(Runnable action) {
        if (closed) return;
        if (billing.isReady()) {
            action.run();
            return;
        }
        onConnected.add(action);
        if (connecting) return;
        connecting = true;
        billing.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult result) {
                activity.runOnUiThread(() -> {
                    if (closed) return;
                    connecting = false;
                    List<Runnable> actions = new ArrayList<>(onConnected);
                    onConnected.clear();
                    if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                        for (Runnable pending : actions) pending.run();
                    } else if (checkout) failCheckout("Google Play n’est pas disponible sur cet appareil.");
                });
            }

            @Override public void onBillingServiceDisconnected() {
                activity.runOnUiThread(() -> connecting = false);
            }
        });
    }

    void buy() {
        if (closed || checkout) return;
        checkout = true;
        final String cookies = CookieManager.getInstance().getCookie(MainActivity.ORIGIN);
        network.execute(() -> {
            try {
                JSONObject info = request("/api/google-play/checkout", cookies, new JSONObject());
                String account = info.optString("accountId");
                if (!info.optBoolean("ok") || !account.matches("[a-f0-9]{64}")) {
                    activity.runOnUiThread(() -> failCheckout(errorMessage(info)));
                    return;
                }
                activity.runOnUiThread(() -> connect(() -> loadOffer(account)));
            } catch (Exception error) {
                activity.runOnUiThread(() -> failCheckout("Le paiement Google Play est indisponible pour le moment."));
            }
        });
    }

    private void loadOffer(String account) {
        QueryProductDetailsParams.Product product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build();
        billing.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(Collections.singletonList(product)).build(),
            (result, details) -> activity.runOnUiThread(() -> {
                if (closed) return;
                if (result.getResponseCode() != BillingClient.BillingResponseCode.OK || details.getProductDetailsList().isEmpty()) {
                    failCheckout("Les 365 jours ne sont pas encore disponibles sur Google Play.");
                    return;
                }
                ProductDetails found = details.getProductDetailsList().get(0);
                List<ProductDetails.OneTimePurchaseOfferDetails> offers = found.getOneTimePurchaseOfferDetailsList();
                if (offers == null || offers.size() != 1) {
                    failCheckout("L’offre Google Play n’est pas disponible.");
                    return;
                }
                ProductDetails.OneTimePurchaseOfferDetails offer = offers.get(0);
                new AlertDialog.Builder(activity)
                    .setTitle("365 jours d’accès")
                    .setMessage(offer.getFormattedPrice() + " · Paiement unique")
                    .setNegativeButton("Annuler", (d, w) -> checkout = false)
                    .setOnCancelListener(d -> checkout = false)
                    .setPositiveButton("Continuer", (d, w) -> {
                        BillingFlowParams.ProductDetailsParams item = BillingFlowParams.ProductDetailsParams.newBuilder()
                            .setProductDetails(found).setOfferToken(offer.getOfferToken()).build();
                        BillingResult launch = billing.launchBillingFlow(activity, BillingFlowParams.newBuilder()
                            .setObfuscatedAccountId(account).setProductDetailsParamsList(Collections.singletonList(item)).build());
                        if (launch.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                            checkout = false;
                            restore();
                        } else if (launch.getResponseCode() != BillingClient.BillingResponseCode.OK) {
                            failCheckout("Impossible d’ouvrir le paiement Google Play.");
                        }
                    }).show();
            }));
    }

    void restore() {
        connect(() -> billing.queryPurchasesAsync(QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP).build(), (result, purchases) ->
                activity.runOnUiThread(() -> {
                    if (!closed && result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                        for (Purchase purchase : purchases) process(purchase, false);
                    }
                })));
    }

    private void process(Purchase purchase, boolean interactive) {
        if (!purchase.getProducts().contains(PRODUCT)) return;
        if (purchase.getPurchaseState() == Purchase.PurchaseState.PENDING) {
            if (interactive) activity.message("Paiement en attente de confirmation de Google Play.");
            return;
        }
        final String purchaseToken = purchase.getPurchaseToken();
        if (purchase.getPurchaseState() != Purchase.PurchaseState.PURCHASED || !inProgress.add(purchaseToken)) return;
        final String cookies = CookieManager.getInstance().getCookie(MainActivity.ORIGIN);
        network.execute(() -> {
            try {
                JSONObject reply = request("/api/google-play/confirm", cookies, new JSONObject().put("purchaseToken", purchaseToken));
                activity.runOnUiThread(() -> {
                    if (closed) return;
                    if (reply.optBoolean("ok")) {
                        activity.message(reply.optBoolean("credited") ? "Vos 365 jours ont été ajoutés." : "Cet achat est déjà sur votre compte.");
                        activity.refreshAccess();
                    } else if (interactive) activity.message(errorMessage(reply));
                });
            } catch (Exception error) {
                if (interactive) activity.runOnUiThread(() -> activity.message("Achat en cours de vérification. Rouvrez l’application pour réessayer."));
            } finally {
                activity.runOnUiThread(() -> inProgress.remove(purchaseToken));
            }
        });
    }

    private static JSONObject request(String path, String cookies, JSONObject data) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(MainActivity.ORIGIN + path).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Origin", MainActivity.ORIGIN);
        if (cookies != null) conn.setRequestProperty("Cookie", cookies);
        conn.setDoOutput(true);
        try {
            try (var stream = conn.getOutputStream()) {
                stream.write(data.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream response = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            if (response == null) throw new IllegalStateException("Payment service unavailable");
            try (response; var body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[2048];
                int n;
                while ((n = response.read(buffer)) != -1) {
                    if (body.size() + n > 32768) throw new IllegalStateException("Unexpected response");
                    body.write(buffer, 0, n);
                }
                return new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String errorMessage(JSONObject result) {
        switch (result.optString("error")) {
            case "CONNECTEZ_VOUS": return "Connectez-vous à votre compte Couteau Suisse avant l’achat.";
            case "ACCES_A_VIE": return "Votre accès est déjà valable à vie.";
            default: return "Le paiement Google Play est indisponible pour le moment.";
        }
    }

    private void failCheckout(String error) {
        checkout = false;
        if (!closed) activity.message(error);
    }

    void close() {
        closed = true;
        onConnected.clear();
        billing.endConnection();
        network.shutdown();
    }
}
