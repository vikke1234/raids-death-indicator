package com.example.enemydata.tfa;

import com.example.enemydata.Enemy;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.VarbitID;

public class TfaEnemy extends Enemy {
    protected TfaEnemy(NPC npc, int baseHealth, int attack, int str, int def,
            int offAtt, int offStr,
            int defStab, int defSlash, int defCrush) {
        super(npc, baseHealth, attack, str, def, offAtt, offStr, defStab, defSlash, defCrush);
        this.hideOnDeath = true;
    }

    /**
     * Number of players currently in the raid, derived from the TFA party
     * varbits (1-27 = health, 30 = dead, 31 = not in the room). Clamped to
     * the raid's supported [1, 8] range.
     */
    protected static int getPartySize(Client client) {
        int size = 1;
        for (int i = 1; i < 8; i++) {
            int value = client.getVarbitValue(VarbitID.TFA_CLIENT_P0 + i);
            if (value >= 1 && value <= 30) {
                size++;
            }
        }
        return Math.max(1, Math.min(8, size));
    }

    /**
     * The Fractured Archive hitpoints scale with team size: +45% for a
     * 3-player team, plus a further 42 percentage points for every additional
     * player, rounded to the nearest 10. Teams of one or two use the base
     * hitpoints unchanged.
     */
    protected static int scaleHealth(int baseHealth, int partySize) {
        if (partySize <= 2) {
            return baseHealth;
        }
        int percent = 145 + (partySize - 3) * 42;
        return (int) Math.round(baseHealth * (long) percent / 1000.0) * 10;
    }
}
