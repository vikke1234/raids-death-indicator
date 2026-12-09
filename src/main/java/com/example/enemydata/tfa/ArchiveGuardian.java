package com.example.enemydata.tfa;

import com.example.enemydata.Enemy;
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
@Tracked(
        name = "Archive Guardian",
        npcIds = {
                NpcID.TFA_GUARDIAN,
                NpcID.TFA_GUARDIAN_UNSHIELDED
        },
        raid = Raid.TFA,
        defaultMode = TrackingMode.HIGHLIGHT,
        boss = true
)
public class ArchiveGuardian extends TfaEnemy {
    private static final int SHIELD_DAMAGE_PERCENT = 40;
    private static final int TRUE_DAMAGE_PERCENT = 15;
    private static final int TRUE_BASE_HP = 1100;
    private static final int SHIELD_BASE_HP = 550;

    private int maxShieldHp;
    private int maxTrueHp;

    private int shieldHp;
    private int trueHp;

    public ArchiveGuardian(NPC npc, int partySize) {
        super(npc, partySize,
                SHIELD_BASE_HP, // baseHealth
                250, // attack
                240, // str
                260, // def
                0, // offAtt
                0, // offStr
                120, // defStab
                110, // defSlash
                20); // defCrush
        maxShieldHp = scaleHealth(SHIELD_BASE_HP, partySize);
        trueHp = scaleHealth(TRUE_BASE_HP, partySize);
    }

    /**
     * The first grounding starts phase 2; returning to 16657/16658 starts a
     * fresh encounter with full true HP.
     */
    @Override
    public synchronized void onNpcChanged(int oldId, int newId) {
        switch (newId) {
            case NpcID.TFA_GUARDIAN:
                trueHp = getCurrentHealth();
                setShouldDraw(false);
                setCurrentHealth(maxShieldHp);
                break;

            case NpcID.TFA_GUARDIAN_UNSHIELDED:
                // Update current hp to true HP, we *don't* lower the slash def
                // here. The change is visible only and does not affect XP
                // modifier.
                setShouldDraw(false);
                setCurrentHealth(trueHp);
                setQueuedDamage(0);
                break;
        }
    }

    /** Destroying a wall {@link InertGuardian} damages the shield. */
    @Override
    public synchronized void onNpcDied(Enemy died) {
        if (!(died instanceof InertGuardian)) {
            return;
        }
        int damage = Math.min(getCurrentHealth() - getQueuedDamage(), ceilPercent(maxShieldHp, SHIELD_DAMAGE_PERCENT));
        // TODO: do we need to handle true hp damage here?
        queueDamage(damage);
    }

    private static int ceilPercent(int value, int percent) {
        return (value * percent + 99) / 100;
    }
}
