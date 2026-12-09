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
 * <p>Stats per OSRS wiki (id 16667): hp 1900 (scales with team size), max hit
 * 32 ranged / 44 magic, defence 195 (reducible to 117), melee defence
 * stab 20 / slash 110 / crush 15.</p>
 *
 * <p>Moia's final phase begins at 34% of her maximum hitpoints. Like the COX
 * muttadiles, the highlight is raised when <em>predicted</em> (queued) damage
 * will take her below that threshold, and cleared on the actual hitsplat that
 * brings her real hitpoints below it.</p>
 */
@Tracked(name = "Moia", npcIds = { NpcID.TFA_MOIA }, raid = Raid.TFA, defaultMode = TrackingMode.HIGHLIGHT)
public class Moia extends TfaEnemy {
    /** Moia enters her final phase at this percentage of maximum hitpoints. */
    private static final int PHASE_HEALTH_PERCENT = 34;

    private boolean phaseFlagged = false;

    public Moia(NPC npc) {
        // HP 1900, atk/str 1/1, def 195, off +0 att / +0 str.
        // Defensive bonuses: stab 20 / slash 110 / crush 15 (per OSRS wiki).
        super(npc, 1900, 1, 1, 195, 0, 0, 20, 110, 15);
    }

    /**
     * Applies the team-size hitpoint scaling. Called when Moia spawns, since
     * the party varbits are only populated once the encounter starts.
     */
    /**
     * Moia's xp modifier depends on the raid mode:
     * practice mode (TFA_PREFERRED_MODE = 1) grants 1/5 xp (modifier 0.2),
     * normal mode (TFA_PREFERRED_MODE = 0) grants full xp (modifier 1.0).
     */
    @Override
    public double getModifier() {
        return modifier * super.getModifier();
    }

    private double modifier = 0.2;

    @Override
    public synchronized void syncFromClient(Client client) {
        setScaledHealth(scaleHealth(baseHealth, getPartySize(client)));
        setCurrentHealth(getScaledHealth());
        setQueuedDamage(0);
        setShouldDraw(false);
        phaseFlagged = false;
        int mode = client.getVarbitValue(VarbitID.TFA_PREFERRED_MODE);
        modifier = (mode == 1) ? 0.2 : 1.0;
    }

    /** True once Moia's real hitpoints are at or below 34% of maximum. */
    public synchronized boolean isFinalPhase() {
        return belowPhase(getCurrentHealth());
    }

    @Override
    public synchronized boolean queueDamage(int damage) {
        int hpBefore = getCurrentHealth() - getQueuedDamage();
        super.queueDamage(damage); // sets shouldDraw when the hit is lethal
        int hpAfter = getCurrentHealth() - getQueuedDamage();

        if (!phaseFlagged && !belowPhase(hpBefore) && belowPhase(hpAfter)) {
            phaseFlagged = true;
            setShouldDraw(true);
        }
        return isShouldDraw();
    }

    @Override
    public synchronized int hit(int damage) {
        int hp = super.hit(damage);
        if (phaseFlagged && belowPhase(hp)) {
            phaseFlagged = false;
            setShouldDraw(false);
        }
        return hp;
    }

    private boolean belowPhase(int hp) {
        return getScaledHealth() > 0
                && (long) hp * 100 <= (long) getScaledHealth() * PHASE_HEALTH_PERCENT;
    }
}
