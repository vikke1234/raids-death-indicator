package com.example.enemydata.toa.het;

import com.example.enemydata.Tracked;
import com.example.enemydata.Raid;
import com.example.enemydata.TrackingMode;
import net.runelite.api.gameval.NpcID;

import com.example.enemydata.Enemy;
import com.example.enemydata.toa.ToaEnemy;
import net.runelite.api.NPC;

@Tracked(
        name = "Akkha Shadow",
        npcIds = { NpcID.AKKHA_SHADOW },
        raid = Raid.TOA,
        defaultMode = TrackingMode.HIGHLIGHT
)
public class AkkhaShadow extends ToaEnemy {
    public AkkhaShadow(NPC npc, int invocation, int partySize, int pathLevel) {
        super(npc, invocation, partySize, pathLevel,
                70, 100, 140, 30,
                115, 30,
                60, 120, 120);
        if (getScaledHealth() > 100)
        {
            final int roundTo = getScaledHealth() > 300 ? 10 : 5;
            // Shadow does not work like akkha, it uses the rounded health in the xp modifier
            setScaledHealth(((getScaledHealth() + (roundTo / 2)) / roundTo) * roundTo);
            setCurrentHealth(getScaledHealth());
        }
        hideOnDeath = false;
    }

    @Override
    public void fixupStats(int invo, int partySize, int pathLevel) {
        super.fixupStats(invo, partySize, pathLevel);
        if (getScaledHealth() > 100)
        {
            final int roundTo = getScaledHealth() > 300 ? 10 : 5;
            setScaledHealth(((getScaledHealth() + (roundTo / 2)) / roundTo) * roundTo);
            setCurrentHealth(getScaledHealth());
        }
    }

}
