package com.stevesuzon.couteausuisse;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.CookieManager;
import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.ScreenManager;
import androidx.car.app.model.*;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.Lifecycle;
import androidx.core.content.ContextCompat;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import org.json.JSONObject;

final class CarHomeScreen extends Screen {
    private final boolean periods;
    private boolean checking;

    CarHomeScreen(CarContext context, boolean periods) {
        super(context);
        this.periods = periods;
    }

    private GridItem button(String label, int icon, Runnable click) {
        CarIcon image = new CarIcon.Builder(IconCompat.createWithResource(getCarContext(), icon)).build();
        return new GridItem.Builder().setTitle(label).setImage(image).setOnClickListener(click::run).build();
    }

    private void openMarkets(String period, String label) {
        getCarContext().getCarService(ScreenManager.class).push(new MarketCarScreen(getCarContext(), period, label));
    }

    private void alert(String text) {
        CarToast.makeText(getCarContext(), text, CarToast.LENGTH_LONG).show();
    }

    private void returnToPlace() {
        if (checking) return;
        CarContext car = getCarContext();
        String point = car.getSharedPreferences("car-place", Context.MODE_PRIVATE).getString("point", "");
        if (point.isEmpty()) { alert("À l’arrêt, enregistrez votre place sur le téléphone."); return; }
        String endpoint = MainActivity.ORIGIN + "/api/document-plan";
        String cookie = CookieManager.getInstance().getCookie(endpoint);
        if (cookie == null || cookie.isEmpty()) { alert("Connectez-vous sur le téléphone à l’arrêt."); return; }
        checking = true;
        new Thread(() -> {
            boolean allowed = false;
            HttpURLConnection conn = null;
            String message = "Connexion indisponible.";
            try {
                conn = (HttpURLConnection) new URL(endpoint).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("Cookie", cookie);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                if (conn.getResponseCode() == 200) {
                    try (BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                        StringBuilder data = new StringBuilder(); String line;
                        while ((line = in.readLine()) != null) data.append(line);
                        JSONObject plan = new JSONObject(data.toString());
                        allowed = plan.optBoolean("authenticated") && plan.optBoolean("premium");
                        message = "Un abonnement actif est nécessaire.";
                    }
                }
            } catch (Exception ignored) { } finally { if (conn != null) conn.disconnect(); }
            boolean navigate = allowed;
            String feedback = message;
            ContextCompat.getMainExecutor(car).execute(() -> {
                checking = false;
                if (!getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) return;
                if (!navigate) { alert(feedback); return; }
                try { car.startCarApp(new Intent(CarContext.ACTION_NAVIGATE, Uri.parse("geo:" + point + "?q=" + point))); }
                catch (RuntimeException e) { alert("Navigation indisponible."); }
            });
        }, "car-return-access").start();
    }

    @NonNull @Override public Template onGetTemplate() {
        ItemList.Builder list = new ItemList.Builder();
        if (periods) {
            list.addItem(button("Ce matin", android.R.drawable.ic_menu_today, () -> openMarkets("morning", "Marchés ce matin")));
            list.addItem(button("Cet après-midi", android.R.drawable.ic_menu_recent_history, () -> openMarkets("afternoon", "Marchés cet après-midi")));
            list.addItem(button("Ce soir", android.R.drawable.ic_menu_my_calendar, () -> openMarkets("evening", "Marchés ce soir")));
        } else {
            list.addItem(button("Marchés à moins de 100 km", android.R.drawable.ic_menu_mapmode,
                    () -> getCarContext().getCarService(ScreenManager.class).push(new CarHomeScreen(getCarContext(), true))));
            list.addItem(button("Retourner sur la place", android.R.drawable.ic_menu_directions, this::returnToPlace));
        }
        return new GridTemplate.Builder().setTitle(periods ? "Marchés à moins de 100 km" : "Couteau Suisse")
                .setHeaderAction(periods ? Action.BACK : Action.APP_ICON).setSingleList(list.build()).build();
    }
}
