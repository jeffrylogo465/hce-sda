package de.androidcrypto.android_hce_emulate_a_creditcard;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

// The profile registry, and the byte builders every profile shares.
// forPan() reads the network off the PAN prefix; byName() is the manual override.
// AUTO means "ask the PAN", and an unrecognised prefix falls through to Mastercard.
public final class Profiles {

    public static final String AUTO = "AUTO";

    private static final String PPSE = "325041592E5359532E4444463031";

    // Mastercard AIP 18 80. Byte 1: 0x80 RFU 0x40 SDA 0x20 DDA 0x10 CV
    // 0x08 TRM 0x04 issuer auth 0x02 on-device CVM 0x01 CDA.
    // 0x18 = CV + TRM - no SDA, no DDA, no CDA, no issuer auth, CDCVM comes
    // from setCdcvm() on top (served byte 1A). Byte 2 is 0x80, NOT 0x00:
    // for Mastercard's own contactless kernel this bit is "EMV mode
    // supported", and with it clear the kernel drops to its MSD-equivalent
    // flow instead of EMV mode - which is exactly the 1A00-served (AIP
    // byte1 CV+TRM+CDCVM, byte2 clear) configuration that stalled four taps
    // running before the 9F6B/PAN register run ever reached GENERATE AC.
    // That run's one receipted completion served 1A80 - byte 2 0x80 - but
    // that 0x80 came from the "aip" box typed in for that tap, never from
    // this constant; the default base other taps actually exercise was
    // still 1800/byte2 0x00 under the box. This had never been fixed, only
    // masked by whichever box was set at the time.
    //
    // HISTORY: this was 1800 (no ODA bit at all, byte 2 0x00) through the
    // register tap that reached GENERATE AC and got a receipted DECLINE -
    // full protocol completion, TVR byte 1 = 80 (ODA not performed,
    // because this AIP claimed none). That tap closed the "stalls at GPO"
    // question (9F6B was the other variable that register run isolated;
    // see ShadowApduService.mastercardGpoFromCard()'s own doc) but opened
    // this one: a terminal that forces online when ODA is not performed
    // cannot approve a dummy-key offline TC here regardless of what else
    // changes. Before that, it briefly claimed SDA alone (5840 -
    // term-new6.log / term-new9.log / term-new10.log) to get a real
    // kernel past an immediate no-CAM stop; that also stalled and was
    // reverted.
    //
    // It then briefly claimed SDA (5880, matching a real Mastercard M/Chip
    // card dump's shape - see keyChainRecord()'s own doc) instead of either
    // of the above, to get a real kernel past the no-CAM stop without
    // claiming methods this profile cannot back at all. That did get a real
    // kernel past GPO and into READ RECORD, but every SDA claim here is
    // anchored at 8F=FA (keyChainRecord()'s CA public key index) - a CA
    // index placeholder, not one any real terminal's CA store actually
    // holds. No terminal can validate a certificate chain against a CA
    // index it does not recognise, so claiming SDA here does not buy a
    // completed ODA attempt; it buys a terminal that tries SDA, cannot find
    // the CA key, and some kernels abort the transaction right there rather
    // than falling through to GENERATE AC. That is a worse outcome than
    // claiming no CAM at all: the 1800/no-ODA shape above reached GENERATE
    // AC and a receipted (if declined) protocol completion, while the SDA
    // claim risks never getting that far. SDA claimed with real key
    // material to back it is still the right long-term shape for this
    // profile (see AIP_VISA's own "documented later option" for the same
    // idea applied to Visa) - it is just not safe to claim with nothing but
    // a placeholder CA index behind it, so this constant goes back to
    // claiming no CAM. Byte 2's 0x80 is unrelated to any of this and stays
    // set - see the next paragraph.
    //
    // 0x80 in byte 2 is NOT an ODA bit at all - it is Mastercard's own
    // "EMV mode supported" bit, and a card that leaves it clear never
    // reaches the ODA question in the first place; the kernel drops straight
    // to its MSD-equivalent flow. That bit must stay set regardless of what
    // byte 1 claims.
    //
    // mastercardGpoFromCard() does not run clearOdaKeepSda() over this
    // default base the way it still does over a typed "aip" box: that mask
    // exists to strip DDA/IssuerAuth/CDA from a captured or hand-typed claim
    // this engine has no chain to back, and this base has nothing left in
    // that mask to strip now that SDA is gone too. The boxed-AIP path (see
    // scriptedMastercardGpo_honoursATypedAipBox) is unaffected - it still
    // gets the strip, and still has SDA to lose from it if the box sets it.
    private static final String AIP_MC = "1880";

    // Visa 58 00. b8 is mag-stripe, b7 is qVSDC. 0x58 = qVSDC + CV + TRM.
    //
    // qVSDC STAYS SET even though 0x40 is also the SDA bit and no certificate
    // exists to satisfy SDA. A Visa kernel needs qVSDC or it rejects the app, so
    // the bit cannot be cleared the way Mastercard's can. The consequence is a
    // failed ODA attempt, the TVR bit, and the CTQ's b6 sending the tap online -
    // which is why the CID below follows the key rather than a constant.
    //
    // Because of exactly that, this is no longer what a Visa slot gets by
    // default - MainActivity.msdDefault() now starts Visa on MSD (1880) and
    // leaves this constant reachable only by typing 0 into the per-slot MSD
    // box. The constant itself, and its bug, are unchanged; only which path a
    // fresh Visa tap takes without being asked has moved.
    //
    // DOCUMENTED LATER OPTION, NOT DONE HERE: qVSDC's ODA failure is a missing
    // certificate, not an unfixable architectural gap - a card's own DDA
    // chain (an ICC key pair plus an issuer cert signed by a CA this app
    // injects, the same shape DumpChain/OdaVerifier/CaKeySet already parse
    // and verify for the asset-card dump path) would let this profile answer
    // INTERNAL AUTHENTICATE for real and clear the SDA/DDA bits correctly -
    // SDA clear, DDA set, backed by an actual signature - instead of leaving
    // 0x40 overloaded between "qVSDC supported" and "SDA supported, with no
    // certificate to back it." That is new plumbing specific to this
    // script-driven Visa profile (its own key pair, its own cert, its own
    // CA entry) and is not part of this change.
    private static final String AIP_VISA = "5800";

    // THE SHARED MSD AIP - VISA AND AMEX ONLY NOW. Mastercard's own live MSD
    // builder (ShadowApduService.mastercardMsdGpo()) went back to its own
    // literal (see that method's own doc) after a real tap served this
    // constant and the kernel stopped dead at GPO - no READ RECORD, no
    // GENERATE AC, nothing after the GPO response. This constant's own byte
    // values are UNCHANGED by that; only who still reads it changed.
    //
    // 00 00: byte 1 claims nothing at all - no CV, no TRM, no RFU bit kept
    // "in case a picky kernel wants it" - and byte 2 claims nothing either.
    // This replaced ProfileVisa.msdAip()'s own 18 80 and ProfileAmex's AIP
    // (18 80), and briefly AIP_MC_MSD (58 40) too - three brand-specific
    // literals that each argued for keeping CV/TRM/an RFU bit "just in
    // case," none of it tested against a real terminal in MSD mode at the
    // time. Mastercard's own real-tap result is why AIP_MC_MSD came back
    // instead of staying unified here - Visa and Amex have not had the same
    // test yet, so this constant stands for them until they do.
    //
    // Byte 2 matters differently per brand and this value is deliberately
    // the SAME 0x00 for everyone it still serves, not a per-brand-derived
    // one: under Mastercard's own kernel 0x00 IS MSD (0x80 is the EMV-mode
    // bit, so clearing it is exactly what MSD wants - see AIP_MC's own doc)
    // - which is also why byte 2 was never the problem with Mastercard's
    // real-tap failure above; byte 1 dropping CV/TRM/SDA entirely is the
    // one under suspicion there, and AIP_MC_MSD's reinstated byte 1 (0x58)
    // is what actually changed back. Under Visa and ExpressPay 0x80 is
    // called the MSD bit instead (the opposite polarity), so byte 2 = 0x00
    // there is simply "claim nothing," the same reasoning as byte 1.
    static final String AIP_MSD = "0000";

    // One AFL entry, TLV-wrapped: SFI 1, rec 1 to 1, none for offline auth.
    private static final String AFL_ONE = "940408010100";

    // The same AFL entry RAW, for format 1. A tag 80 body is AIP || AFL with no
    // inner TLVs - the 94 wrapper is format 2 shape and belongs only in a 77.
    private static final String AFL_RAW = "08010100";

    // Accessor for the service's own GPO builder (ShadowApduService
    // mastercardGpoFromCard()), which assembles a 77 from scratch rather than
    // replaying the canned script line and needs the same AIP bytes this
    // class already carries, not a second hand-typed copy. AFL_RAW's own
    // equivalent accessor (aflOneRaw()) was dead code - deleted; AFL_RAW
    // itself is still read directly below.
    static byte[] aipMc() { return Hex.hex(AIP_MC); }

    // Visa CTQ (9F6C): 30 = go online and switch interface if ODA fails.
    // VISA ONLY - in Kernel 2 the same tag is the mag-stripe app version.
    private static final String CTQ_VISA = "9F6C023080";

    private static final CardProfile[] ALL = {
            new ProfileMastercard(),
            new ProfileVisa(),
            new ProfileAmex(),
    };

    private Profiles() { }

    // Selector entries, AUTOMATICO first like the reference app.
    public static String[] names() {
        String[] out = new String[ALL.length + 1];
        out[0] = AUTO;
        for (int i = 0; i < ALL.length; i++) out[i + 1] = ALL[i].name();
        return out;
    }

    public static CardProfile byName(String name) {
        if (name == null) return null;
        for (CardProfile p : ALL) if (p.name().equalsIgnoreCase(name.trim())) return p;
        return null;
    }

    // The profile a PAN belongs to, or null when no prefix matches.
    public static CardProfile forPan(String pan) {
        if (pan == null || pan.isEmpty()) return null;
        for (CardProfile p : ALL) if (p.matches(pan)) return p;
        return null;
    }

    // The profile an AID belongs to, or null. Used to sanity-check a typed AID.
    public static CardProfile forAid(String aid) {
        if (aid == null || aid.isEmpty()) return null;
        for (CardProfile p : ALL) if (p.matchesAid(aid)) return p;
        return null;
    }

    // ---------- shared builders ----------

    static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02X", b & 0xFF));
        return sb.toString();
    }

    private static byte[] cat(byte[]... arrs) {
        int n = 0;
        for (byte[] a : arrs) n += a.length;
        byte[] out = new byte[n];
        int p = 0;
        for (byte[] a : arrs) { System.arraycopy(a, 0, out, p, a.length); p += a.length; }
        return out;
    }

    static byte[] tlv(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if ((tag & 0xFF00) != 0) {
            o.write((tag >> 8) & 0xFF);
            o.write(tag & 0xFF);
        } else {
            o.write(tag & 0xFF);
        }
        int n = v.length;
        if (n < 0x80) o.write(n);
        else if (n <= 0xFF) { o.write(0x81); o.write(n); }
        else { o.write(0x82); o.write((n >> 8) & 0xFF); o.write(n & 0xFF); }
        o.write(v, 0, n);
        return o.toByteArray();
    }

    // Bitmap of `len` bits starting at `from`, MSB first. Used by the Kernel 2
    // MSD record to describe where the terminal patches the CSC, ATC and nUN.
    // Derived from the real offsets so the bitmap cannot drift from the layout.
    static byte[] bits(int from, int len) {
        byte[] b = new byte[(from + len + 7) / 8];
        for (int i = 0; i < len; i++) {
            int p = from + i;
            b[p / 8] |= (byte) (0x80 >> (p % 8));
        }
        return b;
    }

    // SELECT PPSE line. The response is passed as hex so a constant can be used.
    static String selectPpse(String ppseHex) {
        return "00A404000E" + PPSE + "=" + ppseHex + "9000";
    }

    // A one-applet directory around an AID, with no label.
    //
    // 9F2A names the kernel by identifier so the terminal does not have to infer
    // it from the AID. It is required on a directory this app BUILDS: Visa's
    // qVSDC kernel is 3, and without the tag a reader falls back to its AID
    // table and can land on a different kernel than the one the AIP and GPO
    // were shaped for. Replayed directories (Mastercard, Amex) are the plastic's
    // own bytes and keep whatever the card carried.
    //
    // The value is one byte and comes from kernelFor(), so the id cannot drift
    // from the AID in the same entry.
    static byte[] oneAppPpse(String aidHex) {
        byte[] entry = cat(
                tlv(0x4F, Hex.hex(aidHex)),
                tlv(0x87, new byte[]{0x01}),
                tlv(0x9F2A, new byte[]{(byte) kernelFor(aidHex)}));
        byte[] dir = tlv(0xBF0C, tlv(0x61, entry));
        return tlv(0x6F, cat(tlv(0x84, Hex.hex(PPSE)), tlv(0xA5, dir)));
    }

    // F03: Mastercard's and Amex's FCI, built from the AID actually selected
    // and the label argument, instead of baking both into a hand-typed
    // constant the way the two profiles used to. Tag 84 is the AID, 50 the
    // label - same tag labelFci() (below) uses for Visa. 5F2D is Language
    // Preference, not the label - "en", matching AssetCardEngine:360, not
    // the label argument.
    //
    // extra is an optional caller-built TLV (Amex's 9F2A kernel id) appended
    // inside the same A5, or null for Mastercard, which carries none.
    static byte[] selectedFci(String aidHex, String label, byte[] extra) {
        String l = (label == null || label.isEmpty()) ? "CARD" : label;
        if (l.length() > 16) l = l.substring(0, 16);
        byte[] prop = cat(
                tlv(0x50, l.getBytes(StandardCharsets.US_ASCII)),
                tlv(0x5F2D, Hex.hex("656E")),
                tlv(0x9F38, Hex.hex(ShadowApduService.CDOL1)),
                tlv(0x87, new byte[]{0x01}));
        if (extra != null) prop = cat(prop, extra);
        return tlv(0x6F, cat(tlv(0x84, Hex.hex(aidHex)), tlv(0xA5, prop)));
    }

    // A label-only FCI with no 9F38, so the terminal sends a PDOL-free GPO.
    static byte[] labelFci(String aidHex, String label) {
        String l = (label == null || label.isEmpty()) ? "CARD" : label;
        if (l.length() > 16) l = l.substring(0, 16);
        byte[] prop = cat(
                tlv(0x50, l.getBytes(StandardCharsets.US_ASCII)),
                tlv(0x87, new byte[]{0x01}));
        return tlv(0x6F, cat(tlv(0x84, Hex.hex(aidHex)), tlv(0xA5, prop)));
    }

    // Kernel 2 GPO in format 2, with a caller-supplied AIP: AIP and AFL only.
    // The AIP is a parameter because the MSD path cannot use the profile
    // constant. The AC is NOT here - Kernel 2 puts it in GENERATE AC.
    static String gpoWithAip(String aip, String atc) {
        String body = "8202" + aip + AFL_ONE;
        return "80A80000=77" + String.format("%02X", body.length() / 2) + body + "9000";
    }

    // Mastercard GPO on the profile AIP. ARQC unused, see gpoVisa() below -
    // Kernel 2 puts the cryptogram in GENERATE AC, not the GPO.
    static String gpoMastercard(String atc, String arqc) {
        return gpoWithAip(AIP_MC, atc);
    }

    // Amex MSD GPO: FORMAT 1. Raw AIP || AFL, no 82, no 94. A 77 carrying only
    // 82 and 94 is format 2 shape and a mag-stripe kernel rejects it.
    static String gpoAmex(String aip, String atc) {
        String body = aip + AFL_RAW;
        return "80A80000=80" + String.format("%02X", body.length() / 2) + body + "9000";
    }

    // Visa qVSDC GPO: AIP, AFL, AC, IAD and CTQ. qVSDC folds the decision into
    // the GPO, so the cryptogram and CID belong here and there is no GENERATE
    // AC round trip. Both lengths are computed.
    //
    // THE CID FOLLOWS THE CRYPTOGRAM. It used to be a hardcoded 9F270140 - TC
    // always - even when a real ARQC was being carried in the same template. A
    // qVSDC kernel treats a TC from a card with no DDA bit as a failed offline
    // authentication and has no TVR/TAC path to fall back on, so the tap died
    // with a correct ARQC sitting right next to it. Eight zero bytes mean no
    // key, and only then is TC the honest answer.
    static String gpoVisa(String iad, String atc, String arqc) {
        boolean keyed = arqc != null && arqc.length() == 16 && !arqc.matches("0{16}");
        String cid = keyed ? "80" : "40";
        String body = "8202" + AIP_VISA
                + AFL_ONE
                + "9F2608" + arqc
                + "9F2701" + cid
                + "9F3602" + atc
                + "9F10" + String.format("%02X", iad.length() / 2) + iad
                + CTQ_VISA;
        return "80A80000=77" + String.format("%02X", body.length() / 2) + body + "9000";
    }

    // Kernel id for an AID, used by oneAppPpse() to fill 9F2A.
    //
    // The contactless kernels are numbered by scheme: 2 Mastercard, 3 Visa
    // qVSDC, 4 ExpressPay, 5 JCB, 6 Discover, 7 UnionPay. A Visa AID used to
    // fall through to the 7 branch here, which put UnionPay's id in a Visa
    // directory - the terminal then picked a kernel the AIP and GPO were not
    // shaped for. The default is 3 because every AID that reaches this call
    // comes from a profile, and the unrecognised-prefix fallback is Mastercard.
    static int kernelFor(String aidHex) {
        String a = aidHex == null ? "" : aidHex.toUpperCase();
        if (a.startsWith("A000000152")) return 6;
        if (a.startsWith("A000000065")) return 5;
        if (a.startsWith("A000000025")) return 4;
        if (a.startsWith("A000000333")) return 7;
        if (a.startsWith("A000000004")) return 2;
        if (a.startsWith("A000000015")) return 6;
        return 3;
    }

    // Convenience for a caller holding bytes rather than hex.
    static String of(byte[] d) { return hex(Arrays.copyOf(d, d.length)); }
}
