package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/**
 * There is no dedicated CardProfile for Discover/Diners or JCB/UnionPay -
 * Profiles.ALL has only Mastercard, Visa and Amex. MSD parity for those four
 * networks is achieved by routing their PANs/AIDs to the existing
 * ProfileVisa instead of writing four near-identical new classes: the same
 * gpo()/msdRecord()/msdScript() that already serve Visa now serve them too.
 *
 * Pure JUnit - Profiles.forPan()/forAid() touch no Android type.
 */
public class ProfileVisaRoutingTest {

    private static CardProfile visa() {
        CardProfile p = Profiles.byName("VISA");
        return p;
    }

    @Test
    public void discoverPan_routesToVisa() {
        // 6011-prefixed Discover PAN.
        assertSame(visa(), Profiles.forPan("6011000000000004"));
    }

    @Test
    public void discoverCoBrandRange622_routesToVisa() {
        // The 622126-622925 Discover co-brand range - Brands.networkFromPan()'s
        // own "622 before bare 62" fix is what this depends on, not a rule
        // re-derived here.
        assertSame(visa(), Profiles.forPan("6221260000000000"));
    }

    @Test
    public void dinersPan_routesToVisa() {
        assertSame(visa(), Profiles.forPan("36000000000008"));
    }

    @Test
    public void discoverAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A0000001523010"));
    }

    @Test
    public void dinersAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A0000003241010"));
    }

    /**
     * UnionPay is NOT yet routed - that is the next commit in this series,
     * not this one. Pinned here so a premature broadening of
     * ProfileVisa.matches()/matchesAid() (or a regression that
     * accidentally narrows it) is caught by a failing assertion on the
     * right side, in the commit that actually changes this.
     */
    @Test
    public void unionPayPan_stillDoesNotRouteToVisaYet() {
        CardProfile p = Profiles.forPan("624000000000000");
        assertNull("UnionPay routing is a later commit, not this one", p);
    }
}
