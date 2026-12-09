package com.example.enemydata.cox;

import net.runelite.api.NPC;

/**
 * Shared behavior for great + small muttadiles: a "below 50% hp" highlight
 * raised when predicted (queued) damage will take the boss below half the
 * scaled max, and cleared on the actual hitsplat that brings real HP below
 * the threshold.
 */
public abstract class Muttadile extends CoxEnemy {
    private boolean halfHpFlagged = false;

    protected Muttadile(NPC npc, boolean isCm, int partySize, int maxCombat, int maxHp, long raidTick,
            int baseHp, int melee, int def,
            int offAtt, int offStr,
            int defStab, int defSlash, int defCrush) {
        super(npc, isCm, partySize, maxCombat, maxHp, raidTick,
                baseHp, melee, def, offAtt, offStr, defStab, defSlash, defCrush);
        //regenCycle = 15;
    }

    @Override
    public synchronized boolean queueDamage(int damage) {
        int hpBefore = getCurrentHealth() - getQueuedDamage();
        boolean willDie = super.queueDamage(damage);
        int hpAfter = getCurrentHealth() - getQueuedDamage();

        if (willDie) {
            setShouldDraw(true);
        } else if (hpBefore * 2 > getScaledHealth() && hpAfter * 2 <= getScaledHealth()) {
            halfHpFlagged = true;
            setShouldDraw(true);
        }
        return isShouldDraw();
    }

    @Override
    public synchronized int hit(int damage) {
        int hp = super.hit(damage);
        if (halfHpFlagged && hp * 2 <= getScaledHealth()) {
            halfHpFlagged = false;
            setShouldDraw(false);
        }
        return hp;
    }
}
