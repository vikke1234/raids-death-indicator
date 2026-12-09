package com.example.enemydata.tfa;

import com.example.enemydata.Tracked;
import com.example.enemydata.Raid;
import com.example.enemydata.TrackingMode;
import net.runelite.api.gameval.NpcID;

import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.VarbitID;

/**
 * The Fractured Archives — Archive Guardian.
 *
 * <p>
 * Stats per OSRS wiki (ids 16657/16659/16660): hp 550 shield / 1100 true,
 * atk/str 250/240, def 260, off +0 att / +0 str, def stab 120,
 * slash 110/90, crush 20.
 * </p>
 *
 * <p>
 * {@link #currentHealth} tracks the shield while airborne and true health
 * while grounded. The boss changes id rather than despawning between states,
 * so all of that state lives on one Enemy instance.
 * </p>
 */
@Tracked(name = "Archive Guardian", npcIds = { NpcID.TFA_GUARDIAN,
        NpcID.TFA_GUARDIAN_UNSHIELDED }, raid = Raid.TFA, defaultMode = TrackingMode.HIGHLIGHT)
public class ArchiveGuardian extends TfaEnemy {
    private static final int SHIELD_DAMAGE_PERCENT = 40;
    private static final int TRUE_DAMAGE_PERCENT = 15;

    private int maxShieldHp;
    private int maxTrueHp;

    private int shieldHp;
    private int trueHp;
    private boolean isFlying;
    private boolean isFinalPhase;

    public ArchiveGuardian(NPC npc, int partySize) {
        super(npc,
                1100, // baseHealth
                250, // attack
                240, // str
                260, // def
                0, // offAtt
                0, // offStr
                120, // defStab
                110, // defSlash
                20); // defCrush
        maxShieldHp = scaleHealth(550, partySize);
        shieldHp = maxShieldHp;
        isFlying = true;
        isFinalPhase = false;
    }

    /**
     * The first grounding starts phase 2; returning to 16657/16658 starts a
     * fresh encounter with full true HP.
     */
    @Override
    public synchronized void onNpcChanged(int oldId, int newId) {
        switch (newId) {
            case NpcID.TFA_GUARDIAN:
                isFlying = true;
                shieldHp = maxShieldHp;
                break;

            case NpcID.TFA_GUARDIAN_UNSHIELDED:
                isFlying = false;
                break;

            case NpcID.TFA_GUARDIAN_BATTERY_DESTROYED:
                inertGuardianDestroyed();
                break;
        }
    }

    @Override
    public synchronized boolean queueDamage(int damage) {
        if (isFlying) {
        } else {
            return super.queueDamage(damage);
        }
    }

    @Override
    public synchronized int hit(int damage) {
    }

    /**
     * Queues the damage caused by destroying one of the four wall guardians.
     * The boss receives a matching hitsplat on the following tick, which
     * consumes this queued damage in DamageHandler.
     */
    public synchronized void inertGuardianDestroyed() {
    }

    private static int ceilPercent(int value, int percent) {
        return (value * percent + 99) / 100;
    }
}
