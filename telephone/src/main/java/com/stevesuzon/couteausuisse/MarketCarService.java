package com.stevesuzon.couteausuisse;

import android.content.Intent;
import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

public final class MarketCarService extends CarAppService {
    @Override @NonNull public HostValidator createHostValidator() {
        return new HostValidator.Builder(this)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build();
    }

    @Override @NonNull public Session onCreateSession() {
        return new Session() {
            @Override @NonNull public Screen onCreateScreen(@NonNull Intent intent) {
                return new CarHomeScreen(getCarContext(), false);
            }
        };
    }
}
