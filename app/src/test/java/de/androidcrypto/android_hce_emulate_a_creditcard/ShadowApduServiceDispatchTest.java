package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

/**
 * Pins the INS dispatch in ShadowApduService.processCommandApdu.
 *
 * Expected bytes are the service's current output for a fresh install with the
 * default profile (no key, so the application cryptogram is eight zero bytes).
 * Each test gets a fresh service and fresh SharedPreferences.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShadowApduServiceDispatchTest {

    private ShadowApduService svc;

    @Before
    public void setUp() {
        // Prefs caches its SharedPreferences in a static, which outlives the
        // per-test Robolectric application. Without this the ATC counter
        // carries over from one test to the next and the bytes depend on order.
        Prefs.reset(RuntimeEnvironment.getApplication());
        svc = Robolectric.buildService(ShadowApduService.class).create().get();
    }

    private byte[] send(String apduHex) {
        return svc.processCommandApdu(Hex.hex(apduHex), null);
    }

    private static byte[] sw(byte[] r) {
        return Arrays.copyOfRange(r, r.length - 2, r.length);
    }

    @Test
    public void select_ppse_returnsFciAnd9000() {
        assertEquals(
                "6F27840E325041592E5359532E4444463031A515BF0C1261104F07A00000000310108701019F2A01039000",
                Hex.toHex(send("00A404000E325041592E5359532E4444463031")));
    }

    /**
     * FINDING 7: 9F27 is now 80 (ARQC) rather than 40 (TC) even with no
     * key - see Profiles.gpoVisa()'s own doc.
     */
    @Test
    public void gpo_returnsFormat2TemplateAnd9000() {
        assertEquals(
                "772D820258009404080101009F260800000000000000009F2701809F3602001C"
                        + "9F1007060112000000009F6C0230809000",
                Hex.toHex(send("80A8000002830000")));
    }

    /**
     * Pins syntheticRecord()'s byte-exact shape, including 9F4A=82 (the
     * SDA tag list, matching a real Mastercard M/Chip card dump) added for
     * the register run's ODA-probe cell - see that method's own doc for
     * why 82, and why the key-chain group moved to keyChainRecord()
     * instead of living here.
     */
    @Test
    public void readRecord_returnsRecordAnd9000() {
        assertEquals(
                "7081939F420208405F24033112015F25032511015A0841111111111111115F3401019F0702FFC0"
                        + "9F08020002"
                        + "8C159F02069F03069F1A0295055F2A029A039C019F37048D18"
                        + "9F02069F03069F1A0295055F2A029A039C019F37049F34038E0C"
                        + "00000000" + "00000000" + "5E071F039F0D05B4508400009F0E0500000000009F0F05"
                        + "B4708480005F28020840570C4111111111111111D31122019000",
                Hex.toHex(send("00B2010C00")));
    }

    /**
     * Pins keyChainRecord()'s byte-exact shape (SFI 2 rec 1) - the
     * placeholder issuer-key/SDA-signature group the register run's
     * ODA-probe cell keeps separate from syntheticRecord(), matching the
     * real card dump's own split. Sent directly, same as the SFI 1 test
     * above: readRecord() has no AFL gate of its own, that gate lives
     * earlier in dispatch and only applies once a GPO has run.
     *
     * 8F=FA and the 90/92/93 lengths (144/4/112 bytes) match the real
     * card dump exactly, not an arbitrary placeholder shape - see
     * keyChainRecord()'s own doc for why a wrong index or a short
     * cert/signature would fail for a different reason than the one
     * this cell is isolating for.
     */
    @Test
    public void readRecord_sfi2_returnsKeyChainRecordAnd9000() {
        assertEquals(
                "7082011" + "28F01FA9F32010392040001020390819000010203040506"
                        + "0708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F202122232425"
                        + "262728292A2B2C2D2E2F303132333435363738393A3B3C3D3E3F4041424344"
                        + "45464748494A4B4C4D4E4F505152535455565758595A5B5C5D5E5F60616263"
                        + "6465666768696A6B6C6D6E6F707172737475767778797A7B7C7D7E7F808182"
                        + "838485868788898A8B8C8D8E8F9370000102030405060708090A0B0C0D0E0F"
                        + "101112131415161718191A1B1C1D1E1F202122232425262728292A2B2C2D2E"
                        + "2F303132333435363738393A3B3C3D3E3F404142434445464748494A4B4C4D"
                        + "4E4F505152535455565758595A5B5C5D5E5F606162636465666768696A6B6C"
                        + "6D6E6F" + "9000",
                Hex.toHex(send("00B2011400")));
    }

    /** Terminal-side CVM rule walk for the amount conditions 06/07, plus the unconditional 03 fallback. */
    private static String cvmChosen(String list, long amount) {
        long x = Long.parseLong(list.substring(0, 8), 16);
        long y = Long.parseLong(list.substring(8, 16), 16);
        for (int i = 16; i < list.length(); i += 4) {
            int method = Integer.parseInt(list.substring(i, i + 2), 16) & 0x3F;
            int cond = Integer.parseInt(list.substring(i + 2, i + 4), 16);
            boolean hit = cond == 0x03 || (cond == 0x06 && amount < x) || (cond == 0x07 && amount > y);
            if (hit) return String.format("%02X", method);
        }
        return "none";
    }

    /**
     * F02 (see ShadowApduService.CVMLIST): X and Y are both 0, so the old
     * amount-gated under-X/over-Y split no longer applies - any positive
     * amount hits rule 1 (CDCVM, condition 0x07 "over Y") unconditionally,
     * and only an exact 0 falls through to rule 2 (no CVM, condition 0x03,
     * the unconditional fallback).
     *
     * cvmChosen()'s "& 0x3F" strips bit 0x40 along with the continue bit,
     * so it cannot distinguish 0x5E from 0x1E by itself - this test checks
     * the served byte (0x5E) directly instead of trusting that helper to
     * tell CDCVM apart from signature.
     */
    @Test
    public void cvmList_isCdcvmFirst_noAmountGateLeft() {
        String rec = Hex.toHex(send("00B2010C00"));
        int at = rec.indexOf("8E0C") + 4;
        String list = rec.substring(at, at + 24);
        assertEquals("00000000000000005E071F03", list);
        assertEquals("1E", cvmChosen(list, 1));    // decodes to the same 6-bit code as signature -
        assertEquals("1E", cvmChosen(list, 1000)); // see the class doc above; this helper can't tell them apart.
        assertEquals("1F", cvmChosen(list, 0));     // Y==0, so "over Y" does not catch exactly 0 - falls to rule 2.

        // Rule 1 is 5E, not 1E: bit 0x40 is set, same bit the old F02-era
        // comment on CVMLIST named explicitly.
        int rule1At = 16;
        assertEquals("5E", list.substring(rule1At, rule1At + 2));
    }

    /**
     * Baseline, not new behaviour: a typed, shape-valid "cvmlist" box wins
     * over CVMLIST - cvmBox()'s own contract. Documented here so
     * readRecord_bypass_forces8EToCvmlist_ignoringTheTypedBox() below has
     * something to contrast against in the same file.
     */
    @Test
    public void readRecord_typedCvmlistBox_isHonoured() {
        // 16 for the amounts (X=Y=0) plus two 2-byte rules (1E03 signature
        // always, 1F03 no-CVM always) - 24 hex chars, cvmBox()'s own shape
        // check (>=20, and a whole number of 4-char rules past the first
        // 16) passes.
        String typed = "0000000000000000" + "1E031F03";
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_cvmlist", typed).commit();

        String rec = Hex.toHex(send("00B2010C00"));
        int at = rec.indexOf("8E0C") + 4;
        assertEquals(typed, rec.substring(at, at + typed.length()));
    }

    /**
     * isBypass(): forces 8E to CVMLIST outright, ignoring a typed
     * "cvmlist" box even when that box is shape-valid and would normally
     * be honoured (see the test just above) - see isBypass()'s own doc.
     * 9F0D/9F0E/9F0F need no equivalent assertion: syntheticRecord()
     * already serves them as unconditional zeros regardless of this box.
     */
    @Test
    public void readRecord_bypass_forces8EToCvmlist_ignoringTheTypedBox() {
        // Same shape-valid shape as the test above, deliberately different
        // content (0203 online PIN, not 1E03 signature) so a test failure
        // that served the typed box instead would be visibly distinguishable
        // from one that served CVMLIST correctly.
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_cvmlist", "000000000000000002031F03")
                .putString("card0_bypass", "1")
                .commit();

        String rec = Hex.toHex(send("00B2010C00"));
        int at = rec.indexOf("8E0C") + 4;
        assertEquals("the typed box must be ignored outright, not merged with it",
                "00000000000000005E071F03", rec.substring(at, at + 24));
    }

    @Test
    public void readRecord_missingRecord_returns6A83() {
        assertEquals("6A83", Hex.toHex(send("00B20000")));
    }

    @Test
    public void generateAc_returnsFormat2TemplateAnd9000() {
        assertEquals(
                "771E9F100706010A03A000009F260800000000000000009F2701009F3602001C9000",
                Hex.toHex(send("80AE00000000")));
    }

    @Test
    public void computeCryptographicChecksum_withoutRecordRead_returns6985() {
        assertEquals("6985", Hex.toHex(send("802A8E8004000000000000")));
    }

    @Test
    public void computeCryptographicChecksum_afterRecordRead_returnsCccTemplate() {
        send("00B2010C00");
        assertEquals("770A9F610200009F3602001C9000",
                Hex.toHex(send("802A8E8004000000000000")));
    }

    private static final String SELECT_PPSE = "00A404000E325041592E5359532E4444463031";
    private static final String SELECT_AID = "00A4040007A000000003101000";
    private static final String GPO = "80A8000002830000";
    // The default GPO advertises one AFL entry, 08010100: SFI 1, record 1 only.
    private static final String READ_SFI1_REC1 = "00B2010C00";
    private static final String READ_SFI1_REC2 = "00B2020C00";
    private static final String CCC = "802A8E8004000000000000";

    @Test
    public void transaction_happyPath_everyStepSucceeds() {
        assertEquals("9000", Hex.toHex(sw(send(SELECT_PPSE))));
        assertEquals("9000", Hex.toHex(sw(send(SELECT_AID))));
        assertEquals("9000", Hex.toHex(sw(send(GPO))));
        // The AFL in that GPO is a single record.
        assertEquals("9000", Hex.toHex(sw(send(READ_SFI1_REC1))));
        assertEquals("9000", Hex.toHex(sw(send(CCC))));
    }

    @Test
    public void computeCryptographicChecksum_beforeGpo_returns6985() {
        send(SELECT_PPSE);
        send(SELECT_AID);
        assertEquals("6985", Hex.toHex(send(CCC)));
    }

    @Test
    public void readRecord_outsideAfl_returns6A83() {
        send(SELECT_PPSE);
        send(SELECT_AID);
        send(GPO);
        assertEquals("6A83", Hex.toHex(send(READ_SFI1_REC2)));
    }

    @Test
    public void selectSecondAid_clearsState_computeCryptographicChecksumReturns6985() {
        send(SELECT_PPSE);
        send(SELECT_AID);
        send(GPO);
        send(READ_SFI1_REC1);
        assertEquals("9000", Hex.toHex(sw(send(CCC))));

        send(SELECT_AID);
        assertEquals("6985", Hex.toHex(send(CCC)));
    }

    @Test
    public void getData_unknownTag_returns6A88() {
        assertEquals("6A88", Hex.toHex(send("80CA9F1700")));
    }

    @Test
    public void verify_returns9000() {
        assertEquals("9000", Hex.toHex(send("0020000800")));
    }

    @Test
    public void getChallenge_returnsEightBytesAnd9000() {
        byte[] r = send("0084000008");
        assertEquals(10, r.length);
        assertArrayEquals(Hex.hex("9000"), sw(r));
    }

    @Test
    public void unknownIns_returnsUnsupported6D00() {
        assertEquals("6D00", Hex.toHex(send("00FF000000")));
    }

    @Test
    public void tooShortApdu_returnsMalformed6700() {
        assertEquals("6700", Hex.toHex(send("80A8")));
    }

    @Test
    public void knownInsWithEmptyOrTruncatedData_doesNotThrow() {
        // Header only, then header plus a Lc that promises more than is there.
        String[] apdus = {
                "00A40400", "00A4040002AA",
                "80A80000", "80A80000028300",
                "00B20000", "00B2010C",
                "80AE0000", "80AE000002",
                "802A0000", "802A8E80", "802A8E8004",
                "80CA0000", "80CA9F17",
                "00200000", "00840000"};
        for (String a : apdus) {
            byte[] r = send(a);
            assertNotNull(a, r);
            assertTrue(a + " too short: " + Hex.toHex(r), r.length >= 2);
            // 6F00 is the catch-all for an exception swallowed inside the service.
            assertTrue(a + " hit the catch-all: " + Hex.toHex(r),
                    !Arrays.equals(sw(r), Hex.hex("6F00")));
        }
    }
}
