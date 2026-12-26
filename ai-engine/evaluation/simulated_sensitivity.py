"""How does the CODE behave on made-up people? (SIMULATED data only.)

For many made-up people (different random seeds) this script measures:
  - false alarms: a calm person is labelled MODERATE/HIGH, gets an anomaly, or gets a RISING/FALLING trend;
  - detection: a person with an injected "stress episode" of a given strength is labelled MODERATE/HIGH;
  - what happens when a signal is missing, the readings are noisier, or the baseline is short.

READ THIS BEFORE QUOTING ANY NUMBER: the episode strength and the noise are numbers I invented (tests/simulation.py).
The result tells you how the software behaves on that made-up world. It says NOTHING about how well the engine
works on real people. Real accuracy has not been measured.

The made-up world is EASY: the noise is independent from minute to minute, so a 15-minute median is far more precise
than a real one (real signals drift, are correlated and change from day to day). A 0 % false-alarm rate in the plain
calm case is therefore an artefact of the simulation, not a property of the engine. Condition 4 adds a day that is
simply "different from usual" (no stress) to show how fast false alarms appear when the world is less tidy.

Run:  python evaluation/simulated_sensitivity.py [number of people, default 200]
"""
from __future__ import annotations

import os
import sys
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
sys.path.insert(0, os.path.join(ROOT, "tests"))

import simulation as sim  # noqa: E402
from stressguard_ai.engine import analyze  # noqa: E402
from stressguard_ai.schemas import AnalyzeRequest  # noqa: E402

N = int(sys.argv[1]) if len(sys.argv) > 1 else 200


def run(seed: int, stress: float, days: int = 8, metrics=("hr", "hrv", "resp", "temp", "eda"), noise: float = 1.0):
    profile = dict(sim.PROFILE)
    for k in ("hr_sd", "hrv_sd", "resp_sd", "temp_sd", "eda_sd"):
        profile[k] = profile[k] * noise
    end = sim.end_of_history(days=days)
    recs = sim.history(seed=seed, days=days, metrics=metrics, profile=profile) + \
        sim.current_window(end, seed=10_000 + seed, stress=stress, metrics=metrics, profile=profile)
    return analyze(AnalyzeRequest(records=recs))


def run_off_day(seed: int, shift_sd: float, stress: float = 0.0):
    """Like run(), but the CURRENT day is shifted away from the usual level in every signal by a random amount
    (shift_sd = size in units of that signal's normal spread). Nothing here is stress: it is an 'off day'."""
    import numpy as np
    rng = np.random.default_rng(50_000 + seed)
    profile = dict(sim.PROFILE)
    for m in ("hr", "hrv", "resp", "temp", "eda"):
        profile[m] = profile[m] + float(rng.normal(0, shift_sd)) * profile[m + "_sd"]
    end = sim.end_of_history()
    recs = sim.history(seed=seed) + sim.current_window(end, seed=10_000 + seed, stress=stress, profile=profile)
    return analyze(AnalyzeRequest(records=recs))


def pct(k: int, n: int) -> str:
    return f"{100 * k / n:5.1f} %" if n else "   n/a"


def main() -> None:
    print(f"SIMULATED people: {N}. Made-up noise and episode sizes. Not a measurement of real people.\n")

    print("1. Calm person (no episode)")
    levels, anomalies, trends, idx = Counter(), 0, Counter(), []
    for s in range(N):
        r = run(s, 0.0)
        levels[r.prediction.level] += 1
        anomalies += bool(r.anomalies)
        trends[r.trend.direction if r.trend.status == "OK" else "none"] += 1
        idx.append(r.prediction.stress_index)
    idx.sort()
    print(f"   level LOW {pct(levels['LOW'], N)}   MODERATE {pct(levels['MODERATE'], N)}   HIGH {pct(levels['HIGH'], N)}")
    print(f"   at least one anomaly (false alarm): {pct(anomalies, N)}")
    print(f"   trend label: STABLE {pct(trends['STABLE'], N)}   RISING {pct(trends['RISING'], N)}   FALLING {pct(trends['FALLING'], N)}   none {pct(trends['none'], N)}")
    print(f"   index: median {idx[N // 2]:.1f}, 5th to 95th percentile {idx[int(N * 0.05)]:.1f} to {idx[int(N * 0.95)]:.1f}")

    print("\n2. Injected episode: share labelled MODERATE or HIGH (episode strength 1.0 = a large, made-up change in all five signals)")
    for strength in (0.1, 0.25, 0.5, 1.0):
        hit = sum(run(s, strength).prediction.level != "LOW" for s in range(N))
        high = sum(run(s, strength).prediction.level == "HIGH" for s in range(N))
        print(f"   strength {strength:4.2f}: MODERATE or HIGH {pct(hit, N)}   HIGH {pct(high, N)}")

    print("\n3. Harder conditions (calm person: false-alarm side / strength 0.5: detection side)")
    for label, kw in (("only heart rate available", dict(metrics=("hr",))),
                      ("heart rate + HRV only", dict(metrics=("hr", "hrv"))),
                      ("noise twice as large", dict(noise=2.0)),
                      ("short baseline (4 days)", dict(days=4))):
        calm = [run(s, 0.0, **kw) for s in range(N)]
        epi = [run(s, 0.5, **kw) for s in range(N)]
        ok_calm = [r for r in calm if r.prediction]
        ok_epi = [r for r in epi if r.prediction]
        fa = sum(r.prediction.level != "LOW" for r in ok_calm)
        det = sum(r.prediction.level != "LOW" for r in ok_epi)
        conf = sum(r.prediction.confidence for r in ok_calm) / max(1, len(ok_calm))
        print(f"   {label:28s} false alarm {pct(fa, len(ok_calm))}   detection {pct(det, len(ok_epi))}   mean confidence {conf:.2f}   (no estimate: {N - len(ok_calm)})")

    print("\n4. 'Off day' without any stress: every signal sits a random distance from its usual level (size in normal spreads)")
    for sd in (0.5, 1.0, 1.5):
        rs = [run_off_day(s, sd) for s in range(N)]
        fa = sum(r.prediction.level != "LOW" for r in rs)
        hi = sum(r.prediction.level == "HIGH" for r in rs)
        an = sum(bool(r.anomalies) for r in rs)
        print(f"   off-day size {sd:3.1f}: labelled MODERATE or HIGH {pct(fa, N)}   HIGH {pct(hi, N)}   with an anomaly {pct(an, N)}")


if __name__ == "__main__":
    main()
