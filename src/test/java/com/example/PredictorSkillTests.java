package com.example;

import com.example.utils.DamageHandler;
import com.example.utils.Predictor;
import net.runelite.api.Skill;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class PredictorSkillTests {
    private static final int SEED = 0xC0FFEE;
    private static final int ITERATIONS = 10_000;

    private static Predictor.Properties props(Skill skill, double scaling) {
        return new Predictor.Properties(skill, true, true, scaling);
    }

    private static int xp(int hit, Predictor.Properties props) {
        return Predictor.computePrecise(hit, props) / 10;
    }

    @Test
    public void chooseHitRespectsCalibration() {
        Random random = new Random(SEED);
        for (int i = 0; i < ITERATIONS; i++) {
            int n = 1 + random.nextInt(6);
            List<DamageHandler.SkillPrediction> predictions = new ArrayList<>();
            Integer expectedCalibrated = null;
            int expectedMostPrecise = 0;
            int bestRate = Integer.MIN_VALUE;
            for (int j = 0; j < n; j++) {
                int damage = random.nextInt(1000);
                boolean calibrated = random.nextBoolean();
                int rate = random.nextInt(100);
                predictions.add(new DamageHandler.SkillPrediction(damage, calibrated, rate, damage, damage));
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
            List<DamageHandler.SkillPrediction> predictions = List.of(
                    new DamageHandler.SkillPrediction(coarse, false, coarseRate, coarse, coarse),
                    new DamageHandler.SkillPrediction(fine, false, fineRate, fine, fine));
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
            List<DamageHandler.SkillPrediction> predictions = List.of(
                    new DamageHandler.SkillPrediction(a, true, 90, a, a),
                    new DamageHandler.SkillPrediction(b, true, 10, b, b),
                    new DamageHandler.SkillPrediction(c, false, 99, c, c));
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
        int n = 100_000;
        Random random = new Random(SEED + 6);
        Predictor hpPredictor = new Predictor();
        Predictor rangedPredictor = new Predictor();
        double cumHp = 0, cumRanged = 0;
        int prevHp = 0, prevRanged = 0;
        long hpError = 0, allError = 0, hpOvershoot = 0, allOvershoot = 0;

        for (int i = 0; i < n; i++) {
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

            List<DamageHandler.SkillPrediction> predictions = new ArrayList<>(2);
            if (hpDrop > 0) {
                int hpBracketLo = hpPredictor.treePredictBracket(hpDrop, hpProps)[0];
                int hpBracketHi = hpPredictor.treePredictBracket(hpDrop, hpProps)[1];
                predictions.add(new DamageHandler.SkillPrediction(hpPrediction,
                        hpPredictor.isAccurate(Skill.HITPOINTS), xp(1, hpProps), hpBracketLo, hpBracketHi));
            }
            if (rangedDrop > 0) {
                int rngBracketLo = rangedPredictor.treePredictBracket(rangedDrop, rangedProps)[0];
                int rngBracketHi = rangedPredictor.treePredictBracket(rangedDrop, rangedProps)[1];
                predictions.add(new DamageHandler.SkillPrediction(rangedPrediction,
                        rangedPredictor.isAccurate(Skill.RANGED), xp(1, rangedProps), rngBracketLo, rngBracketHi));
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
        // Joint intersection should not overshoot more than the best single stream.
        // At 0.2 scaling both streams have xpPerDamage=0, so old code picked HP.
        // New joint intersection also picks HP-equivalent (intersection narrows but
        // doesn't change the safe lower bound). Overshoot should not exceed HP-only.
        assertTrue("all overshoots " + allOvershoot + " should not exceed hp " + hpOvershoot,
                allOvershoot <= hpOvershoot);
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
