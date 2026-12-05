# Damage prediction design

This document describes how the plugin turns experience drops into a predicted
hit, how that is batched across skills, and how the prediction tree is kept
bounded. It covers the Fractured Archive (TFA) work but most of it is general.

## Background: fractional xp

The game awards fractional combat xp but only ever displays the integer part.
The leftover fraction is retained and rolls into the next hit. Working in tenths
of an xp:

```
precise = computePrecise(damage, props)   // xp for this hit, in tenths
drop    = (carry + precise) / 10          // what the client shows
carry   = (carry + precise) % 10          // hidden, rolls into the next hit
```

`PredictionTree.available` is the set of carries still considered possible
(initially `{0..9}`); `getFrac()` returns the carry once it is narrowed to a
single value ("calibrated").

The per-damage xp rates are:

| skill | precise xp per damage | bracket |
|---|---|---|
| `ATTACK` / `STRENGTH` / `RANGED` | `40·d` tenths | 0.25 damage per drop |
| `MAGIC` (powered staff, non-defensive) | `20·d` | 0.5 |
| `MAGIC` (powered staff, defensive) | `floor(40·d/3)` | 0.75 |
| `HITPOINTS` | `floor(40·d/3)` | 0.75 |
| ordinary spells | not implemented (`// TODO spells`) | — |

All of the above are multiplied by the enemy's `getModifier()` (the PvM xp
multiplier, 1.0 for a standard enemy, 0.2 for the Inert Guardian).

Consequently a point of combat-skill xp is worth **three times** as much damage
resolution as a point of Hitpoints xp, and that is the whole reason the batching
below exists.

## Per-skill predictor

`Predictor` keeps one `PredictionTree` per skill. For a drop `xp`:

1. `findHit(xp, props)` finds the hit whose displayed drop equals `xp` (the
   smallest such hit, i.e. an upper bound).
2. `insertInto` feeds the drop into the tree, branching each live leaf into the
   "bonus xp" / "no bonus xp" cases and filtering `available` by the carry.
3. `treePredict` returns `hit` when a calibrated tree uniquely identifies it,
   otherwise `findHit − 1` (a conservative lower bound).

The predictor deliberately under-predicts rather than over-predicts, because a
false death indication is worse than a missed one.

## Multi-skill batching

`DamageHandler` no longer predicts from a single drop:

- `onStatChanged` / `onFakeXpDrop` capture `(skill, xp, target, weapon,
  attackStyle)` and add it to a queue. Nothing is predicted yet.
- `onGameTick` drains the queue and groups the drops **by target**.
- `processXpBatch` runs every skill that reported xp for that hit through its
  own tree and collects a `SkillPrediction(damage, calibrated, xpPerDamage)`.
- `chooseHit` reduces the list to one number.

Capturing the target/weapon/attack style at drop time matters: the deferred
prediction must use the context that was live when the xp was awarded, not
whatever the player happens to be doing a tick later.

### Choosing between the predictions

`DamageHandler.chooseHit`:

- if any tree is calibrated, use the lowest calibrated hit (calibrated trees are
  authoritative, and agreeing is the safest choice);
- otherwise use the prediction of the skill with the **highest xp per damage**,
  i.e. the narrowest damage bracket (melee/ranged > magic > hitpoints).

The "lowest prediction" rule is used only when nothing is calibrated; measured
over 200k random hits, the highest-rate skill is strictly better than the
minimum (0.62 vs 1.31 mean absolute error at the guardian's rate).

## Bounding the prediction tree

At a normal xp rate `computePrecise` moves ~13 tenths per hit, so adjacent hits
produce different drops and the tree converges immediately. At the guardian's
0.2 rate it moves only ~2.7 tenths, so ~4 hits share one drop and the tree
cannot pin the carry quickly.

Two problems followed from that:

- **Exponential growth.** Each drop doubled the live hypotheses, and
  `getLeaves()` walked every node (including discarded ones) on each insert, so
  the cost was quadratic: ~1.4s for 1k inserts, ~100s for 5k, then OOM.
- **Residual over-prediction.** `findHit − 1` is not a lower bound when the
  bracket is ~4 hits wide, so the fallback could still predict too high.

The tree fix:

- the root caches its live-leaf list (`cachedLeaves`), and `getLeaves` returns it
  instead of walking the tree;
- `insertInto` builds the next leaf list directly as it branches;
- `collapse` de-duplicates leaves with the same carry set, caps the list at
  `MAX_LEAVES`, and **detaches the discarded history**, so the retained node
  count is bounded.

Result: leaves capped at 50, `nodes = 1`, linear cost (~29µs per insert; 500k in
~14.5s). The full test suite runs in ~8s, of which the 100k-hit accuracy test is
~3s.

## TFA specifics (Inert Guardian)

- `InertGuardian.getModifier()` returns `0.2` — the guardian awards 1/5 the usual
  Hitpoints xp (in-game 150 damage yields 40 xp rather than 200).
- Its HP scales with team size (`SCALED_HP`), synced from the TFA party varbits
  on spawn and on activation.
- Its `flatarmour = -4` is **not** modelled. Flat armour is additive and
  xp-neutral (the xp is computed from the pre-armour damage roll), so it does
  not explain the 1/5 rate and would only matter if it were stacked on top of
  the per-hit roll. The predictor reads the post-armour damage from the xp.

## Measured results

Randomised benchmark, 200k hits per row, both streams simulated with the game's
flooring and an independent carry per stream:

| scaling | max hit | HP-only MAE | all-skills MAE | HP overshoot | all-skills overshoot |
|---|---|---|---|---|---|
| 0.20 | 12 | 1.168 | **0.541** | 24.59% | **0.20%** |
| 0.20 | 40 | 1.309 | **0.620** | 25.26% | **0.08%** |
| 0.20 | 80 | 1.312 | **0.629** | 24.25% | **0.06%** |
| 1.00 | 40 | 0.106 | **0.000** | 0.00% | 0.00% |

So at the reduced rate the extra stream roughly halves the mean error and drops
"hits too hard" from ~25% of hits to ~0.1%. At a normal rate the combat stream
is effectively exact.

## Open ideas

Ordered by expected value, not effort:

- **HP-bar varbit** (`HPBAR_HUD_HP` / `HPBAR_HUD_BASEHP`) for non-boss enemies.
  Already used for bosses; if the guardian reports there it gives ground-truth
  `currentHealth` for the death comparison with no xp inference at all. First
  step is simply to log whether the varbit is populated for it.
- **Cumulative rate calibration.** Total xp is known exactly and total damage is
  known exactly (from the hitsplats that are applied), so `cumXp ≈ rate ×
  cumDamage` detects a wrong rate/flat-armour assumption and self-corrects.
- **Joint constraint across streams.** The true damage must satisfy both drops'
  constraints. Measured against known carries, intersecting the two candidate
  sets cuts the Ranged stream's ~1.39 candidates/hit to ~1.29 at the 0.2 rate
  (tighter on ~10% of hits, true hit never excluded); no gain at normal rates
  because the combat stream is already exact. Real but small, and needs a
  combined predictor rather than two independent trees.
- **Magic spells.** `computePrecise`'s Magic branch is a `// TODO spells` and
  returns 0 unless a powered staff is used, so ordinary casters get no third
  stream. Won't-fix for now.
- **Rejected: hitsplat feedback for the carry.** The exact hitsplat could seed
  the carry directly, but `isMine()` also covers thralls and vengeance/recoil,
  which award no xp. Pairing the two streams is fragile, so it is not used.
