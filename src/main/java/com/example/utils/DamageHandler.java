package com.example.utils;

import com.example.generated.GeneratedEnemyConfig;
import com.example.enemydata.Enemy;
import com.example.events.EntityDamaged;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.kit.KitType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.party.PartyMember;
import net.runelite.client.party.PartyService;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

/**
 * Damage handler manages the damaging of enemies, the raid classes places and removes enemies from here.
 */
@Singleton
@Slf4j
public class DamageHandler {
    @Getter
    private final ConcurrentMap<Integer, Enemy> activeEnemies = new ConcurrentHashMap<>();

    @Getter
    private final Predictor predictor = new Predictor();

    @Inject
    private Client client;

    @Inject
    ClientThread clientThread;

    @Inject
    private PartyService party;

    @Inject
    private GeneratedEnemyConfig config;

    @Inject
    private EnemyTrackingConfig enemyTrackingConfig;
    /**
     * Map of current XP amounts in each skill
     */
    private Map<Skill, Integer> previousXps;

    // TOOD: magic, problem is that spell casts during attacks can increase
    // magic xp gained so it skews the damage dealt
    private final Set<Skill> validSkills = Set.of(
            Skill.HITPOINTS, Skill.ATTACK, Skill.STRENGTH, Skill.DEFENCE, Skill.RANGED);

    /**
     * Xp received during the current tick, summed per skill. It is processed in
     * {@link #onGameTick(GameTick)} so the whole tick's xp drives the
     * prediction, sharing the fractional-xp carry across the drops instead of
     * treating each floored drop as an independent measurement.
     */
    private final Map<Skill, Integer> pendingXp = new EnumMap<>(Skill.class);

    private static final Set<Integer> POWERED_STAVES = new HashSet<>(Arrays.asList(
            ItemID.TOTS_CHARGED, // Trident of the seas (full)
            ItemID.TOTS, // Trident of the seas
            ItemID.TOXIC_TOTS_CHARGED, // Toxic trident of the swamp
            ItemID.TOXIC_TOTS_I_CHARGED,
            ItemID.SANGUINESTI_STAFF,
            ItemID.SANGUINESTI_STAFF_OR,
            ItemID.TUMEKENS_SHADOW,
            ItemID.ZORYAS_TOME,
            ItemID.DEADMAN_BLIGHTED_TUMEKENS_SHADOW,
            ItemID.VOIDWAKER));
    private static final Set<Integer> CHINCHOMPAS = Set.of(
            ItemID.CHINCHOMPA_CAPTURED, // Grey chinchompa
            ItemID.CHINCHOMPA_BLACK, // Black chin
            ItemID.CHINCHOMPA_BIG_CAPTURED // Red chinchompa
    );

    // Multi-target multi-hit weapons. XP drop is the sum across all hit
    // NPCs, so we cannot attribute it to a single target — route through
    // handleAoe (same pattern as chinchompa AoE) for clump-kill prediction.
    // Single-target multi-hits (claws, dagger, etc.) don't need special
    // handling: precise(D1)+precise(D2)+precise(D3) = precise(sum) thanks
    // to linearity, so treePredict on the summed XP returns the total
    // damage and the carry tracks correctly.
    private static final Set<Integer> SCYTHES = Set.of(
            ItemID.SCYTHE_OF_VITUR,
            ItemID.SCYTHE_OF_VITUR_OR,
            ItemID.SCYTHE_OF_VITUR_BL,
            ItemID.SCYTHE_OF_VITUR_UNCHARGED,
            ItemID.SCYTHE_OF_VITUR_UNCHARGED_OR,
            ItemID.SCYTHE_OF_VITUR_UNCHARGED_BL);

    private static final Set<Integer> MULTI_HIT_WEAPONS = Set.of(
            ItemID.DINHS_BULWARK,
            ItemID.DINHS_BULWARK_ORNAMENT,
            ItemID.DRAGON_2H_SWORD,

            ItemID.DRAGON_CLAWS,
            // Burning claws
            ItemID.BONE_CLAWS,
            ItemID.DRAGON_DAGGER,
            ItemID.DRAGON_DAGGER_P,
            ItemID.DRAGON_DAGGER_P_,
            ItemID.DRAGON_DAGGER_P__,
            // Tonalztics of ralos (2-hit standard attack)
            ItemID.TONALZTICS_OF_RALOS_CHARGED,
            ItemID.DRAGON_KNIFE,
            ItemID.DRAGON_KNIFE_P,
            ItemID.DRAGON_KNIFE_P_,
            ItemID.DRAGON_KNIFE_P__);

    public void initXpMap() {
        previousXps = new HashMap<>();
        Arrays.stream(Skill.values()).forEach(skill -> previousXps.put(skill, client.getSkillExperience(skill)));
    }

    @Subscribe
    protected void onGameStateChanged(GameStateChanged gamestate) {
        if (gamestate == null) {
            return;
        }
        GameState state = Objects.requireNonNull(gamestate.getGameState());
        switch (state) {
            case LOGGED_IN:
                initXpMap();
                break;
            default:
                break;
        }
    }

    /**
     * Turns one tick's xp drops for a single target into a damage prediction.
     *
     * <p>Every skill that reported xp for the hit - typically Hitpoints plus the
     * trained combat skill (Ranged/Attack/Strength/Magic) - is fed through its
     * own prediction tree. A calibrated tree is trusted outright; otherwise the
     * lowest prediction is used so we never claim more damage than the xp can
     * prove.</p>
     */
    private void processXpBatch(Map<Skill, Integer> drops, NPC npc, int weapon, int attackStyle) {
        int id = npc.getId();

        if (Enemy.blacklist.contains(id)) {
            predictor.reset();
            // We actually always receive range xp, perhaps this can be used to
            // calculate the magic xp, as you seem to always receive .3 xp from swarms
            return;
        }

        Enemy enemy = activeEnemies.get(npc.getIndex());
        if (enemy == null) {
            Trace.damage("xp drop on untracked NPC {} (id={} idx={}) tick={}",
                    npc.getName(), npc.getId(), npc.getIndex(), client.getTickCount());
            predictor.reset();
            return;
        }

        int bossHealth = client.getVarbitValue(VarbitID.HPBAR_HUD_HP);
        if (bossHealth > 0 && enemyTrackingConfig.isBoss(npc.getId())) {
            Trace.damage("boss-health varbit re-sync: {} tick={} {} -> {}",
                    npc.getName(), client.getTickCount(), enemy.getCurrentHealth(), bossHealth);
            enemy.setCurrentHealth(bossHealth); // re-synchronize the health
        }

        List<SkillPrediction> predictions = new ArrayList<>();
        Predictor.Properties lastProps = null;

        for (Map.Entry<Skill, Integer> drop : drops.entrySet()) {
            Skill skill = drop.getKey();
            int xp = drop.getValue();
            Predictor.Properties props = buildProperties(skill, npc, weapon, attackStyle, enemy);

            if ((skill == Skill.RANGED || skill == Skill.MAGIC) && attackStyle == 3) {
                // Defensive cast: ignore in order to not double hit, but insert
                // the drop into the tree so the fraction is still tracked.
                Trace.damage("xp drop {} on {} tick={} (defensive cast, tracking only)",
                        xp, npc.getName(), client.getTickCount());
                predictor.insertInto(xp, props);
                continue;
            }

            int[] bracket = config.experimentalHitPrediction()
                    ? predictor.treePredict2Bracket(xp, props)
                    : predictor.treePredictBracket(xp, props);
            int damage = bracket[0]; // lo is the safe prediction

            Trace.damage("{} xp drop {} -> predicted {} damage on {} tick={} (hp={}, queued={}, calibrated={})",
                    skill.getName(), xp, damage, npc.getName(), client.getTickCount(),
                    enemy.currentHealth, enemy.getQueuedDamage(), predictor.isAccurate(skill));

            predictions.add(new SkillPrediction(damage,
                    predictor.isAccurate(skill),
                    Predictor.computePrecise(1, props),
                    bracket[0], bracket[1]));
            lastProps = props;
        }

        if (predictions.isEmpty()) {
            return; // every drop was defensive-cast bookkeeping
        }

        int damage = chooseHit(predictions);
        Trace.damage("batch -> predicted {} damage on {} tick={} (hp={}, queued={})",
                damage, npc.getName(), client.getTickCount(),
                enemy.currentHealth, enemy.getQueuedDamage());

        if (MULTI_HIT_WEAPONS.contains(weapon)) {
            // Reset on multihit weapons as we can't tell the exact hits
            // that build the hitsplat
            predictor.reset();
        }

        assert (damage >= 0);
        if (CHINCHOMPAS.contains(weapon) || SCYTHES.contains(weapon)) {
            // Multi-target weapons: total damage is split across nearby NPCs
            // by the per-target hitsplats themselves; we route through
            // handleAoe so death prediction fires only when the summed
            // damage wipes the whole clump. Individual targets are then
            // updated by HitsplatApplied → enemy.hit(amount) as usual.
            handleAoe(lastProps, damage);
        } else {
            sendDamage(npc, damage);
        }
    }

    /** One skill's prediction for a single hit, combined by {@link #chooseHit}. */
    public static final class SkillPrediction {
        /** Damage predicted by this skill's tree (the safe lower bound). */
        public final int damage;
        /** Whether this skill's tree has resolved its xp fraction. */
        public final boolean calibrated;
        /** Xp awarded per point of damage; higher means a narrower bracket. */
        public final int xpPerDamage;
        /** Lowest damage consistent with the drop and the tree's carries. */
        public final int lo;
        /** Highest damage consistent with the drop and the tree's carries. */
        public final int hi;

        public SkillPrediction(int damage, boolean calibrated, int xpPerDamage, int lo, int hi) {
            this.damage = damage;
            this.calibrated = calibrated;
            this.xpPerDamage = xpPerDamage;
            this.lo = lo;
            this.hi = hi;
        }
    }

    /**
     * Picks the damage to apply from the per-skill predictions for one hit.
     *
     * <p>A calibrated tree is authoritative - once its xp fraction is pinned the
     * hit isn't ambiguous - so the lowest calibrated prediction is trusted;
     * if several agree, that's the safest choice. When nothing is calibrated, the
     * uncalibrated brackets are intersected: the lowest damage consistent with
     * <em>all</em> streams is the safest estimate. If the intersection is empty
     * (glitch), fall back to the narrowest single bracket.</p>
     *
     * @param predictions per-skill predictions for the same hit; must not be empty
     */
    public static int chooseHit(List<SkillPrediction> predictions) {
        Integer calibrated = null;
        int mostPrecise = 0;
        int bestRate = Integer.MIN_VALUE;

        int jointLo = 1;
        int jointHi = Integer.MAX_VALUE;
        int uncalibratedCount = 0;

        for (SkillPrediction prediction : predictions) {
            if (prediction.calibrated) {
                calibrated = calibrated == null
                        ? prediction.damage
                        : Math.min(calibrated, prediction.damage);
            } else {
                uncalibratedCount++;
                // Intersect this stream's bracket.
                jointLo = Math.max(jointLo, prediction.lo);
                jointHi = Math.min(jointHi, prediction.hi);
            }
            if (prediction.xpPerDamage > bestRate) {
                bestRate = prediction.xpPerDamage;
                mostPrecise = prediction.damage;
            }
        }

        if (calibrated != null) {
            return calibrated;
        }

        if (uncalibratedCount >= 2 && jointLo <= jointHi) {
            // All uncalibrated streams agree on at least one damage; pick the
            // lowest, which is safe (never over-predicts the real hit).
            return jointLo;
        }

        // No useful intersection (glitch, or only one stream): fall back to
        // the single narrowest bracket.
        return mostPrecise;
    }

    private Predictor.Properties buildProperties(Skill skill, NPC npc, int weapon, int attackStyle, Enemy enemy) {
        return new Predictor.Properties(skill,
                attackStyle == 3,
                POWERED_STAVES.contains(weapon),
                npc, enemy.getModifier(), enemy.getDamageMultiplier());
    }

    private void handleAoe(Predictor.Properties properties, int damage) {
        NPC npc = properties.npc;
        List<Enemy> nearby = activeEnemies.values().stream()
                .filter(enemy -> npc.getWorldLocation().distanceTo(enemy.getNpc().getWorldLocation()) <= 1)
                .collect(Collectors.toList());

        if (nearby.stream().anyMatch(e -> npc.getId() != e.getNpc().getId())) {
            predictor.reset(); // can't determine how much each npc was damaged, reset instead
        }

        final int clumpHp = nearby.stream().mapToInt(Enemy::getCurrentHealth).sum();
        if (damage >= clumpHp) {
            sendClumpDamage(nearby);
        }
    }

    private void sendClumpDamage(List<Enemy> enemies) {
        for (Enemy enemy : enemies) {
            final int npcIndex = enemy.getNpc().getIndex();
            final EntityDamaged ev = new EntityDamaged(npcIndex, enemy.getCurrentHealth());
            if (party.isInParty()) {
                clientThread.invokeLater(() -> party.send(ev));
            }
            onEntityDamaged(ev);
        }
    }

    private void sendDamage(NPC npc, int damage) {
        if (damage <= 0) {
            return;
        }

        final int npcIndex = npc.getIndex();
        final EntityDamaged entityDamaged = new EntityDamaged(npcIndex, damage);

        if (party.isInParty()) {
            clientThread.invokeLater(() -> party.send(entityDamaged));
        }
        onEntityDamaged(entityDamaged);
    }

    /**
     * Computes the difference between the updated xp drop and the previous one
     *
     * @param skill Skill XP was received in.
     * @param xp    Updated XP amount.
     */
    private void preProcessXpDrop(Skill skill, int xp) {
        int diff = xp - previousXps.getOrDefault(skill, 0);
        previousXps.put(skill, xp);
        enqueueXpDrop(skill, diff);
    }

    /**
     * Captures an xp drop for the current tick. Drops for the same target and
     * skill are summed so the batch can be predicted as one value.
     */
    private void enqueueXpDrop(Skill skill, int xp) {
        if (xp == 0 || !validSkills.contains(skill)) {
            return;
        }
        pendingXp.merge(skill, xp, Integer::sum);
    }

    /**
     * Processes the xp drops collected during the previous tick as a single
     * batch per target/skill.
     */
    @Subscribe
    public void onGameTick(GameTick tick) {
        if (pendingXp.isEmpty()) {
            return;
        }
        Map<Skill, Integer> drops = new EnumMap<>(pendingXp);
        pendingXp.clear();

        // The drops happened during the tick that just ended, so this is the
        // target / weapon / style that produced them.
        Player player = client.getLocalPlayer();
        if (player == null) {
            return;
        }
        Actor entity = player.getInteracting();
        if (!(entity instanceof NPC)) {
            return;
        }
        NPC npc = (NPC) entity;
        int weapon = player.getPlayerComposition().getEquipmentId(KitType.WEAPON);
        int attackStyle = client.getVarpValue(VarPlayerID.COM_MODE);
        processXpBatch(drops, npc, weapon, attackStyle);
    }

    /**
     * Queues damage on an entity. If the entity is a shadow, it hides the shadow.
     * If the entity is Akkha, it will highlight her.
     *
     * @param entityDamaged event
     */
    @Subscribe
    public void onEntityDamaged(EntityDamaged entityDamaged) {
        PartyMember localPlayer = party.getLocalMember();

        if (localPlayer != null) {
            if (localPlayer.getMemberId() == entityDamaged.getMemberId()) {
                return; // Don't process your own events
            }
        }

        Integer npcIndex = entityDamaged.getNpcIndex();
        Enemy enemy = activeEnemies.getOrDefault(npcIndex, null);
        if (enemy != null) {
            boolean died = enemy.queueDamage(entityDamaged.getDamage());
            NPC liveNpc = enemy.getNpc();
            if (died && enemy.isHideOnDeath() && liveNpc != null
                    && enemyTrackingConfig.shouldHide(liveNpc.getId())) {
                // npc.setDead is a RuneLite NPC API that requires the client thread.
                // onEntityDamaged can come from the party/WebSocket thread, so post
                // the side effect onto the client thread.
                clientThread.invoke(() -> liveNpc.setDead(true));
            }
        }
    }

    @Subscribe
    public void onStatChanged(StatChanged xpDrop) {
        preProcessXpDrop(xpDrop.getSkill(), xpDrop.getXp());
    }

    @Subscribe
    public void onFakeXpDrop(FakeXpDrop xpDrop) {
        //TODO hopefully this works. I don't have 200m in magic to find out.
        enqueueXpDrop(xpDrop.getSkill(), xpDrop.getXp());
    }

    /**
     * Removes the hit from queued damage.
     *
     * @param hit hitsplat
     */
    @Subscribe
    public void onHitsplatApplied(HitsplatApplied hit) {
        Hitsplat hitsplat = hit.getHitsplat();
        if (hitsplat.getAmount() <= 0) {
            return;
        }

        Actor actor = hit.getActor();
        if (actor instanceof NPC) {
            NPC npc = (NPC) actor;
            Enemy enemy = activeEnemies.getOrDefault(npc.getIndex(), null);
            if (enemy == null) {
                Trace.damage("hitsplat on untracked NPC {} (id={} idx={}) tick={} amount={} type={} mine={} others={}",
                        npc.getName(), npc.getId(), npc.getIndex(),
                        client.getTickCount(), hitsplat.getAmount(), hitsplat.getHitsplatType(),
                        hitsplat.isMine(), hitsplat.isOthers());
                return;
            }

            int amount = hitsplat.getAmount();
            int type = hitsplat.getHitsplatType();
            int tick = client.getTickCount();
            int disappearsOn = hitsplat.getDisappearsOnGameCycle();
            boolean mine = hitsplat.isMine();
            boolean others = hitsplat.isOthers();

            switch (type) {
                case HitsplatID.HEAL:
                case HitsplatID.CYAN_UP:
                    // Seems that nightmare totems use this when healed
                case HitsplatID.DAMAGE_OTHER_WHITE:
                    enemy.heal(amount);
                    Trace.damage("HEAL {} on {}(idx={} id={}) tick={} type={} mine={} others={} fade={} (hp now {})",
                            amount, npc.getName(), npc.getIndex(), npc.getId(),
                            tick, type, mine, others, disappearsOn,
                            enemy.getCurrentHealth());
                    break;
                default:
                    enemy.hit(amount);
                    Trace.damage("HIT  {} on {}(idx={} id={}) tick={} type={} mine={} others={} fade={} (hp now {}, queued now {})",
                            amount, npc.getName(), npc.getIndex(), npc.getId(),
                            tick, type, mine, others, disappearsOn,
                            enemy.getCurrentHealth(), enemy.getQueuedDamage());
            }
        }
    }

    /**
     * Some enemies signal death by changing NPC id rather than despawning.
     * When that happens, apply the same hide/remove logic as a normal death.
     */
    @Subscribe
    public void onNpcChanged(NpcChanged event) {
        NPC npc = event.getNpc();
        Enemy enemy = activeEnemies.get(npc.getIndex());
        if (enemy == null) {
            return;
        }

        int oldId = event.getOld().getId();
        int newId = npc.getId();
        if (enemy.isNpcChangeDeath(oldId, newId)) {
            NPC liveNpc = enemy.getNpc();
            if (enemy.isHideOnDeath() && liveNpc != null
                    && enemyTrackingConfig.shouldHide(liveNpc.getId())) {
                clientThread.invoke(() -> liveNpc.setDead(true));
            }
            activeEnemies.remove(npc.getIndex());
        }
    }
}
