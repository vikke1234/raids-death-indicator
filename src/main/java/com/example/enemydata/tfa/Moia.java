package com.example.enemydata.tfa;

import com.example.enemydata.Raid;
import com.example.enemydata.Tracked;
import com.example.enemydata.TrackingMode;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;

/**
 * The Fractured Archive — Moia.
 *
 * <p>
 * Stats per OSRS wiki (id 16667): hp 1900 (scales with team size), max hit
 * 32 ranged / 44 magic, defence 195 (reducible to 117), melee defence
 * stab 20 / slash 110 / crush 15.
 * </p>
 *
 * <p>
 * Moia's final phase begins at 34% of her maximum hitpoints. Like the COX
 * muttadiles, the highlight is raised when <em>predicted</em> (queued) damage
 * will take her below that threshold, and cleared on the actual hitsplat that
 * brings her real hitpoints below it.
 * </p>
 */
@Tracked(
        name = "Moia",
        npcIds = { NpcID.TFA_MOIA },
        raid = Raid.TFA,
        defaultMode = TrackingMode.HIGHLIGHT,
        boss = true
)
public class Moia extends TfaEnemy {
    /** Moia enters her final phase at this percentage of maximum hitpoints. */
    private static final int PHASE_HEALTH_PERCENT = 34;

    public Moia(NPC npc, int partySize) {
        // HP 1900, atk/str 1/1, def 195, off +0 att / +0 str.
        // Defensive bonuses: stab 20 / slash 110 / crush 15 (per OSRS wiki).
        super(npc, partySize, 1900, 1, 1, 195, 0, 0, 20, 110, 15);
    }

    @Override
    public synchronized boolean queueDamage(int damage) {
        int hpBefore = getCurrentHealth() - getQueuedDamage();
        boolean willDie = super.queueDamage(damage);
        int hpAfter = getCurrentHealth() - getQueuedDamage();
        int phaseHp = getScaledHealth() * PHASE_HEALTH_PERCENT / 100;

        setShouldDraw(willDie || (hpBefore > phaseHp && hpAfter <= phaseHp));
        return isShouldDraw();
    }

    @Override
    public synchronized int hit(int damage) {
        int hp = super.hit(damage);
        int phaseHp = getScaledHealth() * PHASE_HEALTH_PERCENT / 100;

        // Once she is really at or below 34%, the phase warning has done its job:
        // keep the highlight only if the damage still queued is lethal.
        if (isShouldDraw() && hp <= phaseHp) {
            setShouldDraw(getQueuedDamage() >= hp);
        }
        return hp;
    }
}
