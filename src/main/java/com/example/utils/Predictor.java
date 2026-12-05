package com.example.utils;

import lombok.AllArgsConstructor;
import lombok.NonNull;
import net.runelite.api.NPC;
import net.runelite.api.Skill;

import java.util.*;

/**
 * Class for computing the internal fraction in xp.
 */
public class Predictor {
    // ConcurrentHashMap so the overlay (EDT) can safely consult the per-skill
    // tree handles while the client thread is mutating them. Tree-internal state
    // is further guarded by synchronizing the methods that touch it (below).
    Map<Skill, PredictionTree> roots;

    @AllArgsConstructor
    public static class Properties {
        public Skill skill;
        public boolean isDefensive;
        public boolean isPoweredStaff;
        public NPC npc;
        /// XP scaling multiplier
        public double scaling;
        /// Flat damage multiplier
        public double multiplier = 1.0;

        public Properties(Skill skill, boolean isDefensive, boolean isPowered, double scaling) {
            this.skill = skill;
            this.isDefensive = isDefensive;
            this.isPoweredStaff = isPowered;
            this.scaling = scaling;
        }
        // TODO: add scaling here?
    }

    public Predictor() {
        roots = new java.util.concurrent.ConcurrentHashMap<>();
    }

    @Deprecated
    public Predictor(double scaling) {
        this();
    }

    @AllArgsConstructor
    public static class Hit {
        public final int hit;
        /**
         * Could be bxp, a case where there both exists for example a 17 xp drop
         * and a 16 xp drop.
         */
        public final boolean possibleBxp;
        /**
         * It must be bxp, e.g. if you've received 18 xp, and it's
         * not possible to receive it without doing 17 + 1.
         */
        public boolean bxp;
    }

    /**
     * Resets all skill prediction trees.
     */
    public synchronized void reset() {
        roots.clear();
    }

    /**
     * Finds the hit that most closely represents the xp drop.
     *
     * @param xp         amount of xp received
     * @param properties
     * @return Upper bound for the hit.
     */
    public static Hit findHit(int xp, Properties properties) {
        boolean possibleBxp = false;
        boolean bxp = false;
        int hit;
        // 200 is a high number, will cover all the possible hits,
        // perhaps one day I'll make it compute the real max hit...
        // Today is not that day.
        for (hit = 0; hit <= 200; hit++) {
            int drop = computeDrop(hit, properties);
            if (drop > xp) {
                hit--;
                bxp = true;
                break;
            }

            if (drop == xp) {
                break;
            }

            int precise = computePrecise(hit, properties);
            // Check if xp + 1 is the real xp
            possibleBxp = (drop + 1) == xp && precise % 10 != 0;
        }

        // TODO add tests
        // NB: this is the raw, XP-derived hit. The enemy damage multiplier
        // (e.g. Nightmare totems taking 2x) is applied to the final predicted
        // damage in treePredict/treePredict2, NOT here — XP is a function of the
        // raw player hit, so the tree calibration and computePrecise math must
        // stay in the raw domain.
        return new Hit(hit, possibleBxp, bxp);
    }

    /**
     * The lowest damage that could have produced the displayed {@code xp} with
     * any carry. A displayed drop of {@code x} is consistent with a damage
     * whose precise tenths lie in {@code [10x - 9, 10x + 9]}; the smallest such
     * damage is the safe lower bound (it is never larger than the real hit).
     *
     * @param xp    displayed xp received
     * @param props properties related to the attack
     * @return the lowest consistent damage (at least 1)
     */
    public static int lowerBoundHit(int xp, Properties props) {
        if (xp <= 0) {
            return 1;
        }
        int lowPrecise = xp * 10 - 9;
        for (int hit = 1; hit <= 200; hit++) {
            if (computePrecise(hit, props) >= lowPrecise) {
                return hit;
            }
        }
        return 200;
    }

    /**
     * Computes the "Jagex" xp drop, i.e. removes the fraction
     *
     * @param precise precise xp drop
     * @return xp drop without a fraction
     */
    public static int convertToJagexDrop(int precise) {
        return precise / 10;
    }

    /**
     * Computes the precise xp drop as a fixed length integer
     * <a href="https://oldschool.runescape.wiki/w/Combat#Experience_gain">OSRS
     * Wiki</a>
     *
     * @param hit   Damage dealt
     * @param props Skill that the xp was received in
     * @return A fixed length integer for how much xp was received.
     */
    public static int computePrecise(int hit, Properties props) {
        int scaling = (int) (props.scaling * 1000); // make it an integer that gets scaled down
        int precise = 0;
        switch (props.skill) {
            // TODO: should this be removed in it's entirety?
            case DEFENCE:
                if (props.isPoweredStaff && props.isDefensive) {
                    precise = (int) (hit * 10 * scaling);
                } else {
                    // you receive 4xp per damage with melee
                    precise = (int) (hit * 10 * 4 * scaling);
                }
                break;
            case MAGIC:
                if (props.isPoweredStaff && !props.isDefensive) {
                    precise = (int) (hit * 2 * 10 * scaling);
                } else if (props.isPoweredStaff) {
                    precise = (int) (hit * 10 * 4 / 3.0d * scaling);
                }
                // TODO spells
                break;
            case ATTACK:
            case STRENGTH:
            case RANGED:
                precise = (int) (hit * 10 * 4 * scaling);
                break;

            case HITPOINTS:
                precise = (int) (hit * 10 * 4 * scaling / 3);
                break;
        }
        return precise / 1000;
    }

    /**
     * Computes the xp amount received in the way that OSRS shows it to the user.
     *
     * @param hit        Damage dealt
     * @param properties Properties of the xp drop
     * @return An integer that has been rounded down to represent the xp.
     */
    public static int computeDrop(int hit, Properties properties) {
        return computePrecise(hit, properties) / 10;
    }

    /**
     * Scales a raw, XP-derived hit into the actual damage dealt to the enemy.
     * Some enemies (e.g. Nightmare totems) take a flat multiple of the player's
     * hit, so their HP depletes faster than the XP would suggest.
     *
     * @param hit   raw hit predicted from the XP drop
     * @param props hit properties, carrying the enemy's damage multiplier
     * @return damage to apply to the enemy's health
     */
    private static int applyDamageMultiplier(int hit, Properties props) {
        // A multiplier of 0 means "unset" (the legacy 4-arg Properties ctor);
        // treat it as 1x so damage is never zeroed out.
        double multiplier = props.multiplier <= 0 ? 1.0 : props.multiplier;
        return (int) Math.round(hit * multiplier);
    }

    /**
     * Checks if the tree for a skill is accurate or not. The tree
     * is accurate if there's only one leaf that is not dead in the tree.
     *
     * @param skill skill to check
     * @return true if accurate, false if not
     */
    public synchronized boolean isAccurate(Skill skill) {
        PredictionTree root = roots.getOrDefault(skill, null);
        if (root == null) {
            return false;
        }
        int frac = root.getFrac();
        return frac >= 0;
    }

    public synchronized boolean isDead(Skill skill) {
        PredictionTree root = roots.getOrDefault(skill, null);
        if (root == null) {
            return false;
        }
        int frac = root.getFrac();
        return frac == -2;
    }

    /**
     * Inserts an xp node into the prediction tree.
     *
     * @param xp    amount of xp received
     * @param props properties related to attack
     */
    public synchronized void insertInto(int xp, @NonNull Properties props) {
        if (!roots.containsKey(props.skill)) {
            roots.put(props.skill, PredictionTree.createRoot());
        }
        PredictionTree root = roots.get(props.skill);
        root.insertInto(xp, props);
    }

    /**
     * Predicts a hit, if the tree isn't accurate it falls back to primitive
     * methods.
     *
     * @param xp    xp received
     * @param props properties of the hit
     * @return expected hit
     */
    public synchronized int treePredict(int xp, @NonNull Properties props) {
        return applyDamageMultiplier(treePredictRaw(xp, props), props);
    }

    private synchronized int treePredictRaw(int xp, @NonNull Properties props) {
        if (xp == 0) {
            return 0;
        }

        PredictionTree root = roots.computeIfAbsent(props.skill, k -> PredictionTree.createRoot());
        int frac = root.getFrac();
        root.insertInto(xp, props);
        Hit hit = findHit(xp, props);

        int high = computePrecise(hit.hit, props);
        int low = computePrecise(hit.hit - 1, props);
        int highDrop = convertToJagexDrop(high);
        int lowDrop = convertToJagexDrop(low);

        // Only once the tree has resolved the carry is one candidate provably
        // correct - then, and only then, is the higher hit safe.
        if (frac >= 0) {
            high += frac;
            low += frac;
            boolean highMatches = convertToJagexDrop(high) == xp;
            boolean lowMatches = convertToJagexDrop(low) == xp;
            if (highMatches != lowMatches) {
                return highMatches ? hit.hit : Math.max(hit.hit - 1, 1);
            }
        }

        // Carry unknown, but if the lower candidate cannot reach this drop with
        // any carry then the higher candidate is the only possibility - still
        // safe, and recovers a chunk of accuracy.
        if (highDrop != lowDrop && xp > convertToJagexDrop(low + 9)) {
            return hit.hit;
        }

        // Otherwise take the lowest damage the drop can prove, so the estimate
        // never exceeds the real hit.
        return Math.max(lowerBoundHit(xp, props), 1);
    }

    /**
     * Experimental tree prediction, hopefully more maintainable and better.
     *
     * @param xp
     * @param props
     * @return
     */
    public synchronized int treePredict2(int xp, @NonNull Properties props) {
        return applyDamageMultiplier(treePredict2Raw(xp, props), props);
    }

    private synchronized int treePredict2Raw(int xp, @NonNull Properties props) {
        if (xp == 0) {
            return 0;
        }

        if (!roots.containsKey(props.skill)) {
            roots.put(props.skill, PredictionTree.createRoot());
        }

        PredictionTree root = roots.get(props.skill);
        int frac = root.getFrac();
        root.insertInto(xp, props);
        Hit hit = findHit(xp, props);

        int high = computePrecise(hit.hit, props);
        int low = computePrecise(hit.hit - 1, props);
        int highDrop = convertToJagexDrop(high);
        int lowDrop = convertToJagexDrop(low);

        // With a resolved carry, pick the candidate it proves.
        if (frac >= 0) {
            high += frac;
            low += frac;
            boolean highMatches = convertToJagexDrop(high) == xp;
            boolean lowMatches = convertToJagexDrop(low) == xp;
            if (highMatches != lowMatches) {
                return highMatches ? hit.hit : Math.max(hit.hit - 1, 1);
            }
        }

        // Unresolved carry: the higher candidate is still safe when the lower
        // one cannot reach the drop with any carry.
        if (highDrop != lowDrop && xp > convertToJagexDrop(low + 9)) {
            return hit.hit;
        }

        return Math.max(lowerBoundHit(xp, props), 1);
    }
}
