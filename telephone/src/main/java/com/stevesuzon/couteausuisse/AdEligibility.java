package com.stevesuzon.couteausuisse;

final class AdEligibility {
    private AdEligibility() {}

    static boolean banner(Object authenticated, Object premium, Object admin) {
        return Boolean.TRUE.equals(authenticated) && Boolean.FALSE.equals(premium) && Boolean.FALSE.equals(admin);
    }
}
