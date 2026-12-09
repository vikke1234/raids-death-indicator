package com.example.enemydata.tfa;

import com.example.enemydata.Enemy;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.gameval.VarbitID;

public class TfaEnemy extends Enemy {
    protected TfaEnemy(NPC npc, int partySize, int baseHealth, int attack, int str, int def,
            int offAtt, int offStr,
            int defStab, int defSlash, int defCrush) {
        super(npc, baseHealth, attack, str, def, offAtt, offStr, defStab, defSlash, defCrush);
        setScaledHealth(scaleHealth(baseHealth, partySize));
        setCurrentHealth(getScaledHealth());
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

    public void onNpcChanged(int oldId, int newId) {
        // Noop
    }
}
