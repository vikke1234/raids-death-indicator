package com.example.enemydata.tfa;

import com.example.enemydata.Tracked;
import com.example.enemydata.Raid;
import com.example.enemydata.TrackingMode;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;

/**
 * TFA wall guardians that power the Archive Guardian.
 *
 * <p>
 * Tracked as an {@link com.example.enemydata.Enemy} so player damage
 * participates in the prediction system. Their destruction also triggers
 * {@link ArchiveGuardian#onInertGuardianDestroyed()}.
 * </p>
 */
@Tracked(name = "Inert Guardian", npcIds = { NpcID.TFA_GUARDIAN_BATTERY_INACTIVE,
        NpcID.TFA_GUARDIAN_BATTERY_ACTIVE }, raid = Raid.TFA, defaultMode = TrackingMode.HIGHLIGHT)
public class InertGuardian extends TfaEnemy {
    public static final int INACTIVE = NpcID.TFA_GUARDIAN_BATTERY_INACTIVE;
    public static final int ACTIVE = NpcID.TFA_GUARDIAN_BATTERY_ACTIVE;
    public static final int DESTROYED = NpcID.TFA_GUARDIAN_BATTERY_DESTROYED;

    public InertGuardian(NPC npc) {
        // HP 150, atk/str/def/mage 1/1/50/50, off +0 att / +0 str.
        // Def bonuses: stab 0 / slash 20 / crush -20 / magic -20,
        // standard ranged 20 / heavy ranged -20 (per OSRS wiki).
        super(npc, 150, 1, 1, 50, 0, 0, 0, 20, -20);
    }

    /**
     * Applies the team-size hitpoint scaling and reads the practice/normal mode.
     * Called when the guardian spawns and again when it activates, since the
     * party varbits are only populated once the encounter starts.
     */
    @Override
    public synchronized void syncFromClient(Client client) {
        setScaledHealth(scaleHealth(baseHealth, getPartySize(client)));
        setCurrentHealth(getScaledHealth());
        setQueuedDamage(0);
        setShouldDraw(false);
        // Read practice/normal mode from varbit
        int mode = client.getVarbitValue(VarbitID.TFA_PREFERRED_MODE);
        modifier = (mode == 1) ? 0.2 : 1.0;
    }

    /**
     * The guardian's xp modifier depends on the raid mode:
     * practice mode (TFA_PREFERRED_MODE = 1) grants 1/5 xp (modifier 0.2),
     * normal mode (TFA_PREFERRED_MODE = 0) grants full xp (modifier 1.0).
     */
    @Override
    public double getModifier() {
        return modifier;
    }

    private double modifier = 1.0;

    @Override
    public synchronized boolean isNpcChangeDeath(int oldId, int newId) {
        return wasDestroyed(oldId, newId);
    }

    public static boolean wasDestroyed(int oldId, int newId) {
        // Burned down by the beam or killed by a player: the npc changes id
        // instead of despawning.
        return (oldId == ACTIVE || oldId == INACTIVE) && newId == DESTROYED;
    }
}
