package com.stevesuzon.couteausuisse;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.model.*;
import androidx.core.location.LocationManagerCompat;
import androidx.core.os.CancellationSignal;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class MarketCarScreen extends Screen implements DefaultLifecycleObserver {
    private String country,brand;
    MarketCarScreen(CarContext ctx,String country,String brand,String title){
        this(ctx,"store",title);this.country=country;this.brand=brand;
    }
    private final String period;
    private final String title;
    private static final String ENDPOINT = MainActivity.ORIGIN + "/api/car/markets";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private CancellationSignal signal;
    private int generation;
    private boolean loading;
    private JSONArray markets = new JSONArray();
    private String message = "Recherche des marchés à proximité…";

    MarketCarScreen(CarContext context, String period, String title) {
        super(context);
        this.period = period;
        this.title = title;
        getLifecycle().addObserver(this);
    }

    @Override public void onStart(@NonNull LifecycleOwner owner) { refresh(); }
    @Override public void onStop(@NonNull LifecycleOwner owner) {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (signal != null) signal.cancel();
        markets = new JSONArray();
    }
    @Override public void onDestroy(@NonNull LifecycleOwner owner) { network.shutdownNow(); }

    private void refresh() {
        final int request = ++generation;
        markets = new JSONArray();
        CarContext car = getCarContext();
        boolean fine = car.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = car.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        String cookie = CookieManager.getInstance().getCookie(ENDPOINT);
        if (cookie == null || cookie.isEmpty()) {
            finish(request, "À l’arrêt, connectez-vous dans Couteau Suisse sur le téléphone.");
            return;
        }
        if (!fine && !coarse) {
            finish(request, "À l’arrêt, autorisez la position dans les réglages de Couteau Suisse sur le téléphone.");
            return;
        }
        LocationManager manager = (LocationManager) car.getSystemService(Context.LOCATION_SERVICE);
        try {
            String provider = fine && manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            if (!manager.isProviderEnabled(provider)) {
                finish(request, "Activez la localisation du téléphone à l’arrêt.");
                return;
            }
            loading = true;
            invalidate();
            signal = new CancellationSignal();
            Runnable timeout = () -> {
                if (request != generation) return;
                generation++;
                signal.cancel();
                finish(generation, "Position indisponible. Réessayez dans un lieu dégagé.");
            };
            main.postDelayed(timeout, 20000);
            LocationManagerCompat.getCurrentLocation(manager, provider, signal, main::post, location -> {
                if (request != generation) return;
                main.removeCallbacks(timeout);
                if (location == null) finish(request, "Position indisponible.");
                else network.execute(() -> load(request, location, cookie));
            });
        } catch (RuntimeException error) {
            finish(request, "Localisation indisponible.");
        }
    }

    private void load(int request, Location location, String cookie) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(brand==null?ENDPOINT:MainActivity.ORIGIN+"/api/store-window/nearby").openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(brand==null?12000:50000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Cookie", cookie);
            conn.setRequestProperty("Content-Type", "application/json");
            JSONObject pos = new JSONObject().put("lat", location.getLatitude()).put("lon", location.getLongitude()).put("period", period);
            if(brand!=null)pos.put("brand",brand).put("country",country);
            try (java.io.OutputStream out = conn.getOutputStream()) {
                out.write(pos.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                String reason = status == 401 ? "À l’arrêt, reconnectez-vous sur le téléphone."
                        : status == 403 ? (brand==null?"Les marchés à proximité nécessitent un abonnement actif.":"L’annuaire est indisponible pour le moment.")
                        : "Service indisponible. Réessayez plus tard.";
                main.post(() -> finish(request, reason));
                return;
            }
            StringBuilder body = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) body.append(line);
            }
            JSONArray items = new JSONArray(body.toString());
            main.post(() -> {
                if (request != generation) return;
                markets = items;
                finish(request, brand==null?"Aucun marché répertorié pour ce créneau à moins de 100 km.":"Aucun magasin localisé pour cette enseigne.");
            });
        } catch (Exception error) {
            main.post(() -> finish(request, "Connexion impossible. Réessayez plus tard."));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void finish(int request, String text) {
        if (request != generation) return;
        loading = false;
        message = text;
        invalidate();
    }

    @NonNull @Override public Template onGetTemplate() {
        if (loading) return new ListTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK).setLoading(true).build();
        if (markets.length() == 0) return new MessageTemplate.Builder(message)
                .setTitle(title).setHeaderAction(Action.BACK)
                .addAction(new Action.Builder().setTitle("Réessayer").setOnClickListener(this::refresh).build()).build();
        ItemList.Builder list = new ItemList.Builder();
        for (int i = 0; i < Math.min(5, markets.length()); i++) {
            JSONObject market = markets.optJSONObject(i);
            if (market == null) continue;
            String name = market.optString("name");
            String point = market.optDouble("latitude") + "," + market.optDouble("longitude");
            Uri destination = Uri.parse("geo:" + point + "?q=" + point + "(" + Uri.encode(name) + ")");
            list.addItem(new Row.Builder().setTitle(name)
                    .addText(market.optString("city") + " · " + Math.round(market.optDouble("distance") / 1000) + " km")
                    .setOnClickListener(() -> {
                        try { getCarContext().startCarApp(new Intent(CarContext.ACTION_NAVIGATE, destination)); }
                        catch (RuntimeException e) { androidx.car.app.CarToast.makeText(getCarContext(), "Navigation indisponible", androidx.car.app.CarToast.LENGTH_SHORT).show(); }
                    }).build());
        }
        return new ListTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK).setSingleList(list.build())
                .setActionStrip(new ActionStrip.Builder().addAction(new Action.Builder().setTitle("Actualiser")
                        .setOnClickListener(this::refresh).build()).build()).build();
    }
}
