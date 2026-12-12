package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

/**
 * MsdTrack: the Mastercard MSD (Book C-2 Kernel 2) track builders and the
 * CCC patch. Pure JUnit, no Android - MsdTrack touches no Android type.
 *
 * Written and run green BEFORE ShadowApduService was touched, per the
 * working rule for this change.
 */
public class MsdTrackTest {

    private static final String PAN = "5413330089010001";
    private static final String YYMM = "2512";
    private static final String SVC = "201";
    private static final String NAME = "TEST HOLDER";

    @Test
    public void track1_buildsBPanCaretNameCaretYymmSvcThenDdOfZerosAndF() {
        byte[] t1 = MsdTrack.track1(PAN, YYMM, SVC, NAME);
        StringBuilder expected = new StringBuilder("B" + PAN + "^" + NAME + "^" + YYMM + SVC);
        for (int i = 0; i < 45; i++) expected.append('0');
        expected.append('F');

        assertEquals(expected.toString(), new String(t1, StandardCharsets.ISO_8859_1));
        // FINDING 4: computed, not the literal 83 this fixture's own
        // 16-digit PAN happens to produce - every char here is one byte,
        // so no rounding, unlike track2's BCD packing below.
        assertEquals(1 + PAN.length() + 1 + NAME.length() + 1 + 4 + SVC.length() + 45 + 1,
                t1.length);
    }

    @Test
    public void track1_withNullName_leavesAnEmptyNameField() {
        byte[] t1 = MsdTrack.track1(PAN, YYMM, SVC, null);
        assertEquals("B" + PAN + "^^" + YYMM + SVC,
                new String(t1, StandardCharsets.ISO_8859_1).substring(0, 1 + PAN.length() + 2 + 4 + 3));
    }

    @Test
    public void track2_buildsPanDYymmSvcThenDdOfZerosAndF_packedBcd() {
        byte[] t2 = MsdTrack.track2(PAN, YYMM, SVC);
        String digits = PAN + "D" + YYMM + SVC + "0000000000000" + "F";

        assertEquals(38, digits.length());
        assertArrayEquals(Hex.hex(digits), t2);
        // FINDING 4: computed, not the literal 19 this fixture's own
        // 16-digit (even) PAN happens to produce - packBcd() rounds an
        // odd nibble count up by one, so this only equals digits.length()/2
        // for an even-length PAN; (digits.length()+1)/2 holds either way.
        assertEquals((digits.length() + 1) / 2, t2.length);
    }

    /**
     * FINDING 4: a 17-digit PAN (12-19 digits are all EMV-valid) makes
     * the full DD-appended string ODD (17+1+4+3+13+1 = 39 chars, versus
     * the 16-digit fixture's own even 38), so packBcd() pads one extra
     * 'F' nibble to stay byte-aligned - one byte LONGER (20, not 19) than
     * the same-shaped 16-digit case above. Not a bounds bug (the array
     * is sized to fit whatever packBcd() actually writes), but "track2
     * is 19 bytes" does not hold for every valid PAN length.
     */
    @Test
    public void track2_withOddLengthPan_packsOneByteLongerThanTheEvenBaseline() {
        String pan17 = "12345678901234567";
        byte[] t2 = MsdTrack.track2(pan17, YYMM, SVC);
        String digits = pan17 + "D" + YYMM + SVC + "0000000000000" + "F" + "F";

        assertEquals("odd total length gets one extra pad nibble from packBcd()",
                40, digits.length());
        assertArrayEquals(Hex.hex(digits), t2);
        assertEquals((digits.length()) / 2, t2.length);
        assertEquals(20, t2.length);
    }

    @Test
    public void ddStartTrack1_isRightAfterBPanCaretNameCaretYymmSvc() {
        assertEquals(37, MsdTrack.ddStartTrack1(PAN, NAME)); // 1+16+1+11+1+4+3
    }

    @Test
    public void ddStartTrack2_isRightAfterPanDYymmSvc() {
        assertEquals(24, MsdTrack.ddStartTrack2(PAN)); // 16+1+4+3
    }

    @Test
    public void patchCvc3Track1_overwritesDdDigits43To45_everythingElseUnchanged() {
        byte[] t1 = MsdTrack.track1(PAN, YYMM, SVC, NAME);
        byte[] before = t1.clone();
        int dd = MsdTrack.ddStartTrack1(PAN, NAME);

        MsdTrack.patchCvc3Track1(t1, dd, "123");

        assertEquals('1', (char) t1[dd + 42]);
        assertEquals('2', (char) t1[dd + 43]);
        assertEquals('3', (char) t1[dd + 44]);
        for (int i = 0; i < t1.length; i++) {
            if (i == dd + 42 || i == dd + 43 || i == dd + 44) continue;
            assertEquals("byte " + i + " changed", before[i], t1[i]);
        }
    }

    @Test
    public void patchAtcTrack1_overwritesDdDigits36To39_rightJustified() {
        byte[] t1 = MsdTrack.track1(PAN, YYMM, SVC, NAME);
        int dd = MsdTrack.ddStartTrack1(PAN, NAME);

        MsdTrack.patchAtcTrack1(t1, dd, "9ABC"); // hex-digit ATC, written verbatim

        assertEquals('9', (char) t1[dd + 35]);
        assertEquals('A', (char) t1[dd + 36]);
        assertEquals('B', (char) t1[dd + 37]);
        assertEquals('C', (char) t1[dd + 38]);
    }

    @Test
    public void patchAtcTrack1_fewerThanFourDigits_isRightJustified() {
        byte[] t1 = MsdTrack.track1(PAN, YYMM, SVC, NAME);
        int dd = MsdTrack.ddStartTrack1(PAN, NAME);

        MsdTrack.patchAtcTrack1(t1, dd, "7");

        assertEquals('7', (char) t1[dd + 38]); // rightmost of the 36-39 zone
        assertEquals('0', (char) t1[dd + 35]); // untouched zero, left of it
    }

    @Test
    public void patchCvc3Track2_overwritesDdNibbles11To13() {
        byte[] t2 = MsdTrack.track2(PAN, YYMM, SVC);
        int dd = MsdTrack.ddStartTrack2(PAN);

        MsdTrack.patchCvc3Track2(t2, dd, "456");

        assertEquals("456", nibblesToString(t2, dd + 10, 3));
    }

    @Test
    public void patchAtcTrack2_overwritesDdNibbles7To10_rightJustified() {
        byte[] t2 = MsdTrack.track2(PAN, YYMM, SVC);
        int dd = MsdTrack.ddStartTrack2(PAN);

        MsdTrack.patchAtcTrack2(t2, dd, "001B");

        assertEquals("001B", nibblesToString(t2, dd + 6, 4));
    }

    @Test
    public void patchAtcTrack2_fewerThanFourDigits_isRightJustified() {
        byte[] t2 = MsdTrack.track2(PAN, YYMM, SVC);
        int dd = MsdTrack.ddStartTrack2(PAN);

        MsdTrack.patchAtcTrack2(t2, dd, "5");

        assertEquals("5", nibblesToString(t2, dd + 9, 1));
        assertEquals("0", nibblesToString(t2, dd + 6, 1)); // untouched zero, left of it
    }

    @Test
    public void patch_leavesTheFPadNibbleAndThePanUntouched() {
        byte[] t2 = MsdTrack.track2(PAN, YYMM, SVC);
        int dd = MsdTrack.ddStartTrack2(PAN);

        MsdTrack.patchCvc3Track2(t2, dd, "999");
        MsdTrack.patchAtcTrack2(t2, dd, "8888");

        assertEquals("F", nibblesToString(t2, 37, 1)); // last nibble, the DD's own pad
        assertEquals(PAN.substring(0, 1), nibblesToString(t2, 0, 1)); // first PAN digit
    }

    private static String nibblesToString(byte[] t, int nibbleOff, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int nn = nibbleOff + i;
            int b = t[nn / 2] & 0xFF;
            int v = (nn & 1) == 0 ? (b >> 4) & 0xF : b & 0xF;
            sb.append(Integer.toHexString(v).toUpperCase());
        }
        return sb.toString();
    }
}
