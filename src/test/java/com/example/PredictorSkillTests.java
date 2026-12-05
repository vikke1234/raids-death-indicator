package com.example;

import com.example.utils.DamageHandler;
import com.example.utils.DamageHandler.SkillPrediction;
import com.example.utils.Predictor;
import net.runelite.api.Skill;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Randomised coverage for reading a single hit out of several xp streams.
 *
 * <p>Batching skills only helps because they award different amounts of xp per
 * point of damage. These tests pin that ordering, the per-skill resolution, and
 * the rule that turns the per-skill predictions into one damage number.</p>
 */
public class PredictorSkillTests {
    private static final long SEED = 20261205L;
    private static final int ITERATIONS = 20_000;
    private static final Skill[] COMBAT = { Skill.ATTACK, Skill.STRENGTH, Skill.RANGED };

    private static Predictor.Properties props(Skill skill, double scaling) {
        return new Predictor.Properties(skill, false, false, scaling);
    }

    private static Predictor.Properties poweredStaff(double scaling) {
        return new Predictor.Properties(Skill.MAGIC, false, true, scaling);
    }

    private static int xp(int hit, Predictor.Properties properties) {
        return Predictor.computePrecise(hit, properties);
    }

    @Test
    public void combatXpResolvesDamageThreeTimesFinerThanHitpoints() {
        // Deterministic anchor: 4.0 xp is 1 melee/ranged damage or 3 hp damage.
        assertEquals(40, xp(1, props(Skill.RANGED, 1.0)));
        assertEquals(40, xp(3, props(Skill.HITPOINTS, 1.0)));

        // So the same 4-xp drop pins Ranged to a hit but leaves Hitpoints three wide.
        assertEquals(1, Predictor.findHit(4, props(Skill.RANGED, 1.0)).hit);
        assertEquals(3, Predictor.findHit(4, props(Skill.HITPOINTS, 1.0)).hit);
    }

    @Test
    public void combatXpBeatsHitpointsForRandomHitsAndScalings() {
        Random random = new Random(SEED);
        for (int i = 0; i < ITERATIONS; i++) {
            int hit = 1 + random.nextInt(400);
            double scaling = 0.2 + random.nextDouble() * 1.8;
            int hp = xp(hit, props(Skill.HITPOINTS, scaling));
            for (Skill skill : COMBAT) {
                int combat = xp(hit, props(skill, scaling));
                assertTrue(skill + " hit=" + hit + " scaling=" + scaling
                                + " combat=" + combat + " hp=" + hp,
                        combat > 2 * hp);
            }
        }
    }

    @Test
    public void skillPrecisionOrderingHoldsForRandomHitsAndScalings() {
        Random random = new Random(SEED + 1);
        for (int i = 0; i < ITERATIONS; i++) {
            int hit = 1 + random.nextInt(400);
            double scaling = 0.2 + random.nextDouble() * 1.8;
            int hp = xp(hit, props(Skill.HITPOINTS, scaling));
            int magic = xp(hit, poweredStaff(scaling));
            int ranged = xp(hit, props(Skill.RANGED, scaling));
            assertTrue("magic=" + magic + " hp=" + hp, magic > hp);
            assertTrue("ranged=" + ranged + " magic=" + magic, ranged > magic);
        }
    }

    @Test
    public void chooseHitPrefersCalibratedThenMostPrecise() {
        Random random = new Random(SEED + 2);
        for (int i = 0; i < ITERATIONS; i++) {
            int n = 1 + random.nextInt(6);
            List<SkillPrediction> predictions = new ArrayList<>();
            Integer expectedCalibrated = null;
            int expectedMostPrecise = 0;
            int bestRate = Integer.MIN_VALUE;
            for (int j = 0; j < n; j++) {
                int damage = random.nextInt(1000);
                boolean calibrated = random.nextBoolean();
                int rate = random.nextInt(100);
                predictions.add(new SkillPrediction(damage, calibrated, rate));
                if (calibrated) {
                    expectedCalibrated = expectedCalibrated == null
                            ? damage
                            : Math.min(expectedCalibrated, damage);
                }
                if (rate > bestRate) {
                    bestRate = rate;
                    expectedMostPrecise = damage;
                }
            }
            int expected = expectedCalibrated != null ? expectedCalibrated : expectedMostPrecise;
            assertEquals(expected, DamageHandler.chooseHit(predictions));
        }
    }

    @Test
    public void chooseHitPrefersTheFinerSkillWhenNothingIsCalibrated() {
        Random random = new Random(SEED + 3);
        for (int i = 0; i < ITERATIONS; i++) {
            int coarse = random.nextInt(500);
            int fine = random.nextInt(500);
            int coarseRate = random.nextInt(50);
            int fineRate = coarseRate + 1 + random.nextInt(50);
            List<SkillPrediction> predictions = List.of(
                    new SkillPrediction(coarse, false, coarseRate),
                    new SkillPrediction(fine, false, fineRate));
            assertEquals(fine, DamageHandler.chooseHit(predictions));
        }
    }

    @Test
    public void chooseHitReturnsTheLowestOfSeveralCalibratedTrees() {
        Random random = new Random(SEED + 4);
        for (int i = 0; i < ITERATIONS; i++) {
            int a = random.nextInt(500);
            int b = random.nextInt(500);
            int c = random.nextInt(500);
            List<SkillPrediction> predictions = List.of(
                    new SkillPrediction(a, true, 90),
                    new SkillPrediction(b, true, 10),
                    new SkillPrediction(c, false, 99));
            // both a and b are calibrated, so their minimum wins
            assertEquals(Math.min(a, b), DamageHandler.chooseHit(predictions));
        }
    }

    @Test
    public void allSkillsBatchingBeatsHitpointsOnly() {
        // End-to-end randomised comparison at the Inert Guardian's reduced rate:
        // generate a run of hits, derive each xp stream with the game's flooring,
        // and compare Hitpoints-only against the batched multi-skill prediction.
        double scaling = 0.2;
        int maxHit = 40;
        int n = 50_000;
        Random random = new Random(SEED + 6);
        Predictor hpPredictor = new Predictor();
        Predictor rangedPredictor = new Predictor();
        double cumHp = 0, cumRanged = 0;
        int prevHp = 0, prevRanged = 0;
        long hpError = 0, allError = 0, hpOvershoot = 0, allOvershoot = 0;

        for (int i = 0; i < n; i++) {
            // The prediction tree currently grows without bound at this rate;
            // reset periodically the way the plugin does at fight boundaries.
            if (i % 10 == 0) {
                hpPredictor.reset();
                rangedPredictor.reset();
                cumHp = 0;
                cumRanged = 0;
                prevHp = 0;
                prevRanged = 0;
            }

            int damage = random.nextInt(maxHit + 1);
            cumHp += damage * (4.0 / 3.0) * scaling;
            cumRanged += damage * 4.0 * scaling;
            int floorHp = (int) Math.floor(cumHp);
            int floorRanged = (int) Math.floor(cumRanged);
            int hpDrop = floorHp - prevHp;
            int rangedDrop = floorRanged - prevRanged;
            prevHp = floorHp;
            prevRanged = floorRanged;

            Predictor.Properties hpProps = props(Skill.HITPOINTS, scaling);
            Predictor.Properties rangedProps = props(Skill.RANGED, scaling);
            int hpPrediction = hpDrop == 0 ? 0 : hpPredictor.treePredict(hpDrop, hpProps);
            int rangedPrediction = rangedDrop == 0 ? 0 : rangedPredictor.treePredict(rangedDrop, rangedProps);

            List<SkillPrediction> predictions = new ArrayList<>(2);
            if (hpDrop > 0) {
                predictions.add(new SkillPrediction(hpPrediction,
                        hpPredictor.isAccurate(Skill.HITPOINTS), xp(1, hpProps)));
            }
            if (rangedDrop > 0) {
                predictions.add(new SkillPrediction(rangedPrediction,
                        rangedPredictor.isAccurate(Skill.RANGED), xp(1, rangedProps)));
            }
            int allPrediction = predictions.isEmpty() ? 0 : DamageHandler.chooseHit(predictions);

            hpError += Math.abs(hpPrediction - damage);
            allError += Math.abs(allPrediction - damage);
            if (hpPrediction > damage) {
                hpOvershoot++;
            }
            if (allPrediction > damage) {
                allOvershoot++;
            }
        }

        double hpMae = hpError / (double) n;
        double allMae = allError / (double) n;
        assertTrue("all mae " + allMae + " should be well under hp mae " + hpMae,
                allMae < hpMae * 0.6);
        assertTrue("all overshoots " + allOvershoot + " should be far below hp " + hpOvershoot,
                allOvershoot * 10 < hpOvershoot);
    }

    @Test
    public void skillTreesAreIndependent() {
        Random random = new Random(SEED + 5);
        for (int trial = 0; trial < 2_000; trial++) {
            Predictor predictor = new Predictor();
            for (int i = 0; i < 8; i++) {
                predictor.treePredict(1 + random.nextInt(30), props(Skill.HITPOINTS, 1.0));
            }
            assertFalse(predictor.isAccurate(Skill.RANGED));
        }
    }
}
