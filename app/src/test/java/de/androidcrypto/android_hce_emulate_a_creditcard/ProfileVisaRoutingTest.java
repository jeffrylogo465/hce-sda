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

    /**
     * Discover's OTHER, legacy RID (A000000015, not A000000152 - the two
     * are genuinely distinct 5-byte RIDs, not one a prefix of the other -
     * see Brands.networkFromAid()'s own doc). apduservice.xml already
     * routes it (A0000000152001 and siblings) and Profiles.kernelFor()
     * already recognised it; forAid() did not, until now.
     */
    @Test
    public void legacyDiscoverRidAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A0000000152001"));
    }

    @Test
    public void dinersAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A0000003241010"));
    }

    @Test
    public void jcbPan_routesToVisa() {
        assertSame(visa(), Profiles.forPan("3500000000000003"));
    }

    @Test
    public void jcbAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A0000000651010"));
    }

    @Test
    public void unionPayPan_routesToVisa() {
        // "62" but not "622..." - the plain UnionPay range, not the
        // Discover co-brand one Brands.networkFromPan() carves out first.
        assertSame(visa(), Profiles.forPan("624000000000000"));
    }

    @Test
    public void unionPayAid_routesToVisa() {
        assertSame(visa(), Profiles.forAid("A000000333010101"));
    }

    /**
     * A genuinely unmatched network (Girocard - in MainActivity's AID
     * picker list, but not one of the six Profiles.forAid() now
     * recognises) must still return null - confirming this broadening has
     * a real edge, not "everything routes to Visa now."
     */
    @Test
    public void girocardAid_stillDoesNotRouteAnywhere() {
        assertNull(Profiles.forAid("A0000003591010"));
    }
}
