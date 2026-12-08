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
    private JSONObject stores;
    private long end;
    private int loadId;
    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private void updateStore(){
        if(periods)return;
        final int id=++loadId;
        String endpoint=MainActivity.ORIGIN+"/api/store-window";
        String cookie=CookieManager.getInstance().getCookie(endpoint);
        new Thread(()->{
            JSONObject response=null; HttpURLConnection c=null;
            try {
                c=(HttpURLConnection)new URL(endpoint).openConnection();
                c.setConnectTimeout(8000);c.setReadTimeout(10000);c.setInstanceFollowRedirects(false);
                if(cookie!=null)c.setRequestProperty("Cookie",cookie);
                if(c.getResponseCode()==200)try(BufferedReader reader=new BufferedReader(new InputStreamReader(c.getInputStream(),java.nio.charset.StandardCharsets.UTF_8))){
                    StringBuilder data=new StringBuilder();String line;
                    while((line=reader.readLine())!=null)data.append(line);
                    response=new JSONObject(data.toString());
                }
            }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
            JSONObject result=response;
            timer.post(()->{if(id!=loadId)return;stores=result;
                end=result==null||result.optLong("deadline")==0?0:android.os.SystemClock.elapsedRealtime()+Math.max(0,result.optLong("deadline")-result.optLong("now"));
                tick();
            });
        },"car-store-window").start();
    }
    private void tick(){
        invalidate();
        long left=end-android.os.SystemClock.elapsedRealtime();
        if(end!=0&&left<=0){stores=null;end=0;updateStore();return;}
        timer.postDelayed(()->{if(end==0)updateStore();else tick();},end==0?60000:Math.min(60000,Math.max(1,left)));
    }

    CarHomeScreen(CarContext context, boolean periods) {
        super(context);
        this.periods = periods;
        if(!periods)getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver(){
            @Override public void onStart(@NonNull androidx.lifecycle.LifecycleOwner owner){updateStore();}
            @Override public void onStop(@NonNull androidx.lifecycle.LifecycleOwner owner){loadId++;timer.removeCallbacksAndMessages(null);stores=null;end=0;}
        });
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
            list.addItem(button("Marchés –100 km ce matin", android.R.drawable.ic_menu_today, () -> openMarkets("morning", "Marchés –100 km ce matin")));
            list.addItem(button("Marchés –100 km cet après-midi", android.R.drawable.ic_menu_recent_history, () -> openMarkets("afternoon", "Marchés –100 km cet après-midi")));
            list.addItem(button("Marchés –100 km ce soir", android.R.drawable.ic_menu_my_calendar, () -> openMarkets("evening", "Marchés –100 km ce soir")));
        } else {
            list.addItem(button("Marchés à moins de 100 km", android.R.drawable.ic_menu_mapmode,
                    () -> getCarContext().getCarService(ScreenManager.class).push(new CarHomeScreen(getCarContext(), true))));
            list.addItem(button("Retourner sur la place", android.R.drawable.ic_menu_directions, this::returnToPlace));
            if(stores!=null){
                if(stores.optBoolean("open")){
                    list.addItem(button("Trouver un magasin pour déballer",android.R.drawable.ic_menu_search,()->
                        getCarContext().getCarService(ScreenManager.class).push(new StoreChoices(getCarContext(),stores.optJSONObject("brands"),null,0))));
                }else{
                    long minutes=Math.max(0,(end-android.os.SystemClock.elapsedRealtime()+59999)/60000);
                    String left=minutes/1440+" j "+(minutes%1440)/60+" h "+minutes%60+" min";
                    list.addItem(new GridItem.Builder().setTitle(left).setText("Une nouvelle fonction dans")
                        .setImage(new CarIcon.Builder(IconCompat.createWithResource(getCarContext(),android.R.drawable.ic_menu_recent_history)).build()).build());
                }
            }
        }
        return new GridTemplate.Builder().setTitle(periods ? "Marchés à moins de 100 km" : "Couteau Suisse")
                .setHeaderAction(periods ? Action.BACK : Action.APP_ICON).setSingleList(list.build()).build();
    }
}
