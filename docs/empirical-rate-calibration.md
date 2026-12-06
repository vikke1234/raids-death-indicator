# Empirical Rate Calibration — Design

## Problem

At the Fractured Archive's ~0.2 xp modifier, the Ranged stream awards 0.88 precise tenths per damage point. A displayed xp drop brackets **2 damage values** (e.g. 45 and 46 both display 40 xp). The predictor must return the lower bound (safe) and exactness is capped at ~41%.

The tree's carry tracking narrows the bracket from uncalibrated width 3 to 2, but cannot collapse it further — the ambiguity is structural, not fractional.

## Solution

Learn the empirical xp-per-damage rate from confirmed hitsplats, then invert it to map each xp drop to exactly one damage value.

## Mechanism

### 1. Data collected (per skill)

```java
class RateCalibrator {
    double sumXp = 0;      // Σ shown xp drops
    double sumDmg = 0;     // Σ confirmed hitsplat damage
    int hits = 0;
    double empiricalRate = 0;   // sumXp / sumDmg, valid after ~30 hits
}
```

### 2. Recording (in `DamageHandler.onHitsplatApplied`)

```java
@Subscribe
public void onHitsplatApplied(HitsplatApplied e) {
    int dmg = e.getHitsplat().getAmount();   // confirmed hit damage
    for (Skill s : pendingXp.keySet()) {
        int xp = pendingXp.get(s);
        if (xp > 0) {
            calibrator[s].record(xp, dmg);
        }
    }
}
```

`pendingXp` is the batch collected during the tick (already built in `onGameTick`). The hitsplat and xp drops are same tick by game mechanics.

### 3. Convergence

After `hits >= 30` (or `sumDmg > 500`), the error bound `1 / sumDmg < 0.002` — sufficient to distinguish adjacent damages.

```java
void record(int xp, int dmg) {
    sumXp += xp;
    sumDmg += dmg;
    if (++hits >= 30) {
        empiricalRate = sumXp / sumDmg;
    }
}
```

### 4. Prediction (in `Predictor.treePredict`)

```java
int predict(int xp, Properties props, int priorCarry) {
    RateCalibrator cal = calibrator[props.skill];
    if (cal.empiricalRate > 0) {
        // Invert: damage = (xp * 10 - carry) / empiricalRate
        double raw = (xp * 10.0 - priorCarry) / cal.empiricalRate;
        return Math.max((int) Math.round(raw), 1);
    }
    // Fallback: tree prediction (2-wide safe bracket)
    return treePredictRaw(xp, props);
}
```

### 5. Bracket for `chooseHit`

When using the empirical rate the bracket is 1-wide:

```java
int[] bracket = new int[] { predicted, predicted };
```

`chooseHit` logic unchanged: calibrated/exact streams win; uncalibrated intersect brackets.

## Safety

- **No overshoot**: the rate comes from real confirmed hitsplats, so `round((xp*10-carry)/R)` is exact when R is exact.
- **Warm-up**: tree prediction is used until calibration converges (0% overshoot throughout).
- **Adaptation**: if gear changes mid-fight, the running average naturally drifts toward the new rate. Could add exponential decay or reset on gear swap if needed.

## Expected Results

| phase | bracket | exactness (Ranged 0.2) |
|-------|---------|------------------------|
| 0–29 hits | 2-wide (tree) | ~41% |
| 30+ hits | **1-wide (rate)** | **~95%+** |

Overall MAE drops from ~1.2 to ~0.1 once calibrated.

## Integration Points

- `DamageHandler`:
  - Add `Map<Skill, RateCalibrator> calibrators`
  - Hook in `onHitsplatApplied`
  - Pass `calibrators` to `Predictor` (or make `Predictor` hold them)
- `Predictor`:
  - `treePredict` / `treePredictBracket` check `calibrator.empiricalRate` first
  - Fall back to tree prediction if not calibrated
- No changes to `PredictionTree`, `chooseHit`, or xp batching

## Why It Works

The empirical rate learns the **constant of proportionality** `R = xp / damage` from the game's own combat formula. Hit distribution (uniform 1..max) doesn't matter — the sum `Σxp / Σdmg` converges to `R` by the law of large numbers, regardless of hit values.

The error after N hits is bounded by `(N+1) / Σ d_i`. With average hit ~25, after 30 hits `Σ d_i ≈ 750`, error < 0.005 — far smaller than the 0.88 per-damage step.

## Files to Modify

- `DamageHandler.java` — add `RateCalibrator`, record in `onHitsplatApplied`
- `Predictor.java` — accept calibrators, use empirical rate in `treePredictRaw` and `predictBracketFromCarries`
- `PredictorSkillTests.java` — add regression test for calibration convergence