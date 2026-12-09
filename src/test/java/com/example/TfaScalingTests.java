package com.example;

import com.example.enemydata.tfa.ArchiveGuardian;
import com.example.enemydata.tfa.InertGuardian;
import com.example.enemydata.tfa.Moia;
import net.runelite.api.gameval.NpcID;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TfaScalingTests {
    /** Moia's hitpoints for team sizes 1..8 (per OSRS wiki). */
    private static final int[] MOIA_HP = { 1900, 1900, 2760, 3550, 4350, 5150, 5950, 6750 };

    private static Moia moia(int partySize) {
        return new Moia(new TestNPC(NpcID.TFA_MOIA), partySize);
    }

    @Test
    public void inertGuardianScalesWithPartySize() {
        // Solo, +45% for three (rounded to the nearest 10), +45% + 5 x 42 for eight.
        int[][] cases = { { 1, 150 }, { 3, 220 }, { 8, 530 } };
        for (int[] c : cases) {
            InertGuardian guardian = new InertGuardian(new TestNPC(InertGuardian.ACTIVE), c[0]);
            assertEquals("team=" + c[0], c[1], guardian.getScaledHealth());
            assertEquals("team=" + c[0], c[1], guardian.getCurrentHealth());
        }
    }

    @Test
    public void moiaScalingMatchesWikiForEveryTeamSize() {
        for (int team = 1; team <= 8; team++) {
            Moia moia = moia(team);
            assertEquals("team=" + team, MOIA_HP[team - 1], moia.getScaledHealth());
            assertEquals("team=" + team, MOIA_HP[team - 1], moia.getCurrentHealth());
        }
    }

    @Test
    public void moiaHighlightsWhenPredictionCrossesPhaseThreshold() {
        Moia moia = moia(1);

        // 34% of 1900 is 646, so 647 is still phase one.
        assertFalse(moia.shouldHighlight());
        moia.queueDamage(1253);
        assertFalse("647 is still above the phase threshold", moia.shouldHighlight());
        moia.queueDamage(1);
        assertTrue("646 crosses into the final phase", moia.shouldHighlight());
        assertEquals("no hitsplat has landed yet", 1900, moia.getCurrentHealth());
    }

    @Test
    public void moiaPhaseHighlightClearsOnRealHitsplat() {
        Moia moia = moia(1);

        moia.queueDamage(1254);
        assertTrue(moia.shouldHighlight());

        moia.hit(1254);
        assertEquals(646, moia.getCurrentHealth());
        assertFalse("the highlight is only the phase warning", moia.shouldHighlight());
    }

    @Test
    public void moiaPhaseWarningIsNotRaisedAgainInsideFinalPhase() {
        Moia moia = moia(1);
        moia.queueDamage(1254);
        moia.hit(1254);

        moia.queueDamage(100);
        assertFalse("already in the final phase, and the hit is not lethal", moia.shouldHighlight());
    }

    @Test
    public void moiaHighlightsLethalPredictionOutsideFinalPhase() {
        Moia moia = moia(1);

        moia.queueDamage(1900);

        assertTrue(moia.shouldHighlight());
    }

    @Test
    public void moiaFinalPhaseThresholdIsExactForEveryTeamSize() {
        for (int team = 1; team <= 8; team++) {
            int maxHp = MOIA_HP[team - 1];
            // Largest hp that is still <= 34% of max.
            int threshold = maxHp * 34 / 100;

            Moia moia = moia(team);
            moia.queueDamage(maxHp - threshold - 1);
            assertFalse("team=" + team + " predicted hp=" + (threshold + 1), moia.shouldHighlight());
            moia.queueDamage(1);
            assertTrue("team=" + team + " predicted hp=" + threshold, moia.shouldHighlight());
        }
    }

    @Test
    public void archiveGuardianGroundHpRoundsHalfUpToNearestTen() {
        // 8-player grounded HP is 1100 * 3.55 = 3905 -> 3910. A naive double
        // multiplier computes 3904.99... and rounds down, so this guards the
        // integer form of TfaEnemy.scaleHealth.
        ArchiveGuardian guardian = new ArchiveGuardian(new TestNPC(NpcID.TFA_GUARDIAN), 8);
        assertEquals(1950, guardian.getCurrentHealth());

        guardian.onNpcChanged(NpcID.TFA_GUARDIAN, NpcID.TFA_GUARDIAN_UNSHIELDED);
        assertEquals(3910, guardian.getCurrentHealth());
    }

    @Test
    public void archiveGuardianKeepsTrueHpAcrossShieldPhases() {
        ArchiveGuardian guardian = new ArchiveGuardian(new TestNPC(NpcID.TFA_GUARDIAN), 1);
        assertEquals("starts shielded", 550, guardian.getCurrentHealth());

        guardian.onNpcChanged(NpcID.TFA_GUARDIAN, NpcID.TFA_GUARDIAN_UNSHIELDED);
        assertEquals("grounded at full true hp", 1100, guardian.getCurrentHealth());
        guardian.hit(300);

        guardian.onNpcChanged(NpcID.TFA_GUARDIAN_UNSHIELDED, NpcID.TFA_GUARDIAN);
        assertEquals("shield refills when airborne again", 550, guardian.getCurrentHealth());
        guardian.hit(100);

        guardian.onNpcChanged(NpcID.TFA_GUARDIAN, NpcID.TFA_GUARDIAN_UNSHIELDED);
        assertEquals("true hp damage carries over", 800, guardian.getCurrentHealth());
    }

    @Test
    public void archiveGuardianPhaseChangeClearsPrediction() {
        ArchiveGuardian guardian = new ArchiveGuardian(new TestNPC(NpcID.TFA_GUARDIAN), 1);
        guardian.queueDamage(550);
        assertTrue("lethal to the shield", guardian.shouldHighlight());

        guardian.onNpcChanged(NpcID.TFA_GUARDIAN, NpcID.TFA_GUARDIAN_UNSHIELDED);
        assertFalse(guardian.shouldHighlight());

        guardian.queueDamage(1100);
        assertTrue("lethal to the true hp", guardian.shouldHighlight());
        guardian.onNpcChanged(NpcID.TFA_GUARDIAN_UNSHIELDED, NpcID.TFA_GUARDIAN);
        assertFalse(guardian.shouldHighlight());
    }
}
