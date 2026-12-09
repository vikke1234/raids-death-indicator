package com.example.enemydata;

import lombok.Getter;
import lombok.Setter;
import lombok.Synchronized;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.NpcID;

import java.util.Set;

@Slf4j
public abstract class Enemy implements IEnemy {
    public static final Set<Integer> blacklist = Set.of(NpcID.TOA_KEPHRI_SHIELD_SCARAB, NpcID.TOA_ZEBAK_JUG,
            NpcID.TOA_ZEBAK_JUG_ROLLING);

    @Getter(onMethod_ = { @Synchronized })
    @Setter(onMethod_ = { @Synchronized })
    private int queuedDamage;
    @Getter(onMethod_ = { @Synchronized })
    @Setter(onMethod_ = { @Synchronized })
    private boolean shouldDraw;
    @Getter(onMethod_ = { @Synchronized })
    protected boolean hideOnDeath;

    public final int baseHealth;
    // TODO: this may require some rework, akkha for example computes the xp
    // modifier before rounding hp
    @Getter(onMethod_ = { @Synchronized })
    @Setter(onMethod_ = { @Synchronized })
    private int scaledHealth;
    @Getter(onMethod_ = { @Synchronized })
    private int currentHealth;

    protected int attack;
    protected int str;
    protected int def;
    protected int offAtt;
    protected int offStr;
    protected int defStab;
    protected int defSlash;
    protected int defCrush;

    /**
     * Damage multiplier for a given enemy. Examples for these are
     * {@link} NightmareTotem
     * and Ice Demon (TODO).
     *
     * Defaults to 1.
     */
    @Getter
    protected int damageMultiplier;

    /**
     * How often a mob regens health (in ticks).
     */
    @Getter
    protected int regenCycle;

    @Getter
    @Setter
    NPC npc;

    @Setter
    @Getter
    Client client;

    protected Enemy(NPC npc, int baseHealth, int attack, int str, int def,
            int offAtt, int offStr,
            int defStab, int defSlash, int defCrush) {
        this.npc = npc;

        this.baseHealth = baseHealth;
        // Set sane default for scaled health
        this.scaledHealth = baseHealth;
        this.currentHealth = baseHealth;
        this.attack = attack;
        this.str = str;
        this.def = def;
        this.offAtt = offAtt;
        this.offStr = offStr;
        this.defStab = defStab;
        this.defSlash = defSlash;
        this.defCrush = defCrush;
        this.shouldDraw = false;
        this.hideOnDeath = false;
        this.queuedDamage = 0;
        this.damageMultiplier = 1;
        this.regenCycle = 0;
    }

    /**
     * Re-derives client-owned state (for example team-size hitpoint scaling)
     * once the enemy has spawned. Invoked with the local client right after
     * construction; no-op by default.
     */
    public synchronized void syncFromClient(Client client) {
    }

    public synchronized void setCurrentHealth(int hp) {
        if (hp >= 0) {
            currentHealth = hp;
        }
    }

    /**
     * Sets currentHealth directly, bypassing any subclass override.
     * Used by subclasses (ArchiveGuardian) to sync display HP without
     * triggering reentrancy through their own setCurrentHealth.
     */
    protected final synchronized void writeCurrentHealth(int hp) {
        currentHealth = hp;
    }

    public synchronized int hit(int damage) {
        queuedDamage = Math.max(0, queuedDamage - damage);
        currentHealth -= damage;
        if (queuedDamage == 0) {
            // Queued prediction has been fully consumed by landed hitsplats.
            // shouldDraw was set when the prediction was made; clear it now that
            // the predicted event has resolved.
            shouldDraw = false;
        }
        return currentHealth;
    }

    public synchronized int heal(int amount) {
        // Cap at scaledHealth — RuneLite reports the full requested heal value
        // on hitsplats (e.g. Vanguards' group-heal mechanic), but the game
        // itself never exceeds max HP. Without this clamp, a Vanguard at 104
        // hp receiving a HEAL 114 ends up at 218 (max is 180).
        currentHealth = Math.min(currentHealth + amount, scaledHealth);
        // Heals (including phase-transition heals like Akkha's) invalidate any
        // standing prediction.
        shouldDraw = false;
        return currentHealth;
    }

    /**
     * Returns true if this NPC changing from {@code oldId} to {@code newId}
     * represents the enemy dying (as opposed to a harmless phase transition).
     * Subclasses whose NPC uses an id-change to signal death should override.
     */
    public synchronized boolean isNpcChangeDeath(int oldId, int newId) {
        return false;
    }

    /**
     * Queues damage and counts if the enemy will die to it.
     *
     * <p>
     * Pure state mutation — the caller is responsible for any client-thread
     * side effects (e.g. {@code npc.setDead(...)}) based on the returned value,
     * since this method can be invoked from the network thread.
     * </p>
     *
     * @param damage damage dealt.
     * @return true if the mob died, false if not.
     */
    public synchronized boolean queueDamage(int damage) {
        queuedDamage += damage;
        shouldDraw = queuedDamage >= currentHealth;
        return shouldDraw;
    }

    public synchronized boolean shouldHighlight() {
        return shouldDraw;
    }

    public double getModifier() {
        return computeModifier(getAvgDef(), offStr, offAtt);
    }

    /**
     * Modifier formula with overridable offensive bonuses (defensive bonuses
     * default to the standard {@code (stab+slash+crush)/3} average).
     */
    protected double computeModifier(int offStrength, int offAttack) {
        return computeModifier(getAvgDef(), offStrength, offAttack);
    }

    /**
     * Modifier formula with all variable inputs explicit — for subclasses whose
     * defensive bonuses ALSO depend on runtime state (e.g. Vanguards have
     * completely different stab/slash/crush per combat style).
     */
    protected double computeModifier(int avgDef, int offStrength, int offAttack) {
        double avgs = Math.floor((getAvgLevel() * (avgDef + offStrength + offAttack)) / 5120d);
        avgs /= 40d;
        return Math.max(1.0d, 1 + avgs);
    }

    private int getAvgLevel() {
        return (attack + str + def + Math.min(getScaledHealth(), 2000)) / 4;
    }

    private int getAvgDef() {
        return (defStab + defSlash + defCrush) / 3;
    }
}
