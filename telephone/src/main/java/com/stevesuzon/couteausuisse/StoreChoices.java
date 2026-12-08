package com.stevesuzon.couteausuisse;

import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.ScreenManager;
import androidx.car.app.model.*;
import org.json.JSONArray;
import org.json.JSONObject;

final class StoreChoices extends Screen {
    private final JSONObject brands;
    private final String country;
    private int offset;
    StoreChoices(CarContext ctx,JSONObject brands,String country,int offset){
        super(ctx);this.brands=brands;this.country=country;this.offset=offset;
    }
    private Row row(String title,Runnable click){return new Row.Builder().setTitle(title).setOnClickListener(click::run).build();}
    @Override @NonNull public Template onGetTemplate(){
        ItemList.Builder list=new ItemList.Builder();ScreenManager screens=getCarContext().getCarService(ScreenManager.class);
        if(country==null){
            for(String cc:new String[]{"FR","BE"})if(brands!=null&&brands.has(cc))
                list.addItem(row(cc.equals("FR")?"France":"Belgique",()->screens.push(new StoreChoices(getCarContext(),brands,cc,0))));
        }else{
            JSONArray entries=brands.optJSONArray(country);
            if(entries!=null){
                for(int i=offset;i<Math.min(offset+4,entries.length());i++){
                    String brand=entries.optString(i);
                    list.addItem(row(brand,()->screens.push(new MarketCarScreen(getCarContext(),country,brand,brand))));
                }
                if(entries.length()>4)list.addItem(row(offset+4<entries.length()?"Autres enseignes":"Premières enseignes",()->{offset=offset+4<entries.length()?offset+4:0;invalidate();}));
            }
        }
        return new ListTemplate.Builder().setTitle(country==null?"Trouver un magasin pour déballer":"Choisir une enseigne").setHeaderAction(Action.BACK).setSingleList(list.build()).build();
    }
}
