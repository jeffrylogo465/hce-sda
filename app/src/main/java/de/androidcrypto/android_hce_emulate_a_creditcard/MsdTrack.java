package de.androidcrypto.android_hce_emulate_a_creditcard;

import java.nio.charset.StandardCharsets;

/**
 * Mastercard MSD (Book C-2 Kernel 2) track builders and the CCC patch.
 *
 * Deliberately separate from Profiles.java/CardProfile - those define the
 * generic, box-driven, per-network MSD record helper used by Visa/Amex
 * (CardProfile.msdRecord()), which is out of scope here. This class is the
 * Kernel 2 Mastercard shape only, read live by ShadowApduService.
 *
 * track1()/track2() build the DD PRE-FILLED (zeros, then one 'F' pad
 * digit/nibble) exactly as Book C-2 and PayPass M/Chip Reader Card
 * Application Interface Spec v2.0 describe it - the terminal expects a
 * template it then patches via COMPUTE CRYPTOGRAPHIC CHECKSUM, not a blank
 * or box-driven field. patchCvc3Track1/2 and patchAtcTrack1/2 are that
 * patch, applied to a per-transaction buffer (owned by the caller) rather
 * than rebuilding the whole track from scratch, since the terminal may
 * re-read the record after the patch and expects to see it reflected.
 *
 * BIT POSITIONS ARE DERIVED, NOT COPIED FROM THE SPEC TEXT DIRECTLY: they
 * come from decoding the bitmap VALUES this service serves in 9F62/9F63
 * (track 1) and 9F65/9F66 (track 2), each 1-indexed from the START of the
 * DD substring (not the whole track):
 *
 *   9F65 (PCVC3, track 2) = 0038 -> bits 11-13 set (q=3 CVC3 digits)
 *   9F66 (PUNATC, track 2) = 1FC0 -> bits 4-10 set (k=7 zone; NATC_T2=4
 *     real ATC digits are right-justified in it, at bits 7-10)
 *   9F62 (PCVC3, track 1) = 000000000038 -> bits 43-45 set (q=3 CVC3 digits)
 *   9F63 (PUNATC, track 1) = 00000000FE00 -> bits 33-39 set (k=7 zone;
 *     NATC_T1=4 real ATC digits right-justified at bits 36-39)
 *
 * This decoding was verified by hand against each hex value before being
 * written here - it is arithmetic on numbers the brief supplied, not a
 * guess - but it has not been checked against the Book C-2 Annex text
 * itself, only against the DD-length arithmetic (clause 6) those same
 * numbers were cross-checked against.
 */
final class MsdTrack {
    private MsdTrack() { }

    static final int DD_T1_LEN = 45;
    static final int DD_T2_LEN = 13;

    // DD-relative, 1-indexed, decoded from 9F62/9F63/9F65/9F66 above.
    private static final int T2_CVC3_START = 11;  // 3 digits: 11,12,13
    private static final int T2_ATC_END    = 10;  // 4 digits ending here: 7..10
    private static final int T1_CVC3_START = 43;  // 3 digits: 43,44,45
    private static final int T1_ATC_END    = 39;  // 4 digits ending here: 36..39

    /**
     * 78 chars ASCII (for a 16-digit PAN): B + PAN + ^ + name + ^ + YYMM +
     * SVC + DD. DD is 45 '0' then one 'F' pad char.
     *
     * yymm must be at least 4 characters; only the first 4 are used.
     */
    static byte[] track1(String pan, String yymm, String svc, String name) {
        StringBuilder b = new StringBuilder();
        b.append('B').append(pan).append('^').append(name == null ? "" : name)
                .append('^').append(yymm, 0, 4).append(svc);
        for (int i = 0; i < DD_T1_LEN; i++) b.append('0');
        b.append('F');
        return b.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /**
     * 19 bytes BCD (for a 16-digit PAN): PAN + D + YYMM + SVC + DD, DD is
     * 13 '0' nibbles then one 'F' pad nibble.
     *
     * yymm must be at least 4 characters; only the first 4 are used.
     */
    static byte[] track2(String pan, String yymm, String svc) {
        StringBuilder s = new StringBuilder();
        s.append(pan).append('D').append(yymm, 0, 4).append(svc);
        for (int i = 0; i < DD_T2_LEN; i++) s.append('0');
        s.append('F');
        return packBcd(s.toString());
    }

    /** The 0-indexed offset (byte for track1, nibble for track2) of the DD's first digit. */
    static int ddStartTrack1(String pan, String name) {
        return 1 + pan.length() + 1 + (name == null ? 0 : name.length()) + 1 + 4 + 3;
    }

    static int ddStartTrack2(String pan) {
        return pan.length() + 1 + 4 + 3;
    }

    /** Overwrite track1's CVC3 digits (ASCII, 3 of them) in place, at DD bits 43-45. */
    static void patchCvc3Track1(byte[] track1, int ddStart, String cvc3Digits) {
        writeAscii(track1, ddStart + T1_CVC3_START - 1, last(cvc3Digits, 3));
    }

    /** Overwrite track1's ATC digits (ASCII, 4 of them) in place, right-justified at DD bits 36-39. */
    static void patchAtcTrack1(byte[] track1, int ddStart, String atcDigits) {
        String a = last(atcDigits, 4);
        writeAscii(track1, ddStart + T1_ATC_END - a.length(), a);
    }

    /** Overwrite track2's CVC3 nibbles (BCD, 3 of them) in place, at DD bits 11-13. */
    static void patchCvc3Track2(byte[] track2Bcd, int ddStartNibble, String cvc3Digits) {
        writeBcdNibbles(track2Bcd, ddStartNibble + T2_CVC3_START - 1, last(cvc3Digits, 3));
    }

    /** Overwrite track2's ATC nibbles (BCD, 4 of them) in place, right-justified at DD bits 7-10. */
    static void patchAtcTrack2(byte[] track2Bcd, int ddStartNibble, String atcDigits) {
        String a = last(atcDigits, 4);
        writeBcdNibbles(track2Bcd, ddStartNibble + T2_ATC_END - a.length(), a);
    }

    /** The rightmost n characters of s, or s itself if shorter. */
    private static String last(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    private static void writeAscii(byte[] t, int off, String digits) {
        for (int i = 0; i < digits.length(); i++) t[off + i] = (byte) digits.charAt(i);
    }

    private static void writeBcdNibbles(byte[] t, int nibbleOff, String digits) {
        for (int i = 0; i < digits.length(); i++) {
            int n = nibbleOff + i;
            int idx = n / 2;
            int nib = nib(digits.charAt(i));
            if ((n & 1) == 0) t[idx] = (byte) ((nib << 4) | (t[idx] & 0x0F));
            else               t[idx] = (byte) ((t[idx] & 0xF0) | nib);
        }
    }

    private static byte[] packBcd(String s) {
        String t = (s.length() & 1) != 0 ? s + "F" : s;
        byte[] out = new byte[t.length() / 2];
        for (int i = 0; i < out.length; i++)
            out[i] = (byte) ((nib(t.charAt(i * 2)) << 4) | nib(t.charAt(i * 2 + 1)));
        return out;
    }

    private static int nib(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        throw new IllegalArgumentException("bad nibble " + c);
    }
}
