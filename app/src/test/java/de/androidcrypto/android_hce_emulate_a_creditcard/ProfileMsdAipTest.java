package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Profiles.AIP_MSD: the one shared "claim nothing" MSD AIP (00 00), now the
 * single source of truth every network's MSD path reads instead of its own
 * brand-specific literal - the former AIP_MC_MSD (58 40, deleted from
 * ShadowApduService), ProfileVisa's own msdAip() literal (18 80) and
 * ProfileAmex's own AIP constant (18 80, used for its one and only gpo()
 * too, not just an MSD-specific override).
 *
 * Pure JUnit, no Robolectric: CardProfile.msdAip()/gpo() touch no Android
 * type, same reasoning as EmvTest's own doc. Mastercard is NOT covered here
 * - its live MSD builder (ShadowApduService.mastercardMsdGpo()) reads
 * Profiles.AIP_MSD directly rather than through CardProfile.msdAip(), and
 * is pinned instead in ShadowApduServicePpseTest
 * (mastercardMsdGpo_isFormat2WithAFLPointingAtSfi1Rec1_byteExact), which
 * needs Robolectric to drive a real tap.
 */
public class ProfileMsdAipTest {

    @Test
    public void sharedConstantIsClaimNothing() {
        assertEquals("0000", Profiles.AIP_MSD);
    }

    @Test
    public void visaMsdAipReadsTheSharedConstant() {
        assertEquals(Profiles.AIP_MSD, new ProfileVisa().msdAip());
    }

    /**
     * Amex has only one mode - mag-stripe by nature (msd()==true) - so this
     * is not an MSD-specific override the way Visa's is: it is the AIP
     * Amex's one and only gpo() actually serves.
     */
    @Test
    public void amexMsdAipReadsTheSharedConstant() {
        assertEquals(Profiles.AIP_MSD, new ProfileAmex().msdAip());
    }

    /**
     * ProfileAmex.gpo(): format 1, raw AIP||AFL, no inner TLVs -
     * Profiles.gpoAmex()'s own shape. Byte-exact end to end, not just the
     * AIP substring, so a future edit to gpoAmex()'s own framing cannot
     * drift unnoticed from what this profile actually serves. atc is
     * passed through but gpoAmex() never reads it - any value is safe here.
     */
    @Test
    public void amexGpo_servesAipMsdInFormat1_byteExact() {
        assertEquals("80A80000=80060000080101009000",
                new ProfileAmex().gpo("0001", null));
    }
}
