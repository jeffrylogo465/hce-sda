package de.androidcrypto.android_hce_emulate_a_creditcard;

import java.util.Locale;

/**
 * Visa.
 *
 * CONSTRUCTED, not replayed - there is no Visa dump behind this.
 *
 * The IAD is a real VIS shape: inner length 06, DKI 01, CVN 12, 4-byte CVR all
 * zero. It used to be the 17-byte M/Chip block with the institution digit
 * swapped, which was wrong on both shape and length.
 *
 * qVSDC folds the decision into the GPO, so this profile does carry the AC and
 * the CTQ - unlike Mastercard.
 *
 * WHAT THIS CANNOT DO: a qVSDC kernel treats a TC from a card with no DDA bit as
 * a failed offline authentication, and has no TVR/TAC path to fall back on. With
 * a zero ARQC the CTQ's b6 goes online and the issuer declines. A Visa TC here
 * can never approve until a real MK-AC exists.
 *
 * msdAip() returns Profiles.AIP_MSD (00 00) so the dump path can run this card
 * as MSD instead: claims nothing at all, qVSDC dropped along with CV/TRM. It
 * has to be SUPPLIED rather than derived from the default mask - under Visa
 * the MSD-selecting bit position (0x80 in byte 2) is the opposite polarity
 * from Mastercard's (where 0x80 means EMV mode and MSD is the bit's absence),
 * so the generic mask in ShadowApduService cannot do this profile's job.
 *
 * UNTESTED AGAINST A REAL TERMINAL as of the move to 00 00: the previous
 * value (18 80 - CV+TRM, byte 2 the believed MSD bit) was itself never
 * confirmed against a real Visa MSD tap either (see ProfileAmex's own doc on
 * why MSD-vs-EMV is driven more by GPO response format than by one canonical
 * bit across kernels) - 00 00 is "claim nothing," the same reasoning
 * AIP_MC's own fix already proved out for the EMV path, now applied here too.
 *
 * MATCHES() AND MATCHESAID() ALSO COVER DISCOVER/DINERS AND JCB/UNIONPAY -
 * there is no separate CardProfile for any of the four; Profiles.ALL has
 * only three. A PAN or AID in one of those networks runs this profile's
 * own gpo()/msdRecord()/msdScript() end to end (the Visa-family MSD
 * shape, per the same MSD-parity work), not a parallel per-network
 * implementation - the alternative (a new CardProfile per network) would
 * have been several new classes for no behavioural difference. Delegated
 * to Brands.networkFromPan()/networkFromAid() rather than re-deriving
 * BIN/RID ranges here, so this cannot drift from (or miss a fix already
 * made to, e.g. the 622-before-62 Discover co-brand range) the one table
 * that already tracks them.
 */
public final class ProfileVisa implements CardProfile {

    /** VIS IAD: inner length 06, DKI 01, CVN 12, CVR 00000000. */
    private static final String IAD = "06011200000000";

    @Override public String name() { return "VISA"; }

    @Override public String defaultAid() { return "A0000000031010"; }

    @Override public boolean matches(String pan) {
        if (pan != null && pan.startsWith("4")) return true;
        Brands.Network n = Brands.networkFromPan(pan);
        return n == Brands.Network.DISCOVER || n == Brands.Network.DINERS
                || n == Brands.Network.JCB || n == Brands.Network.UNIONPAY;
    }

    @Override public boolean matchesAid(String aid) {
        if (aid != null && aid.startsWith("A000000003")) return true;
        Brands.Network n = Brands.networkFromAid(aid);
        return n == Brands.Network.DISCOVER || n == Brands.Network.DINERS
                || n == Brands.Network.JCB || n == Brands.Network.UNIONPAY;
    }

    @Override public String msdAip() { return Profiles.AIP_MSD; }

    /**
     * Bare 57 in a 70, CSC 3 digits (dCVV) at a fixed offset.
     *
     * Visa defines no bitmaps and no UDOL for mag-stripe, so there is nothing to
     * describe - the CCC data field is the UN alone and the position is fixed by
     * the spec.
     */
    @Override public String msdRecord(String pan, String exp, String svc, String dd) {
        if (pan == null || pan.length() < 12 || pan.length() > 19) return null;
        if (!pan.matches("[0-9]+")) return null;

        String e = (exp == null || exp.length() < 4) ? "3112" : exp;
        String s = svc == null ? "" : svc;
        while (s.length() < 3) s = "0" + s;
        String d = dd == null ? "" : dd.toUpperCase(Locale.ROOT).replaceAll("[^0-9A-F]", "");

        StringBuilder t = new StringBuilder(pan).append('D')
                .append(e, 0, 4).append(s, 0, 3).append(d);
        if (t.length() % 2 != 0) t.append('F');

        byte[] track = Hex.hex(t.toString());
        if (track.length > 37) return null;
        return Hex.toHex(Tlv.t(0x70, Tlv.t(0x57, track)));
    }

    @Override public String selectPpse(String aid) {
        return Profiles.selectPpse(Profiles.hex(Profiles.oneAppPpse(aid)));
    }

    /**
     * The SELECT for this card's own AID.
     *
     * THE Lc IS COMPUTED, NOT TYPED. It was a literal 07, right only while the
     * AID is seven bytes - and matchesAid() accepts the whole A000000003 RID,
     * which includes the eight-byte A00000000386980701. Typing that put eight
     * AID bytes behind a seven-byte Lc, and the card read the last one as Le.
     *
     * A null or empty aid falls back to the profile's own, because the caller
     * (aidFor) can hand back an empty string when the box is blank.
     */
    @Override public String[] selectApp(String aid, String label) {
        String a = (aid == null || aid.isEmpty()) ? defaultAid() : aid;
        byte[] name = Hex.hex(a);
        return new String[]{
                "00A40400" + String.format(Locale.US, "%02X", name.length) + a
                        + "=" + Profiles.hex(Profiles.labelFci(a, label)) + "9000",
        };
    }

    @Override public String gpo(String atc, String arqc) {
        return Profiles.gpoVisa(IAD, atc, arqc);
    }

    /**
     * For TlvValidator. Visa generates its directory and FCI instead of holding
     * them as constants, so these are the same builders selectPpse() and
     * selectApp() use - not a copy that can drift.
     *
     * The AID comes from defaultAid() rather than a literal, so the validator
     * cannot keep passing after the profile's own AID changes.
     */
    @Override public String[] scriptConstants() {
        String aid = defaultAid();
        return new String[]{
                Profiles.hex(Profiles.oneAppPpse(aid)),
                Profiles.hex(Profiles.labelFci(aid, "VISA")),
        };
    }
}
