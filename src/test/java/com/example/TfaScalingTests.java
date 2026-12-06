package com.example;

import com.example.enemydata.tfa.ArchiveGuardian;
import com.example.enemydata.tfa.InertGuardian;
import com.example.enemydata.tfa.Moia;
import com.example.utils.Predictor;
import net.runelite.api.Client;
import net.runelite.api.Skill;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TfaScalingTests {
    @Test
    public void reloadsPartySizeWhenBossActivates() {
        Map<Integer, Integer> varbits = new HashMap<>();
        Client client = proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });

        TestNPC npc = new TestNPC(16657);
        ArchiveGuardian guardian = new ArchiveGuardian(npc);
        guardian.syncFromClient(client);
        assertEquals(550, guardian.getShieldHealth());

        // Two other alive players join: 3-player scaling should apply on activation.
        varbits.put(VarbitID.TFA_CLIENT_P0 + 1, 20);
        varbits.put(VarbitID.TFA_CLIENT_P0 + 2, 15);
        guardian.onNpcChanged(16657, 16659, client);

        assertEquals(800, guardian.getShieldHealth());
        assertEquals(1600, guardian.getTrueHealth());

        guardian.onInertGuardianDestroyed();
        assertEquals(320, guardian.getQueuedDamage());
    }

    @Test
    public void inertGuardianScalesWithPartySize() {
        Map<Integer, Integer> varbits = new HashMap<>();
        Client client = proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });

        InertGuardian guardian = new InertGuardian(new TestNPC(16661));
        guardian.syncFromClient(client);
        assertEquals(150, guardian.getScaledHealth());
        assertEquals(150, guardian.getCurrentHealth());

        // Three-player team: +45% over the base 150, rounded to the nearest 10.
        varbits.put(VarbitID.TFA_CLIENT_P0 + 1, 20);
        varbits.put(VarbitID.TFA_CLIENT_P0 + 2, 15);
        guardian.syncFromClient(client);
        assertEquals(220, guardian.getScaledHealth());
        assertEquals(220, guardian.getCurrentHealth());

        // Eight-player team: +45% + 5 x 42 percentage points.
        for (int i = 3; i < 8; i++) {
            varbits.put(VarbitID.TFA_CLIENT_P0 + i, 20);
        }
        guardian.syncFromClient(client);
        assertEquals(530, guardian.getScaledHealth());
        assertEquals(530, guardian.getCurrentHealth());
    }

    @Test
    public void inertGuardianPracticeModeGrantsReducedHitpointsXp() {
        Map<Integer, Integer> varbits = new HashMap<>();
        // Practice mode: TFA_PREFERRED_MODE = 1
        varbits.put(VarbitID.TFA_PREFERRED_MODE, 1);
        Client client = proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });

        InertGuardian guardian = new InertGuardian(new TestNPC(16662));
        guardian.syncFromClient(client);
        assertEquals(0.2, guardian.getModifier(), 1e-9);

        Predictor.Properties props = new Predictor.Properties(
                Skill.HITPOINTS, false, false, guardian.getModifier());
        // In-game 150 damage only grants 40 hp xp, a fifth of the usual 200.
        assertEquals(40, Predictor.computeDrop(150, props));
        assertEquals(150, Predictor.findHit(40, props).hit);
    }

    @Test
    public void inertGuardianNormalModeGrantsFullHitpointsXp() {
        Map<Integer, Integer> varbits = new HashMap<>();
        // Normal mode: TFA_PREFERRED_MODE = 0
        varbits.put(VarbitID.TFA_PREFERRED_MODE, 0);
        Client client = proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });

        InertGuardian guardian = new InertGuardian(new TestNPC(16662));
        guardian.syncFromClient(client);
        assertEquals(1.0, guardian.getModifier(), 1e-9);

        Predictor.Properties props = new Predictor.Properties(
                Skill.HITPOINTS, false, false, guardian.getModifier());
        // 150 damage grants 200 hp xp at full modifier
        assertEquals(200, Predictor.computeDrop(150, props));
        assertEquals(150, Predictor.findHit(200, props).hit);
    }

    @Test
    public void moiaScalesWithPartySize() {
        Map<Integer, Integer> varbits = new HashMap<>();
        Client client = proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });

        Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
        moia.syncFromClient(client);
        assertEquals(1900, moia.getScaledHealth());
        assertEquals(1900, moia.getCurrentHealth());

        // Three-player team.
        varbits.put(VarbitID.TFA_CLIENT_P0 + 1, 20);
        varbits.put(VarbitID.TFA_CLIENT_P0 + 2, 15);
        moia.syncFromClient(client);
        assertEquals(2760, moia.getScaledHealth());
        assertEquals(2760, moia.getCurrentHealth());

        // Eight-player team.
        for (int i = 3; i < 8; i++) {
            varbits.put(VarbitID.TFA_CLIENT_P0 + i, 20);
        }
        moia.syncFromClient(client);
        assertEquals(6750, moia.getScaledHealth());
        assertEquals(6750, moia.getCurrentHealth());
    }

    @Test
    public void moiaGrantsReducedHitpointsXp() {
        Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
        moia.scaledHealth = 1900;
        // Base combat modifier for these stats is 1.1; the raid awards a fifth.
        assertEquals(0.22, moia.getModifier(), 1e-9);

        Predictor.Properties props = new Predictor.Properties(
                Skill.HITPOINTS, false, false, moia.getModifier());
        // In-game 45 damage only granted 13 hp xp (in-game log).
        assertEquals(13, Predictor.computeDrop(45, props));
    }

    @Test
    public void moiaHighlightsWhenPredictionCrossesPhaseThreshold() {
        Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
        moia.scaledHealth = 1900;
        moia.setCurrentHealth(1900);

        // 34% of 1900 is 646, so 647 is still phase one.
        assertFalse(moia.shouldHighlight());
        moia.queueDamage(1253);
        assertFalse("647 is still above the phase threshold", moia.shouldHighlight());
        moia.queueDamage(1);
        assertTrue("646 crosses into the final phase", moia.shouldHighlight());
        assertFalse("no hitsplat has landed yet", moia.isFinalPhase());
    }

    @Test
    public void moiaPhaseHighlightClearsOnRealHitsplat() {
        Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
        moia.scaledHealth = 1900;
        moia.setCurrentHealth(1900);

        moia.queueDamage(1254);
        assertTrue(moia.shouldHighlight());

        moia.hit(1254);
        assertTrue(moia.isFinalPhase());
        assertFalse("the highlight is only the phase warning", moia.shouldHighlight());
    }

    @Test
    public void moiaHighlightsLethalPredictionOutsideFinalPhase() {
        Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
        moia.scaledHealth = 1900;
        moia.setCurrentHealth(1900);

        moia.queueDamage(1900);

        assertFalse(moia.isFinalPhase());
        assertTrue(moia.shouldHighlight());
    }

    @Test
    public void moiaFinalPhaseThresholdIsExactForEveryTeamSize() {
        int[] teamHp = { 1900, 1900, 2760, 3550, 4350, 5150, 5950, 6750 };
        Random random = new Random(16667);
        for (int scale : teamHp) {
            Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
            moia.scaledHealth = scale;
            int threshold = (int) ((long) scale * 34 / 100);
            for (int i = 0; i < 250; i++) {
                int health = random.nextInt(scale + 1);
                moia.setCurrentHealth(health);
                boolean expected = health <= threshold;
                assertEquals("scale=" + scale + " hp=" + health, expected, moia.isFinalPhase());
            }
        }
    }

    @Test
    public void teamSizeScalingMatchesWikiForEverySize() {
        int[] expected = { 1900, 1900, 2760, 3550, 4350, 5150, 5950, 6750 };
        for (int team = 1; team <= 8; team++) {
            Client client = partyClient(team);
            Moia moia = new Moia(new TestNPC(NpcID.TFA_MOIA));
            moia.syncFromClient(client);
            assertEquals("team=" + team, expected[team - 1], moia.getScaledHealth());
        }
    }

    @Test
    public void archiveGuardianGroundHpRoundsHalfUpToNearestTen() {
        // 8-player grounded HP is 1100 * 3.55 = 3905 -> 3910. A naive double
        // multiplier computes 3904.99... and rounds down, so this guards the
        // integer form of TfaEnemy.scaleHealth.
        ArchiveGuardian guardian = new ArchiveGuardian(new TestNPC(NpcID.TFA_GUARDIAN_START));
        guardian.syncFromClient(partyClient(8));
        assertEquals(1950, guardian.getShieldHealth());
        assertEquals(3910, guardian.getTrueHealth());
    }

    private static Client partyClient(int size) {
        Map<Integer, Integer> varbits = new HashMap<>();
        for (int i = 1; i < size; i++) {
            varbits.put(VarbitID.TFA_CLIENT_P0 + i, 20);
        }
        return proxy(Client.class, (proxy, method, args) -> {
            if (method.getName().equals("getVarbitValue")) {
                return varbits.getOrDefault((int) args[0], 0);
            }
            return method.getReturnType() == int.class ? 0 : null;
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(
                TfaScalingTests.class.getClassLoader(),
                new Class<?>[] { type },
                handler);
    }
}
