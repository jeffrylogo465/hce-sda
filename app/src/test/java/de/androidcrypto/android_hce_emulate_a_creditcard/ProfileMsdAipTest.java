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

    /**
     * CardProfile.msdScript()'s default: the dump-replay GPO line used to
     * carry the literal 1880 inline (missed when AIP_MSD was introduced,
     * since this is a whole pre-built script line, not an obvious msdAip()
     * call site). Visa and Amex share this default - neither overrides it -
     * so one byte-exact pin here covers both; the CCC line (80AE, 9F61 CSC
     * + 9F36 ATC in a 77) is unaffected by the AIP_MSD move and pinned
     * alongside it so a future edit cannot drift the two apart.
     */
    @Test
    public void visaMsdScript_servesAipMsdInFormat1PlusCcc_byteExact() {
        assertEquals("80A80000=80060000080101009000\n"
                        + "80AE=770A9F610212349F360200019000",
                new ProfileVisa().msdScript("1234", "0001"));
    }

    /** Same shared default as Visa's own - see that test's own doc. */
    @Test
    public void amexMsdScript_servesAipMsdInFormat1PlusCcc_byteExact() {
        assertEquals("80A80000=80060000080101009000\n"
                        + "80AE=770A9F610212349F360200019000",
                new ProfileAmex().msdScript("1234", "0001"));
    }

    /**
     * ProfileVisa.msdRecord(): already bare 70{57} - no 8E, no bitmaps, no
     * UDOL - "Visa defines no bitmaps and no UDOL for mag-stripe" (see its
     * own doc). This commit does not change this method at all; pinned
     * here so the Visa family's "record = 70 containing 57 only" shape is
     * byte-exact-verified rather than merely asserted true by inspection.
     */
    @Test
    public void visaMsdRecord_isBare70Wrapping57Only_byteExact() {
        assertEquals("700E570C4111111111111111D2512201",
                new ProfileVisa().msdRecord("4111111111111111", "2512", "201", ""));
    }

    /**
     * ProfileAmex.msdRecord(): stripped from 70{57,9F62,9F63,9F69/9F6A,9F6E}
     * down to the same bare 70{57} shape Visa already had - the Visa
     * family's MSD record applied to Amex too. UNVERIFIED AGAINST A REAL
     * AMEX TERMINAL: this profile's own previous doc called the UDOL (9F69)
     * mandatory for the terminal to ever send COMPUTE CRYPTOGRAPHIC
     * CHECKSUM - see msdRecord()'s own doc for what to try first if a tap
     * drops right after READ RECORD now (9F6B, not reverting 57 itself).
     */
    @Test
    public void amexMsdRecord_isBare70Wrapping57Only_byteExact() {
        assertEquals("700E570C340000000000009D25122010",
                new ProfileAmex().msdRecord("340000000000009", "2512", "201", "0"));
    }
}
