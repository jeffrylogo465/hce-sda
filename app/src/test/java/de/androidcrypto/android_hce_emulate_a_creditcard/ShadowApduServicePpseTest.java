package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * The tap that never leaves the PPSE: a real terminal selects the PPSE, reads
 * the directory, and never selects an AID. dumpsys nfc on the live tap shows
 * routing and the preferred service are both fine, so the only thing left for
 * the terminal to reject is the directory FCI itself.
 *
 * buildPpse() takes two paths: a captured PPSE is replayed close to verbatim,
 * a generated one is built from the active AID. The generated path has always
 * produced one bounded entry (see ShadowApduServiceDispatchTest's pinned
 * bytes) and EXTRA_AIDS is off, so these tests pin the other path: a captured
 * PPSE is validated the same way patchFci() already validates a captured FCI
 * (truncation falls back to generated) plus two checks that only a bad capture
 * can fail - too many entries, or the PPSE's own AID listed as an application.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShadowApduServicePpseTest {

    private static final String PPSE_NAME = "325041592E5359532E4444463031";
    private static final String SELECT_PPSE = "00A404000E" + PPSE_NAME;
    private static final String SELECT_AFFFFFFFFF1234 = "00A4040007AFFFFFFFFF1234";
    private static final String SELECT_A0000000041010 = "00A4040007A0000000041010";

    private ShadowApduService svc;

    @Before
    public void setUp() {
        Prefs.reset(RuntimeEnvironment.getApplication());
    }

    private void start() {
        svc = Robolectric.buildService(ShadowApduService.class).create().get();
    }

    private String send(String apduHex) {
        return Hex.toHex(svc.processCommandApdu(Hex.hex(apduHex), null));
    }

    private void putCapturedPpse(String hex) {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_cap_rawppse", hex).commit();
    }

    /**
     * Every profile arms its own default script - PPSE, FCI, GPO - which
     * answers the PPSE select before buildPpse() ever runs (scriptMatch() is
     * checked ahead of select() in processCommandApdu). A capture is only
     * reachable once that default is out of the way, exactly as it would be
     * for a real user who has typed anything at all into the script box -
     * useScript() then reads the box's own lines, not the profile default.
     */
    private void disableDefaultProfileScript() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_script", "# no script armed").commit();
    }

    // ---- tiny BER-TLV reader, independent of ShadowApduService's own, so the
    // ---- test does not share a bug with the code it is checking ----

    private static int[] readTlv(byte[] b, int pos, int[] tagOut, int[] lenOut) {
        int tag = b[pos++] & 0xFF;
        if ((tag & 0x1F) == 0x1F) {
            int next;
            do {
                next = b[pos++] & 0xFF;
                tag = (tag << 8) | next;
            } while ((next & 0x80) != 0);
        }
        int len = b[pos++] & 0xFF;
        if ((len & 0x80) != 0) {
            int n = len & 0x7F, v = 0;
            for (int k = 0; k < n; k++) v = (v << 8) | (b[pos++] & 0xFF);
            len = v;
        }
        tagOut[0] = tag;
        lenOut[0] = len;
        return new int[]{pos};
    }

    /** Every 4F found anywhere under a 61 entry, walking the whole directory. */
    private static List<String> entryAids(byte[] ppse) {
        List<String> aids = new ArrayList<>();
        collectEntries(ppse, 0, ppse.length, aids);
        return aids;
    }

    private static void collectEntries(byte[] b, int from, int to, List<String> aids) {
        int i = from;
        while (i < to) {
            int[] tagOut = new int[1], lenOut = new int[1];
            int bodyPos = readTlv(b, i, tagOut, lenOut)[0];
            int tag = tagOut[0], len = lenOut[0];
            if (bodyPos + len > to) return;

            if (tag == 0x61) {
                int j = bodyPos, end = bodyPos + len;
                while (j < end) {
                    int[] t2 = new int[1], l2 = new int[1];
                    int v2 = readTlv(b, j, t2, l2)[0];
                    if (v2 + l2[0] > end) break;
                    if (t2[0] == 0x4F) {
                        aids.add(Hex.toHex(java.util.Arrays.copyOfRange(b, v2, v2 + l2[0])));
                    }
                    j = v2 + l2[0];
                }
            } else if (tag == 0xA5 || tag == 0xBF0C || tag == 0x6F) {
                collectEntries(b, bodyPos, bodyPos + len, aids);
            }
            i = bodyPos + len;
        }
    }

    private static String stripSw(String rHex) {
        return rHex.substring(0, rHex.length() - 4);
    }

    @Test
    public void generatedDirectory_isBoundedAndNeverListsThePpseAidItself() {
        disableDefaultProfileScript();
        start();
        String r = send(SELECT_PPSE);
        assertTrue("PPSE select must end 9000: " + r, r.endsWith("9000"));

        List<String> aids = entryAids(Hex.hex(stripSw(r)));
        assertFalse("generated directory has no entries", aids.isEmpty());
        assertTrue("generated directory has " + aids.size()
                        + " entries, more than a real card would (<=3)",
                aids.size() <= 3);
        for (String a : aids) {
            assertFalse("generated directory lists the PPSE's own AID as an app",
                    a.equalsIgnoreCase(PPSE_NAME));
        }
    }

    @Test
    public void capturedDirectory_tooManyEntries_fallsBackToGenerated() {
        // Five applications in one directory - a real card lists one to three.
        putCapturedPpse("6F4C840E325041592E5359532E4444463031A53ABF0C37"
                + "61094F07A000000003101061094F07A000000003101161094F07A0000000031012"
                + "61094F07A000000003101361094F07A0000000031014");
        disableDefaultProfileScript();
        start();
        String r = send(SELECT_PPSE);
        assertTrue(r.endsWith("9000"));

        List<String> aids = entryAids(Hex.hex(stripSw(r)));
        assertTrue("fallback directory should be bounded like the generated one",
                aids.size() <= 3);
        // It fell back to the generated single-AID directory, not the 5-entry capture.
        assertFalse(aids.contains("A0000000031011"));
    }

    @Test
    public void capturedDirectory_listsThePpseAidAsAnApp_fallsBackToGenerated() {
        // One entry, but its 4F is the PPSE's own name - the directory selecting
        // itself as if it were an application.
        putCapturedPpse("6F27840E325041592E5359532E4444463031A515BF0C12"
                + "61104F0E325041592E5359532E4444463031");
        disableDefaultProfileScript();
        start();
        String r = send(SELECT_PPSE);
        assertTrue(r.endsWith("9000"));

        List<String> aids = entryAids(Hex.hex(stripSw(r)));
        for (String a : aids) {
            assertFalse("fallback directory must not list the PPSE AID either",
                    a.equalsIgnoreCase(PPSE_NAME));
        }
    }

    @Test
    public void capturedDirectory_outerLengthOverruns_fallsBackToGenerated() {
        // 6F claims 0x7F (127) bytes of content but only ~74 actually follow -
        // the same truncation patchFci() already guards against for the FCI.
        putCapturedPpse("6F7F840E325041592E5359532E4444463031A53ABF0C37"
                + "61094F07A000000003101061094F07A000000003101161094F07A0000000031012"
                + "61094F07A000000003101361094F07A0000000031014");
        disableDefaultProfileScript();
        start();
        String r = send(SELECT_PPSE);
        assertTrue("a malformed capture must still answer 9000 with the generated "
                + "directory, not malfunction: " + r, r.endsWith("9000"));

        List<String> aids = entryAids(Hex.hex(stripSw(r)));
        assertTrue(aids.size() <= 3);
    }

    @Test
    public void capturedDirectory_wellFormedSingleEntry_isServedAsCaptured() {
        // A legitimate one-application capture must still be trusted verbatim -
        // the fix tightens validation, it does not stop honouring a good capture.
        String good = "6F20840E325041592E5359532E4444463031A50EBF0C0B"
                + "61094F07A0000000041010";
        putCapturedPpse(good);
        disableDefaultProfileScript();
        start();
        String r = send(SELECT_PPSE);
        assertEquals(good + "9000", r);
    }

    @Test
    public void selectAffffffffff1234_stillSucceedsAfterPpseSelect() {
        start();
        send(SELECT_PPSE);
        assertTrue(send(SELECT_AFFFFFFFFF1234).endsWith("9000"));
    }

    @Test
    public void selectA0000000041010_stillSucceedsAfterPpseSelect() {
        start();
        send(SELECT_PPSE);
        assertTrue(send(SELECT_A0000000041010).endsWith("9000"));
    }

    // ---- honest AID rejection: select() answers only what it actually is ----

    private void setProfile(String name) {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_profile", name).commit();
    }

    /**
     * Each profile's own default AID still selects clean once its canned
     * script is disarmed (disableDefaultProfileScript()) and select() itself
     * has to answer it - not a regression from the new rejection below.
     */
    @Test
    public void eachProfileAid_stillSelectsCleanThroughSelect() {
        disableDefaultProfileScript();
        setProfile("MASTERCARD");
        start();
        send(SELECT_PPSE);
        assertTrue(send(SELECT_A0000000041010).endsWith("9000"));

        disableDefaultProfileScript();
        setProfile("VISA");
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040007A0000000031010").endsWith("9000"));

        disableDefaultProfileScript();
        setProfile("AMEX");
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040006A00000002501").endsWith("9000"));
    }

    /**
     * JCB's AID is declared in apduservice.xml's own aid-group, and
     * ProfileVisa.matchesAid() now recognises it too (Brands.networkFromAid()
     * -> JCB) - the same MSD-parity routing Discover/Diners already got.
     * select() must answer 9000, not 6A82: this is no longer an AID the
     * app merely routes but does not emulate.
     *
     * RENAMED from unknownAid_jcb_isRejectedNotFabricated, which this
     * replaces outright rather than sitting alongside - the old assertion
     * (6A82) is exactly what this commit changes, not a case that still
     * holds for some other AID.
     */
    @Test
    public void jcbAid_isNowAnsweredByVisa_notRejected() {
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040007A0000000651010").endsWith("9000"));
    }

    /**
     * Discover's OTHER, legacy RID (A000000015, distinct from the modern
     * A000000152 just above - see Brands.networkFromAid()'s own doc).
     * apduservice.xml already routes A0000000152001 and its siblings here;
     * Profiles.forAid() did not recognise the RID until now.
     */
    @Test
    public void legacyDiscoverRidAid_isNowAnsweredByVisa_notRejected() {
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040007A0000000152001").endsWith("9000"));
    }

    /**
     * The honest-rejection path itself, now that both of this test class's
     * former "unknown AID" examples (JCB, and Discover in the previous
     * commit) have moved to Visa's own matchesAid() and no longer exercise
     * it: Girocard's AID is in MainActivity's AID picker list but belongs
     * to none of the six networks Profiles.forAid() now recognises
     * (Mastercard/Visa/Amex/Discover/Diners/JCB/UnionPay), so select() must
     * still 6A82 it rather than fabricate an FCI.
     */
    @Test
    public void unknownAid_girocard_isStillRejectedNotFabricated() {
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040007A0000003591010").endsWith("6A82"));
    }

    /**
     * Discover's AID is also declared in apduservice.xml's own aid-group,
     * but UNLIKE JCB above, ProfileVisa.matchesAid() now recognises it
     * (Brands.networkFromAid() -> DISCOVER) - no separate CardProfile, this
     * PAN/AID family runs Visa's own code end to end. select() must answer
     * 9000, not 6A82 - a real Discover AID this app now actually emulates,
     * not an honest rejection of one it does not.
     */
    @Test
    public void discoverAid_isNowAnsweredByVisa_notRejected() {
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        assertTrue(send("00A4040007A0000001523010").endsWith("9000"));
    }

    // ---- F01: the synthetic GPO branch must clear ODA bits too ----

    /**
     * A typed/boxed AIP with SDA(0x40)/DDA(0x20)/Issuer Auth(0x04)/CDA(0x01)
     * all set must come back with all four cleared and CV(0x10)/TRM(0x08)
     * untouched - Emv.clearOda()'s mask is now 0x65, not 0x61, so this
     * branch and the captured-replay branch (gpo()'s line 2248) agree on
     * what "cleared" means. This engine has no cert chain, no CA key and no
     * way to get an ARPC, so claiming any of the four bought nothing but a
     * failed ODA attempt on a real terminal.
     */
    @Test
    public void syntheticGpo_clearsOdaBitsOnATypedAip_keepsCvAndTrm() {
        // 0x7D = 0111_1101: SDA/DDA/IssuerAuth/CDA (0x40/0x20/0x04/0x01) set,
        // plus CV/TRM (0x10/0x08) also set, so the test can tell "cleared"
        // from "never there in the first place".
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_aip", "7D00").commit();
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));

        int at = gpo.indexOf("8202") + 4;
        String aip = gpo.substring(at, at + 4);
        int b1 = Integer.parseInt(aip.substring(0, 2), 16);

        assertEquals("SDA bit must be cleared", 0, b1 & 0x40);
        assertEquals("DDA bit must be cleared", 0, b1 & 0x20);
        assertEquals("Issuer Authentication bit must be cleared", 0, b1 & 0x04);
        assertEquals("CDA bit must be cleared", 0, b1 & 0x01);
        assertEquals("CV bit must survive", 0x10, b1 & 0x10);
        assertEquals("TRM bit must survive", 0x08, b1 & 0x08);
        // F02: gpo() now also ORs in Emv.AIP_CDCVM unconditionally in the
        // non-MSD case, so 0x18's survivors pick up 0x02 too - see F02's own
        // test just below for that bit in isolation.
        assertEquals("0x1A00 - 0x18 survivors plus F02's CDCVM bit", "1A00", aip);
    }

    /**
     * F02. The typed AIP has every ODA bit set and CDCVM clear, same shape
     * as the test above - clearOda() must still clear the four ODA bits
     * (its mask, ~0x65, does not even cover 0x02), and separately gpo()
     * must now OR in Emv.AIP_CDCVM. Both are checked on the SAME served
     * byte so one cannot mask a regression in the other. The READ RECORD
     * that follows checks the served CVMLIST is the new CDCVM-first list,
     * not the old signature-bearing one.
     */
    @Test
    public void syntheticGpo_setsCdcvmBit_andServesTheCdcvmFirstCvmList() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_aip", "7D00").commit();
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));

        int at = gpo.indexOf("8202") + 4;
        String aip = gpo.substring(at, at + 4);
        int b1 = Integer.parseInt(aip.substring(0, 2), 16);

        assertEquals("SDA bit must still be cleared", 0, b1 & 0x40);
        assertEquals("DDA bit must still be cleared", 0, b1 & 0x20);
        assertEquals("Issuer Authentication bit must still be cleared", 0, b1 & 0x04);
        assertEquals("CDA bit must still be cleared", 0, b1 & 0x01);
        assertEquals("CDCVM bit must be set", Emv.AIP_CDCVM, b1 & Emv.AIP_CDCVM);
        assertEquals("0x1A00 exactly - 0x18 survivors plus CDCVM", "1A00", aip);

        String rec = send("00B2010C00");
        int rAt = rec.indexOf("8E0C") + 4;
        String list = rec.substring(rAt, rAt + 24);
        assertEquals("00000000000000005E071F03", list);
    }

    /**
     * F02, the captured-replay branch's half of the same fix: a captured
     * GPO (card0_cap_rawgpo) with CDCVM clear must come back with it set,
     * through the same Emv.setCdcvm() the synthetic branch above now also
     * calls - one behaviour for both paths, the same argument F01 already
     * established for clearOda().
     */
    @Test
    public void capturedGpoReplay_setsCdcvmBitToo() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_cap_rawgpo", "770F82027D009404080101009F36020001").commit();
        disableDefaultProfileScript();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));

        int at = gpo.indexOf("8202") + 4;
        String aip = gpo.substring(at, at + 4);
        int b1 = Integer.parseInt(aip.substring(0, 2), 16);

        assertEquals("SDA bit must still be cleared", 0, b1 & 0x40);
        assertEquals("DDA bit must still be cleared", 0, b1 & 0x20);
        assertEquals("CDA bit must still be cleared", 0, b1 & 0x01);
        assertEquals("CDCVM bit must be set", Emv.AIP_CDCVM, b1 & Emv.AIP_CDCVM);
        assertEquals("0x1A00 - 0x18 survivors plus the CDCVM bit", "1A00", aip);
    }

    // ---- term-new6.log fix: the scripted Mastercard GPO is built, not replayed ----

    /**
     * A real Mastercard contactless kernel reads the AIP right after GPO and,
     * with every ODA bit clear, judged this card offered no CAM at all and
     * ended the tap there - before a single READ RECORD (term-new6.log).
     * The default profile script's canned GPO line for Mastercard's shape
     * (format 2, no AC yet) is no longer served verbatim:
     * mastercardGpoFromCard() builds 82/94 fresh instead, and this is
     * what a terminal receives with the default script still armed - no
     * disableDefaultProfileScript() here, unlike the synthetic-branch tests
     * above.
     *
     * NO ODA BIT IS CLAIMED. The register run that reached GENERATE AC with
     * AIP_MC at 1800 (no ODA bit at all) got a printed receipt: DECLINED,
     * TVR byte 1 = 80 (ODA not performed, because this card claimed none).
     * That closed the GPO-stall question (9F6B was the other variable
     * isolated there) and opened another one - a terminal that forces
     * online when ODA is not performed cannot approve a dummy-key offline
     * tap regardless of what else is right. AIP_MC briefly claimed SDA
     * (5880, a real Mastercard M/Chip card dump's own shape) to try to fix
     * that, but that SDA claim is anchored at keyChainRecord()'s 8F=FA, a
     * CA index no real terminal holds - a kernel can abort on the
     * unrecognised CA before GENERATE AC, which is worse than claiming no
     * CAM at all. AIP_MC is back to 1880 (CV + TRM, byte 2 the EMV-mode bit
     * 0x80 - NOT the 0x00 an earlier pass left it at: byte 2 clear makes
     * Mastercard's kernel drop to MSD regardless of byte 1, which is the
     * exact 1A00 configuration that stalled four taps running before the
     * register run that finally reached GENERATE AC). setCdcvm() still
     * runs on top, so the served AIP is 1A80: byte 1 CV + TRM + CDCVM
     * (0x1A), byte 2 the EMV-mode bit (0x80). TVR byte 1 is expected to
     * clear 0x80 (ODA not performed) on the next receipt, same as the 1800
     * register run, but this time reaching GENERATE AC rather than risking
     * a CA-index abort at ODA. See Profiles.AIP_MC's own doc for the full
     * history.
     *
     * 94 (AFL) is now TWO entries: 08010101 (SFI 1 rec 1, claimed for
     * offline data authentication, matching the SDA bit above) and
     * 10010100 (SFI 2 rec 1, NOT claimed - keyChainRecord(), kept
     * separate from the record the SDA signature actually covers, same
     * split the real card dump uses). The non-spec appended-AID-list tail
     * stays dropped - no tap ever showed a kernel reading past the first
     * 4 bytes of a single entry, so that probe bought nothing and stays
     * gone; this is a genuine second entry, not that tail reintroduced.
     *
     * 9F6B stays OUT of this GPO. 7a74a93 added it, 0ad3dea dropped it when
     * byte 2 went to 0x40 ("MSD track 2 equivalent, has no business in an
     * EMV-mode response"), then 5be6324 added 9F38 - so no tap has ever
     * carried 9F6B and 9F38 together. That reasoning was briefly reopened
     * (kernel 2 lists 9F6B in the GPO response for both modes, and real
     * M/Chip cards carry it regardless) and 9F6B was restored - but a tap
     * against a real terminal with it present still stalled at the same
     * point, GPO answered 9000 and no READ RECORD followed. It bought
     * nothing and is reverted; 0ad3dea's reasoning stands.
     */
    @Test
    public void scriptedMastercardGpo_isBuiltFromTheCard_notReplayed() {
        setProfile("MASTERCARD");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));

        byte[] body = Hex.hex(gpo.substring(0, gpo.length() - 4));
        assertNotNull("82 (AIP) missing", Emv.findTag(body, 0x82));
        assertNotNull("94 (AFL) missing", Emv.findTag(body, 0x94));
        assertNull("9F6B (track 2 equivalent) must not be served - EMV mode only, 0ad3dea's reasoning",
                Emv.findTag(body, 0x9F6B));

        byte[] aip = Emv.findTag(body, 0x82);
        int b1 = aip[0] & 0xFF;
        assertEquals("SDA bit (0x40) must stay clear - AIP_MC claims no CAM", 0, b1 & 0x40);
        assertEquals("DDA bit (0x20) must stay clear", 0, b1 & 0x20);
        assertEquals("CDA bit (0x01) must stay clear", 0, b1 & 0x01);
        assertEquals("CDCVM bit must be set", Emv.AIP_CDCVM, b1 & Emv.AIP_CDCVM);
        assertEquals("0x1A - 0x18 (CV+TRM) plus the CDCVM bit", 0x1A, b1);

        int b2 = aip[1] & 0xFF;
        assertEquals("byte 2 must be 0x80 - Mastercard's EMV-mode bit, or the kernel "
                        + "drops to MSD regardless of byte 1 (AIP_MC's own doc)",
                0x80, b2);

        byte[] afl = Emv.findTag(body, 0x94);
        assertEquals("AFL must be two entries now: SFI 1 rec 1 claimed for ODA, "
                        + "SFI 2 rec 1 (the key-chain record) not",
                "0801010110010100", Hex.toHex(afl));
    }

    /**
     * mastercardGpoFromCard() now honours a typed "aip" box the same way the
     * synthetic/boxed-AIP branch in gpo() does, instead of always building
     * from Profiles.aipMc(). The box value (0x7D00: every ODA bit plus
     * CV/TRM set) is chosen to distinguish this method's own mask from
     * clearOda()'s: clearOdaKeepSda() clears DDA/IssuerAuth/CDA (0x25) but
     * leaves SDA (0x40) alone, so 0x7D survives as 0x58, and setCdcvm() then
     * ORs in 0x02 - 0x5A, not the 0x1A the un-boxed default serves.
     */
    @Test
    public void scriptedMastercardGpo_honoursATypedAipBox() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_aip", "7D00").commit();
        setProfile("MASTERCARD");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));

        byte[] body = Hex.hex(gpo.substring(0, gpo.length() - 4));
        byte[] aip = Emv.findTag(body, 0x82);
        int b1 = aip[0] & 0xFF;

        assertEquals("SDA bit (0x40) must survive - this mask keeps it", 0x40, b1 & 0x40);
        assertEquals("DDA bit (0x20) must be cleared", 0, b1 & 0x20);
        assertEquals("Issuer Authentication bit (0x04) must be cleared", 0, b1 & 0x04);
        assertEquals("CDA bit (0x01) must be cleared", 0, b1 & 0x01);
        assertEquals("CDCVM bit must be set", Emv.AIP_CDCVM, b1 & Emv.AIP_CDCVM);
        assertEquals("0x5A - 0x7D's survivors plus the CDCVM bit", 0x5A, b1);

        int b2 = aip[1] & 0xFF;
        assertEquals("byte 2 comes from the box too, unmasked", 0x00, b2);
    }

    // ---- MSD path, built properly instead of masking the EMV script line ----

    private void setMsd(boolean on) {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_msd", on ? "1" : "0").commit();
    }

    private void setMsdDual() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_msd", "2").commit();
    }

    private void setDualBias(String v) {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_dualbias", v).commit();
    }

    private void setAtc(String hex4) {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_atc", hex4).commit();
    }

    /**
     * mastercardMsdGpo(), rebuilt to the paper's shape: format 2, not the
     * first attempt's format 1 - 77 0A { 82 02 0000, 94 04 08 01 01 00 }.
     * No 9F6B, no 9F6C here at all now - the AFL names SFI 1 rec 1
     * (mastercardMsdRecord(), not claimed for offline data authentication)
     * and the terminal reads it via READ RECORD; this was never the
     * single-round-trip exchange the first attempt assumed.
     *
     * AIP is AIP_MC_MSD (58 40) - briefly unified with Visa/Amex's shared
     * Profiles.AIP_MSD (00 00), then reverted: a real tap served 00 00
     * here and the kernel stopped dead right after this GPO response, no
     * READ RECORD, no GENERATE AC. See AIP_MC_MSD's own doc and
     * mastercardMsdGpo()'s for the full history.
     */
    @Test
    public void mastercardMsdGpo_isFormat2WithAFLPointingAtSfi1Rec1_byteExact() {
        setProfile("MASTERCARD");
        setMsd(true);
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("770A820258409404080101009000",
                send("80A8000002830000"));
    }

    /**
     * REGRESSION GUARD: Mastercard's MSD GPO must NOT serve Profiles.AIP_MSD
     * (00 00) - a real tap served exactly that AIP here and the kernel
     * stopped dead right after this GPO response, no READ RECORD, no
     * GENERATE AC. 58 40 (AIP_MC_MSD) is what mastercardMsdGpo() must keep
     * serving unless a later tap says otherwise; this exists specifically
     * so a future "unify the MSD AIPs again" change fails loudly here
     * instead of silently re-breaking a real terminal.
     */
    @Test
    public void mastercardMsdGpo_neverServesTheSharedAipMsd_realTapStoppedDeadThere() {
        setProfile("MASTERCARD");
        setMsd(true);
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertFalse("must not serve Profiles.AIP_MSD (0000) - a real tap stopped dead at GPO "
                        + "with exactly this AIP: " + gpo,
                gpo.startsWith("770A820200009404080101009000"));
    }

    /**
     * PROVES "empty" EQUALS "disarmed" FOR MASTERCARD, rather than assuming
     * it - the test just above already runs with an untouched (empty)
     * "card0_script" pref, which this one makes the point of explicitly,
     * because the equivalence is not obvious from useScript()/scriptMatch()
     * alone: an empty script box still falls through to profileScript()'s
     * own canned line (prof.gpo(...)), and scriptMatch() matches by COMMAND
     * PREFIX ("80A80000", CLA/INS/P1/P2 only - see its own doc), so that
     * canned line still "matches" the real GPO command regardless of Lc or
     * PDOL data. For Mastercard specifically this is harmless: the matched
     * line only has to look like a Mastercard GPO (format 77, no 9F26) for
     * the mastercardShape branch to take over and REBUILD the body from
     * mcMsdMode() wholesale - the canned line's own content never survives
     * into what is actually served. (The same is NOT true for Visa/Amex,
     * whose script-armed MSD shape is NOT rebuilt this way - see
     * armMsdCard()'s own doc on why their msdScript() stamp stays seeded.)
     *
     * disableDefaultProfileScript() is deliberately NOT called here - using
     * it would prove the comment-only-non-empty-string shape existing tests
     * use to simulate "disarmed," not a genuinely empty box, which is
     * exactly the distinction this test exists to pin.
     */
    @Test
    public void emptyScriptBoxWithMsd1_stillReachesMastercardMsdGpo() {
        setProfile("MASTERCARD");
        setMsd(true);
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_script", "").commit();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("empty script + msd=1 must still serve mastercardMsdGpo()'s own shape",
                "770A820258409404080101009000",
                send("80A8000002830000"));
    }

    /**
     * mastercardMsdRecord(): SFI 1 rec 1, the record the GPO's AFL above
     * points to. Tag order is the paper's own, not this class's usual
     * tag-number order - 9F6C, 9F62, 9F63, 56, 9F64, 9F65, 9F66, 9F6B,
     * 9F67 - pinned exactly as given.
     *
     * 9F6C = 0001 here, NOT the FFFF the first attempt at the (reverted)
     * GPO-level field used - that came from a real card's own key-chain
     * record read as a plausible stand-in; 0001 is the paper's own value
     * for this field and supersedes it.
     *
     * 9F62 and 9F65 are ZEROED (000000000000 / 0000), not the paper's
     * literal 000000000038 / 0038 - see mastercardMsdRecord()'s own doc
     * for why: those name how many CVC3 digits are embedded in track 2
     * and where, and nothing here embeds one or computes a real CVC3
     * (mastercardMsdCcc() is a flat 9F61 0000). Serving 38 with nothing
     * to back it is a guaranteed mismatch, every tap; zero means no CVC3
     * digits embedded, so there is nothing for the host to check at all.
     *
     * Track 1 (56) was not given literal bytes the way every other tag
     * here was - built from this profile's default PAN/holder(null)/
     * expiry/service: "B4111111111111111^^3112201". Track 2 (9F6B) is
     * PAN + D + expiry(YYMM) + service + 13 zeros + a single F - not
     * F-padding to a fixed width, the fixed discretionary shape the paper
     * gives, and for this 16-digit default PAN it lands on exactly 19
     * bytes with nothing left over.
     *
     * 57 and 5F24 (added by the self-sufficiency addendum): 57 is the
     * SAME bytes as 9F6B - mastercardMsdTrack2()'s own zeros shape, not
     * track2()'s box-driven value - so a kernel reading SFI 1 alone
     * finds a PAN and expiry without needing SFI 2 at all. No 9F4A - SFI
     * 1 is never the ODA-flagged record, single-mode or dual.
     */
    @Test
    public void mastercardMsdRecord_sfi1Rec1_byteExact() {
        setProfile("MASTERCARD");
        setMsd(true);
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        assertEquals("70769F6C0200019F62060000000000009F630600000000F000"
                        + "561A42343131313131313131313131313131315E5E333131323230319F6401049F650200009F66021E009F6B134111111111111111D31122010000000000000F"
                        + "57134111111111111111D31122010000000000000F"
                        + "5F24033112019F670104"
                        + "9000",
                send("00B2010C00"));
    }

    /**
     * mastercardMsdTrack1()'s discretionary field: the same shared
     * "discretionary" box track2() reads for tag 57, confirmed against
     * the paper's own B+PAN+^+name+^+expiry+service+discretionary order.
     * Only 56 (track 1) changes length here - 9F6B (track 2) has its own
     * fixed 13-zeros-plus-F discretionary, unrelated to this box.
     */
    @Test
    public void mastercardMsdRecord_track1DiscretionaryBox_isAppended() {
        setProfile("MASTERCARD");
        setMsd(true);
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_discretionary", "789").commit();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        assertEquals("70799F6C0200019F62060000000000009F630600000000F000"
                        + "561D42343131313131313131313131313131315E5E333131323230313738399F6401049F650200009F66021E009F6B134111111111111111D31122010000000000000F"
                        + "57134111111111111111D31122010000000000000F"
                        + "5F24033112019F670104"
                        + "9000",
                send("00B2010C00"));
    }

    /**
     * mastercardMsdCcc() - a placeholder, not ccc()'s real CVC3 (that
     * method reads a different record shape, see its own doc): 77
     * { 9F61 02 0000, 9F60 02 0000, 9F36 02 <ATC> }. "atc" boxed to 0005
     * so the served 9F36 (0006, the next value) is fully predictable
     * rather than depending on this class's own default.
     */
    @Test
    public void mastercardMsdCcc_isZeroedCvc3sPlusTheRealAtc_byteExact() {
        setProfile("MASTERCARD");
        setMsd(true);
        setAtc("0005");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");
        send("00B2010C00");

        assertEquals("770F9F610200009F600200009F360200069000",
                send("802A8E8004000000000000"));
    }

    /**
     * MSD=0 (the default) must still reach mastercardGpoFromCard()'s own
     * 77/82/94 EMV template, untouched by the new mastercardShape-detection
     * branch above it in dispatch - the restructuring that added the MSD
     * branch must not have changed which branch a non-MSD tap takes.
     */
    @Test
    public void mastercardGpo_msdFalse_stillYieldsThe77Template() {
        setProfile("MASTERCARD");
        setMsd(false);
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        String gpo = send("80A8000002830000");
        assertTrue("GPO must not refuse: " + gpo, gpo.endsWith("9000"));
        assertTrue("MSD=0 must still be the 77-wrapped EMV template, not format 1",
                gpo.startsWith("77"));

        byte[] body = Hex.hex(gpo.substring(0, gpo.length() - 4));
        assertNotNull("82 (AIP) missing - this is mastercardGpoFromCard()'s own template",
                Emv.findTag(body, 0x82));
        assertNotNull("94 (AFL) missing - MSD=0 must not drop to the AFL-less MSD shape",
                Emv.findTag(body, 0x94));
    }

    // ---- mastercardGenac(): P1-driven CID, no mode or CID box to set ----

    private void setMkac() {
        Prefs.get(RuntimeEnvironment.getApplication()).edit()
                .putString("card0_mkac", "0123456789ABCDEF0123456789ABCDEF").commit();
    }

    private static byte cidFrom(String genAcResponseHex) {
        int at = genAcResponseHex.indexOf("9F2701");
        return (byte) Integer.parseInt(genAcResponseHex.substring(at + 6, at + 8), 16);
    }

    // CDOL1 data: 9F02(6) 9F03(6) 9F1A(2) 95(5) 5F2A(2) 9A(3) 9C(1) 9F37(4) = 29 bytes.
    private static final String CDOL1_UNDER_LIMIT =
            "000000001000" + "000000000000" + "0840" + "0000000000" + "0840" + "261124" + "00" + "12345678";
    private static final String CDOL1_OVER_LIMIT =
            "000000010000" + "000000000000" + "0840" + "0000000000" + "0840" + "261124" + "00" + "12345678";

    private static String genAc(int p1, String cdol1Data) {
        return String.format("80AE%02X001D%s00", p1, cdol1Data);
    }

    /**
     * mastercardGenac(): P1 40 (requesting TC) with 9F02 under
     * floorLimitBcd()'s default ($50.00) stays TC - the plain case, no
     * escalation, no risk override. No "cid" box set at all - P1 alone
     * decides, matching the goal of no mode or CID box to set.
     */
    @Test
    public void mastercardGenac_p1_40_underFloor_staysTc() {
        setProfile("MASTERCARD");
        setMkac();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String resp = send(genAc(0x40, CDOL1_UNDER_LIMIT));
        assertTrue(resp.endsWith("9000"));
        assertEquals(Emv.CID_TC, cidFrom(resp));
    }

    /**
     * mastercardGenac(): P1 40 with 9F02 OVER floorLimitBcd()'s default
     * ($50.00, $100.00 sent here) becomes ARQC - card risk management,
     * not the terminal's own ask, overriding an offline approval it
     * would otherwise have gotten.
     */
    @Test
    public void mastercardGenac_p1_40_overFloor_becomesArqc() {
        setProfile("MASTERCARD");
        setMkac();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String resp = send(genAc(0x40, CDOL1_OVER_LIMIT));
        assertTrue(resp.endsWith("9000"));
        assertEquals(Emv.CID_ARQC, cidFrom(resp));
    }

    /**
     * mastercardGenac(): a FIRST GEN AC (P1 40, under floor) answers TC;
     * a SECOND GEN AC in the SAME tap, again asking P1 40, escalates to
     * ARQC regardless of amount - a repeated offline ask is treated as
     * suspicious, not honoured twice.
     */
    @Test
    public void mastercardGenac_secondP1_40AfterATc_escalatesToArqc() {
        setProfile("MASTERCARD");
        setMkac();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String first = send(genAc(0x40, CDOL1_UNDER_LIMIT));
        assertEquals(Emv.CID_TC, cidFrom(first));

        String second = send(genAc(0x40, CDOL1_UNDER_LIMIT));
        assertTrue(second.endsWith("9000"));
        assertEquals(Emv.CID_ARQC, cidFrom(second));
    }

    /**
     * mastercardGenac(): P1 80 (requesting ARQC outright) is honoured -
     * the terminal's own ask, independent of the floor or escalation.
     */
    @Test
    public void mastercardGenac_p1_80_isHonoured() {
        setProfile("MASTERCARD");
        setMkac();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String resp = send(genAc(0x80, CDOL1_UNDER_LIMIT));
        assertTrue(resp.endsWith("9000"));
        assertEquals(Emv.CID_ARQC, cidFrom(resp));
    }

    // ---- Dual mode (mcMsdMode()==2): one GPO, two records, routed by SFI ----

    /**
     * mastercardDualGpo(): format 2, AIP 58 C0 - the "dualbias" box's
     * own default (empty, untouched) per dualAipByte2(): both AIP_MC's
     * 0x80 and AIP_MC_MSD's 0x40 claimed together. AFL 08010100
     * 10010101 - SFI 1 rec 1 not ODA-claimed, SFI 2 rec 1 ODA-claimed.
     */
    @Test
    public void mastercardDualGpo_isFormat2WithAipC0AndTwoEntryAfl_byteExact() {
        setProfile("MASTERCARD");
        setMsdDual();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("770E820258C0940808010100100101019000",
                send("80A8000002830000"));
    }

    /**
     * dualAipByte2(): the "dualbias" box drives AIP byte 2 - "msd" to
     * 0x40 alone, "emv" to 0x80 alone, "c0"/anything else/empty to 0xC0
     * - a terminal that refuses one shape needs a box, not a rebuild.
     */
    @Test
    public void mastercardDualGpo_dualbiasMsd_setsAipByte2To40() {
        setProfile("MASTERCARD");
        setMsdDual();
        setDualBias("msd");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("770E82025840940808010100100101019000",
                send("80A8000002830000"));
    }

    @Test
    public void mastercardDualGpo_dualbiasEmv_setsAipByte2To80() {
        setProfile("MASTERCARD");
        setMsdDual();
        setDualBias("emv");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("770E82025880940808010100100101019000",
                send("80A8000002830000"));
    }

    @Test
    public void mastercardDualGpo_dualbiasUnrecognised_fallsBackToC0() {
        setProfile("MASTERCARD");
        setMsdDual();
        setDualBias("bogus");
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);

        assertEquals("770E820258C0940808010100100101019000",
                send("80A8000002830000"));
    }

    /**
     * Dual mode's SFI 1 rec 1 is mastercardMsdRecord() - the SAME
     * method, and the SAME bytes, mastercardMsdRecord_sfi1Rec1_byteExact()
     * already pins for single-mode MSD (mcMsdMode()==1); routed by SFI,
     * not rebuilt. Also confirms the self-sufficiency addendum directly
     * on the dual-mode path: 57 and 5F24 present, 9F4A absent - SFI 1 is
     * never the ODA-flagged record.
     */
    @Test
    public void mastercardDualSfi1Record_isTheUnchangedMsdRecord_byteExact() {
        setProfile("MASTERCARD");
        setMsdDual();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String resp = send("00B2010C00");
        assertEquals("70769F6C0200019F62060000000000009F630600000000F000"
                        + "561A42343131313131313131313131313131315E5E333131323230319F6401049F650200009F66021E009F6B134111111111111111D31122010000000000000F"
                        + "57134111111111111111D31122010000000000000F"
                        + "5F24033112019F670104"
                        + "9000",
                resp);
        assertTrue("57 (track2-shaped) must be present", resp.contains("57134111"));
        assertTrue("5F24 (expiry) must be present", resp.contains("5F240331"));
        assertFalse("9F4A must never appear in SFI 1 - it is not the ODA-flagged record",
                resp.contains("9F4A"));
    }

    /**
     * Dual mode's SFI 2 rec 1 is mastercardDualEmvRecord(), which now
     * returns syntheticRecord() itself - see that method's own doc for why
     * (ten real taps, four of them quitting before GENERATE AC every time
     * with the old, thinner shape). Pinned byte-exact against the same
     * shape mastercardGpoFromCard()'s SFI 1 entry already proves reaches
     * the cryptogram.
     */
    @Test
    public void mastercardDualSfi2Record_isTheSyntheticEmvRecord_byteExact() {
        setProfile("MASTERCARD");
        setMsdDual();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        assertEquals("7081919F420208405F24033112015A0841111111111111115F3401019F0702FFC09F080200029F4A01828C159F02069F03069F1A0295055F2A029A039C019F37048D189F02069F03069F1A0295055F2A029A039C019F37049F34038E0C00000000000000005E071F039F0D0500000000009F0E0500000000009F0F0500000000005F28020840570C4111111111111111D3112201"
                        + "9000",
                send("00B2011400"));
    }

    /**
     * The AFL routes by SFI, never by the mode box past the GPO: SFI 1
     * and SFI 2 each come back shaped for their own record, read in
     * either order, within the same dual-mode tap.
     */
    @Test
    public void mastercardDual_aflRoutesBySfi_notByTheModeBoxPastGpo() {
        setProfile("MASTERCARD");
        setMsdDual();
        start();
        send(SELECT_PPSE);
        send(SELECT_A0000000041010);
        send("80A8000002830000");

        String sfi2 = send("00B2011400");
        String sfi1 = send("00B2010C00");

        assertTrue("SFI 2 must be the EMV record (57/8C/8D/8E/9F4A), not the MSD one",
                sfi2.contains("9F4A0182") && !sfi2.contains("9F6C"));
        assertTrue("SFI 1 must be the MSD record (9F6C/9F6B), not the EMV one",
                sfi1.contains("9F6C0200") && sfi1.contains("9F6B") && !sfi1.contains("8C159F02"));
    }

    /**
     * buildPpse()/selectInner() are the only place that ever set
     * lastPpseTopAid, and the default profile script answers PPSE itself,
     * before either runs - true for every profile, since none of them call
     * disableDefaultProfileScript(). A terminal that read the directory and
     * then dropped the field (nSelects stays 1) was reported as "offered no
     * usable AID", even on a tap where the script-served directory just
     * named one - see term_card0_log.txt's five field-drop taps.
     */
    @Test
    public void scriptServedPpse_verdictNamesTheRealAid_notNoUsableAid() {
        setProfile("MASTERCARD");
        start();
        send(SELECT_PPSE);

        svc.onDeactivated(0);
        String verdict = Prefs.get(RuntimeEnvironment.getApplication())
                .getString("lastverdict", "");
        assertTrue("must name the real top AID the script-served PPSE offered: " + verdict,
                verdict.contains("A0000000041010"));
        assertFalse("must not claim no usable AID was offered when the script's own "
                        + "directory named one: " + verdict,
                verdict.contains("no usable AID"));
    }
}
