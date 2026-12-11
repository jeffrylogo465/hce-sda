package de.androidcrypto.android_hce_emulate_a_creditcard;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Prefs.migrateAipMcOnce(): the one-shot rewrite of a slot's own "aip" box
 * off Profiles.AIP_MC's retired 5880 value (SDA claimed, anchored at a CA
 * index no real terminal holds) onto its current 1880 value (no CAM claimed
 * at all - see Profiles.AIP_MC's own doc). A constant fix alone does not
 * reach an already-saved card: mastercardGpoFromCard()'s isTypedBox path
 * reads the "aip" box ahead of the constant, so a slot saved while AIP_MC
 * was 5880 would otherwise keep replaying that retired claim forever.
 *
 * The seed below writes straight to the plaintext shadow file ("hce_card")
 * BEFORE the first Prefs.get() of this test, the same state an app upgrade
 * actually hands this migration - rows saved by an older build, read for
 * the first time under the new one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PrefsAipMcMigrationTest {

    private Context ctx;

    @Before
    public void setUp() {
        ctx = RuntimeEnvironment.getApplication();
        Prefs.reset(ctx);
    }

    private void seedPlainShadow(int cardCount, String... aipPairs) {
        SharedPreferences.Editor e = ctx.getSharedPreferences("hce_card", Context.MODE_PRIVATE)
                .edit()
                .putInt("card_count", cardCount);
        for (int i = 0; i + 1 < aipPairs.length; i += 2) {
            e.putString(aipPairs[i], aipPairs[i + 1]);
        }
        e.commit();
    }

    @Test
    public void rewritesAnExact5880SlotTo1880() {
        seedPlainShadow(1, "card0_aip", "5880");

        SharedPreferences store = Prefs.get(ctx);

        assertEquals("1880", store.getString("card0_aip", null));
    }

    @Test
    public void leavesEveryOtherAipValueAlone() {
        // card1: a typed probe value, not the retired constant - must survive.
        // card2: already 1880 - a no-op rewrite, not a missing one.
        seedPlainShadow(3,
                "card0_aip", "5880",
                "card1_aip", "7D00",
                "card2_aip", "1880");

        SharedPreferences store = Prefs.get(ctx);

        assertEquals("1880", store.getString("card0_aip", null));
        assertEquals("7D00", store.getString("card1_aip", null));
        assertEquals("1880", store.getString("card2_aip", null));
    }

    @Test
    public void onlyTouchesSlotsUnderCardCount() {
        // card1 is beyond card_count (1) and must not be touched or read as
        // if it were a live slot.
        seedPlainShadow(1, "card0_aip", "5880", "card1_aip", "5880");

        SharedPreferences store = Prefs.get(ctx);

        assertEquals("1880", store.getString("card0_aip", null));
        assertEquals("5880", store.getString("card1_aip", null));
    }

    @Test
    public void runsOnlyOnce_aSecondGetDoesNotReRewriteAManuallyRestoredValue() {
        seedPlainShadow(1, "card0_aip", "5880");

        // First get() runs the migration and rewrites the slot.
        Prefs.get(ctx);

        // Simulate the user typing the retired value back in on purpose,
        // after the one-shot migration has already run.
        Prefs.get(ctx).edit().putString("card0_aip", "5880").commit();

        // A second process start (new cache) must not re-rewrite it: the
        // migration flag already landed in the same store on the first run.
        Prefs.reset(ctx);
        // reset() clears the encrypted-side flag by deleting that file, but
        // the plaintext shadow - where the migration flag also landed via
        // write-through - still remembers it ran.
        SharedPreferences store = Prefs.get(ctx);

        assertEquals("5880", store.getString("card0_aip", null));
    }
}
