package com.example.raids;

import com.example.enemydata.Enemy;
import com.example.generated.EnemySpawnContext;
import com.example.generated.TrackedEnemy;
import com.example.enemydata.tfa.ArchiveGuardian;
import com.example.enemydata.tfa.InertGuardian;
import com.example.enemydata.tfa.TfaEnemy;
import com.example.utils.DamageHandler;
import com.example.utils.Trace;
import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.events.NpcChanged;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.eventbus.Subscribe;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.Arrays;

@Singleton
public class Tfa {
    @Inject
    private Client client;

    @Inject
    private DamageHandler damageHandler;

    private static final int[] TFA_REGIONS = {
            16471,
            16216,
            16214,
            16727,
            16728,
            16726,
            16215,
    };

    public static boolean isAtTfa(Client client) {
        return Arrays.stream(client.getTopLevelWorldView().getMapRegions())
                .anyMatch(region -> Arrays.stream(TFA_REGIONS).anyMatch(r -> r == region));
    }

    public boolean isAtTfa() {
        return isAtTfa(client);
    }

    /**
     * Number of players currently in the raid, derived from the TFA party
     * varbits (1-27 = health, 30 = dead, 31 = not in the room). Clamped to
     * the raid's supported [1, 8] range.
     */
    protected int getPartySize() {
        int size = 1;
        for (int i = 1; i < 8; i++) {
            int value = client.getVarbitValue(VarbitID.TFA_CLIENT_P0 + i);
            if (value >= 1 && value <= 30) {
                size++;
            }
        }
        return Math.max(1, Math.min(8, size));
    }

    @Subscribe
    protected void onNpcSpawned(NpcSpawned event) {
        if (!isAtTfa()) {
            return;
        }
        NPC npc = event.getNpc();
        var activeEnemies = damageHandler.getActiveEnemies();
        int idx = npc.getIndex();

        if (activeEnemies.containsKey(idx)) {
            return;
        }

        Enemy enemy = TrackedEnemy.forNpcId(npc.getId())
                .map(e -> e.create(npc, EnemySpawnContext.tfa(getPartySize())))
                .orElse(null);
        if (enemy == null) {
            return;
        }

        activeEnemies.put(idx, enemy);
    }

    @Subscribe
    protected void onNpcChanged(NpcChanged event) {
        if (!isAtTfa()) {
            return;
        }
        NPC npc = event.getNpc();
        int oldId = event.getOld().getId();
        int newId = npc.getId();
        int idx = npc.getIndex();
        var activeEnemies = damageHandler.getActiveEnemies();

        Trace.trace("NpcChanged: {}(idx={}) {} -> {} tick={} tracked={}",
                npc.getName(), idx, oldId, newId, client.getTickCount(),
                activeEnemies.containsKey(idx) ? activeEnemies.get(idx).getClass().getSimpleName() : "no");

        if (newId == NpcID.TFA_GUARDIAN) {
            activeEnemies.putIfAbsent(idx, new ArchiveGuardian(npc, getPartySize()));
        }

        // Phase transitions for the Archive Guardian.
        Enemy e_ = activeEnemies.get(npc.getIndex());
        if (!(e_ instanceof TfaEnemy)) {
            return;
        }

        TfaEnemy enemy = (TfaEnemy) e_;
        enemy.onNpcChanged(oldId, newId);
    }

    @Subscribe
    protected void onNpcDespawned(NpcDespawned event) {
        if (!isAtTfa()) {
            return;
        }

        NPC npc = event.getNpc();
        damageHandler.getActiveEnemies().remove(npc.getIndex());
    }
}
