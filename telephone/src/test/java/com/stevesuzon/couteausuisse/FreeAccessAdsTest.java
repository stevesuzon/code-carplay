package com.stevesuzon.couteausuisse;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class FreeAccessAdsTest {
    @Test public void showsAdsOnlyForVerifiedFreeAccounts() {
        assertTrue(AdEligibility.banner(true,false,false));
        assertFalse(AdEligibility.banner(true,true,false));
        assertFalse(AdEligibility.banner(true,false,true));
        assertFalse(AdEligibility.banner(false,false,false));
        assertFalse(AdEligibility.banner(true,null,false));
        assertFalse(AdEligibility.banner(true,"false",false));
    }
}
