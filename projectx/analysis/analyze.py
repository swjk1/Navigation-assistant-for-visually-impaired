#!/usr/bin/env python3
"""
ProjectX 2026 evaluation analysis pipeline (Task 3.7).

Takes benchmark result JSON files (and optional belief-scoring JSON files) and produces every
table and figure required for the paper and appendix in one command:
  - Table 1: Summary per design (verified success, raw success, verified SPL, wrong-room rate,
             1 m verified success, time to success, model calls & USD/trip)
  - Primary & Secondary paired comparisons: building-clustered stratified bootstrap (10,000
             resamples, 95% CI) with Holm-Bonferroni correction across secondary tests
  - Figure 1: Paired differences from B1 and Follow the Signs, with 95% bootstrap intervals
  - Figure 2: Verified success against time (computed from arrival times under long limit)
  - Figure 3: Ceilings (what perfect reading, perfect route, and true beliefs add)
  - Appendix: Per-family breakdown, known- vs unknown-rule split, belief scoring (log score &
              midrank), reading-rate sensitivity sweep, and real floor plans (if provided)

Usage:
  python projectx/analysis/analyze.py --manifest manifest.json --out projectx/results/tables
  python projectx/analysis/analyze.py --dir projectx/results/raw --out projectx/results/out
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import re
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

import numpy as np

# Use non-interactive backend so headless runs never require a display.
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt


BOOTSTRAP_RESAMPLES = 10_000
BOOTSTRAP_SEED = 20260107
TIME_CURVE_GRID_SECONDS = [30, 60, 90, 120, 180, 240, 300, 420, 540, 720, 900]


@dataclass(frozen=True)
class RunObs:
    episode: str
    family: str
    building_id: str
    seed: int
    success: bool
    verified_success: bool
    spl: float
    verified_spl: float
    false_arrival: bool
    fell: bool
    seconds: float
    walked: float
    shortest: float
    success_1m: Optional[bool]
    verified_success_1m: Optional[bool]
    model_calls: Optional[int]
    model_cost_usd: Optional[float]
    model_failures: Optional[int]
    rule_known: Optional[bool]


@dataclass
class DesignData:
    label: str
    path: str
    design: str
    commit: Optional[str]
    seeds: int
    runs: List[RunObs]

    def by_key(self) -> Dict[Tuple[str, int], RunObs]:
        return {(r.episode, r.seed): r for r in self.runs}


@dataclass
class PairedResult:
    name: str
    baseline: str
    candidate: str
    metric: str
    n_buildings: int
    n_families: int
    n_pairs: int
    baseline_mean: float
    candidate_mean: float
    delta: float
    ci_low: float
    ci_high: float
    p_value: float
    p_holm: Optional[float] = None
    is_primary: bool = False


def infer_building_id(episode_id: str) -> str:
    """Fallback building ID parser matching Benchmark.buildingOf in Kotlin."""
    m = re.match(r"^((?:proc|mf)-(?:tune|test)-(?:proc|mf)-[a-z-]+?-\d+)-", episode_id)
    if m:
        return m.group(1)
    m = re.match(r"^(px-(?:dev|sealed|real)-(?:sf|mf)-[a-z0-9-]+?-\d+)-\d+-", episode_id)
    if m:
        return m.group(1)
    return episode_id.split("-")[0]


def load_result_file(
    path: Path,
    label: Optional[str] = None,
    known_families: Optional[set[str]] = None,
    unknown_families: Optional[set[str]] = None,
) -> DesignData:
    raw = json.loads(path.read_text(encoding="utf-8"))
    runs: List[RunObs] = []
    for ep in raw.get("episodes", []):
        eid = ep["id"]
        family = ep.get("building", "unknown")
        bldg = ep.get("buildingId") or infer_building_id(eid)
        shortest = float(ep.get("shortest", 0.0))
        rule_known: Optional[bool] = None
        if "ruleKnown" in ep:
            rule_known = bool(ep["ruleKnown"])
        elif known_families is not None and family in known_families:
            rule_known = True
        elif unknown_families is not None and family in unknown_families:
            rule_known = False

        for r in ep.get("runs", []):
            succ = bool(r["success"])
            # Fall back to raw success only for legacy pre-Task-3 files that lack verifiedSuccess.
            v_succ = bool(r["verifiedSuccess"]) if "verifiedSuccess" in r else succ
            spl = float(r["spl"])
            v_spl = float(r["verifiedSpl"]) if "verifiedSpl" in r else (spl if v_succ else 0.0)
            mu = r.get("modelUsage")
            runs.append(
                RunObs(
                    episode=eid,
                    family=family,
                    building_id=bldg,
                    seed=int(r["seed"]),
                    success=succ,
                    verified_success=v_succ,
                    spl=spl,
                    verified_spl=v_spl,
                    false_arrival=bool(r.get("falseArrival", False)),
                    fell=bool(r.get("fell", False)),
                    seconds=float(r["seconds"]),
                    walked=float(r.get("walked", 0.0)),
                    shortest=shortest,
                    success_1m=bool(r["success1m"]) if "success1m" in r else None,
                    verified_success_1m=bool(r["verifiedSuccess1m"]) if "verifiedSuccess1m" in r else None,
                    model_calls=int(mu["calls"]) if isinstance(mu, dict) and "calls" in mu else None,
                    model_cost_usd=float(mu["costUsd"]) if isinstance(mu, dict) and "costUsd" in mu else None,
                    model_failures=int(mu["failures"]) if isinstance(mu, dict) and "failures" in mu else None,
                    rule_known=rule_known,
                )
            )
    return DesignData(
        label=label or raw.get("design") or raw.get("name") or path.stem,
        path=str(path),
        design=raw.get("design") or raw.get("name") or path.stem,
        commit=raw.get("commit"),
        seeds=int(raw.get("seeds", 1)),
        runs=runs,
    )


def metric_value(obs: RunObs, metric: str) -> float:
    if metric == "verified_spl":
        return obs.verified_spl
    if metric == "verified_success":
        return 1.0 if obs.verified_success else 0.0
    if metric == "success":
        return 1.0 if obs.success else 0.0
    if metric == "spl":
        return obs.spl
    if metric == "false_arrival":
        return 1.0 if obs.false_arrival else 0.0
    if metric == "verified_success_1m":
        return 1.0 if obs.verified_success_1m else 0.0
    if metric == "seconds":
        return obs.seconds
    raise ValueError(f"Unknown metric: {metric}")


def summarize_runs(runs: Sequence[RunObs]) -> Dict[str, Any]:
    """Building-averaged summary metrics alongside run-level counts."""
    if not runs:
        return {"runs": 0, "buildings": 0}
    by_bldg: Dict[str, List[RunObs]] = defaultdict(list)
    for r in runs:
        by_bldg[r.building_id].append(r)

    def bldg_mean(fn) -> float:
        return float(np.mean([np.mean([fn(x) for x in grp]) for grp in by_bldg.values()]))

    v_succ_runs = [r for r in runs if r.verified_success]
    s1m_present = [r for r in runs if r.verified_success_1m is not None]
    calls_present = [r for r in runs if r.model_calls is not None]
    cost_present = [r for r in runs if r.model_cost_usd is not None]

    return {
        "runs": len(runs),
        "buildings": len(by_bldg),
        "verified_success": bldg_mean(lambda r: 1.0 if r.verified_success else 0.0),
        "raw_success": bldg_mean(lambda r: 1.0 if r.success else 0.0),
        "verified_spl": bldg_mean(lambda r: r.verified_spl),
        "raw_spl": bldg_mean(lambda r: r.spl),
        "wrong_room_rate": bldg_mean(lambda r: 1.0 if r.false_arrival else 0.0),
        "fall_rate": bldg_mean(lambda r: 1.0 if r.fell else 0.0),
        "verified_success_1m": (
            bldg_mean(lambda r: 1.0 if r.verified_success_1m else 0.0) if s1m_present else None
        ),
        "mean_seconds_verified": (
            float(np.mean([r.seconds for r in v_succ_runs])) if v_succ_runs else None
        ),
        "mean_seconds_all": bldg_mean(lambda r: r.seconds),
        "mean_model_calls": float(np.mean([r.model_calls for r in calls_present])) if calls_present else None,
        "mean_model_cost_usd": float(np.mean([r.model_cost_usd for r in cost_present])) if cost_present else None,
    }


def paired_stratified_bootstrap(
    baseline: DesignData,
    candidate: DesignData,
    metric: str = "verified_spl",
    name: Optional[str] = None,
    is_primary: bool = False,
    resamples: int = BOOTSTRAP_RESAMPLES,
    seed: int = BOOTSTRAP_SEED,
    episode_filter: Optional[Any] = None,
) -> PairedResult:
    """
    Paired building-clustered bootstrap stratified by building family (TASK-3 section 3.6):
      1. Match runs by (episode, seed).
      2. Average trips and seeds within each building for baseline and candidate.
      3. Compute paired difference d_b = candidate_b - baseline_b per building.
      4. Resample buildings with replacement WITHIN each family (preserving family counts)
         for `resamples` replicates and compute the overall mean paired difference.
      5. Report 95% percentile interval and two-sided bootstrap p-value.
    """
    base_map = baseline.by_key()
    cand_map = candidate.by_key()
    shared_keys = sorted(set(base_map.keys()) & set(cand_map.keys()))
    if episode_filter is not None:
        shared_keys = [k for k in shared_keys if episode_filter(base_map[k])]
    if not shared_keys:
        raise ValueError(f"No shared (episode, seed) pairs between {baseline.label} and {candidate.label}")

    bldg_base: Dict[str, List[float]] = defaultdict(list)
    bldg_cand: Dict[str, List[float]] = defaultdict(list)
    bldg_family: Dict[str, str] = {}

    for k in shared_keys:
        rb = base_map[k]
        rc = cand_map[k]
        bldg_base[rb.building_id].append(metric_value(rb, metric))
        bldg_cand[rb.building_id].append(metric_value(rc, metric))
        bldg_family[rb.building_id] = rb.family

    by_family: Dict[str, List[float]] = defaultdict(list)
    base_means: List[float] = []
    cand_means: List[float] = []
    diffs_all: List[float] = []

    for bldg in sorted(bldg_base.keys()):
        mb = float(np.mean(bldg_base[bldg]))
        mc = float(np.mean(bldg_cand[bldg]))
        d = mc - mb
        base_means.append(mb)
        cand_means.append(mc)
        diffs_all.append(d)
        by_family[bldg_family[bldg]].append(d)

    n_buildings = len(diffs_all)
    point_base = float(np.mean(base_means))
    point_cand = float(np.mean(cand_means))
    point_delta = float(np.mean(diffs_all))

    rng = np.random.default_rng(seed)
    boot_sum = np.zeros(resamples, dtype=np.float64)
    for fam in sorted(by_family.keys()):
        arr = np.asarray(by_family[fam], dtype=np.float64)
        nf = arr.size
        idx = rng.integers(0, nf, size=(resamples, nf))
        boot_sum += arr[idx].sum(axis=1)
    boot_means = boot_sum / float(n_buildings)

    ci_low, ci_high = np.percentile(boot_means, [2.5, 97.5])
    # Two-sided bootstrap p-value (exact count with +1 smoothing to avoid exact 0).
    p_le = (int(np.sum(boot_means <= 0.0)) + 1) / (resamples + 1)
    p_ge = (int(np.sum(boot_means >= 0.0)) + 1) / (resamples + 1)
    p_val = float(min(1.0, 2.0 * min(p_le, p_ge)))

    return PairedResult(
        name=name or f"{candidate.label} vs {baseline.label} ({metric})",
        baseline=baseline.label,
        candidate=candidate.label,
        metric=metric,
        n_buildings=n_buildings,
        n_families=len(by_family),
        n_pairs=len(shared_keys),
        baseline_mean=point_base,
        candidate_mean=point_cand,
        delta=point_delta,
        ci_low=float(ci_low),
        ci_high=float(ci_high),
        p_value=p_val,
        is_primary=is_primary,
    )


def apply_holm_correction(results: List[PairedResult]) -> None:
    """Applies Holm-Bonferroni step-down correction to all non-primary tests in-place."""
    secondary_indices = [i for i, r in enumerate(results) if not r.is_primary]
    m = len(secondary_indices)
    if m == 0:
        return
    ordered = sorted(secondary_indices, key=lambda idx: results[idx].p_value)
    running_max = 0.0
    for rank, idx in enumerate(ordered):
        adj = (m - rank) * results[idx].p_value
        running_max = max(running_max, adj)
        results[idx].p_holm = min(1.0, running_max)


def compute_time_curve(
    design: DesignData,
    cutoffs: Sequence[int] = TIME_CURVE_GRID_SECONDS,
) -> List[Tuple[int, float]]:
    """
    Verified success rate as a function of time limit t, computed from a single long-limit run
    (valid because no design reads maxSeconds). Averaged within buildings first.
    """
    by_bldg: Dict[str, List[RunObs]] = defaultdict(list)
    for r in design.runs:
        by_bldg[r.building_id].append(r)
    curve: List[Tuple[int, float]] = []
    for t in cutoffs:
        bldg_rates = [
            np.mean([1.0 if (r.verified_success and r.seconds <= t) else 0.0 for r in grp])
            for grp in by_bldg.values()
        ]
        curve.append((int(t), float(np.mean(bldg_rates)) if bldg_rates else 0.0))
    return curve


def summarize_belief_file(path: Path) -> Dict[str, Dict[str, float]]:
    """
    Aggregates BeliefScoring JSON traces by building first, then across buildings.
    Reports both log score (floored at 0.001) and midrank / normalized rank with equal prominence.
    """
    raw = json.loads(path.read_text(encoding="utf-8"))
    by_method_bldg: Dict[str, Dict[str, List[Tuple[float, float, float]]]] = defaultdict(lambda: defaultdict(list))
    for tr in raw.get("traces", []):
        bldg = tr.get("buildingId") or infer_building_id(tr["episode"])
        for sample in tr.get("samples", []):
            for method, sc in sample.get("scores", {}).items():
                by_method_bldg[method][bldg].append(
                    (float(sc["logScore"]), float(sc["rank"]), float(sc["normalizedRank"]))
                )
    out: Dict[str, Dict[str, float]] = {}
    for method, bmap in sorted(by_method_bldg.items()):
        b_log = [float(np.mean([x[0] for x in v])) for v in bmap.values() if v]
        b_rank = [float(np.mean([x[1] for x in v])) for v in bmap.values() if v]
        b_nrank = [float(np.mean([x[2] for x in v])) for v in bmap.values() if v]
        n_samples = sum(len(v) for v in bmap.values())
        out[method] = {
            "buildings": len(b_log),
            "samples": n_samples,
            "mean_log_score": float(np.mean(b_log)) if b_log else float("nan"),
            "mean_rank": float(np.mean(b_rank)) if b_rank else float("nan"),
            "mean_normalized_rank": float(np.mean(b_nrank)) if b_nrank else float("nan"),
        }
    return out


# ------------------------------------------------------------------ tables and figures


def write_table1(designs: Sequence[DesignData], out_dir: Path) -> None:
    rows = []
    for d in designs:
        s = summarize_runs(d.runs)
        rows.append(
            {
                "Design": d.label,
                "Commit": d.commit or "-",
                "Buildings": s["buildings"],
                "Runs": s["runs"],
                "Verified Success (%)": f"{s['verified_success'] * 100:.1f}",
                "Raw Success (%)": f"{s['raw_success'] * 100:.1f}",
                "Verified SPL": f"{s['verified_spl']:.3f}",
                "Wrong-Room (%)": f"{s['wrong_room_rate'] * 100:.1f}",
                "1m Verified (%)": f"{s['verified_success_1m'] * 100:.1f}" if s["verified_success_1m"] is not None else "-",
                "Time to Success (s)": f"{s['mean_seconds_verified']:.1f}" if s["mean_seconds_verified"] is not None else "-",
                "Calls/Trip": f"{s['mean_model_calls']:.1f}" if s["mean_model_calls"] is not None else "0.0",
                "Cost/Trip ($)": f"{s['mean_model_cost_usd']:.4f}" if s["mean_model_cost_usd"] is not None else "0.0000",
            }
        )
    _write_table(rows, out_dir / "table1_summary.csv", out_dir / "table1_summary.md", "Table 1: Summary across designs")


def write_comparisons(comparisons: Sequence[PairedResult], out_dir: Path) -> None:
    rows = []
    for c in comparisons:
        rows.append(
            {
                "Test": ("PRIMARY: " if c.is_primary else "") + c.name,
                "Metric": c.metric,
                "Buildings": c.n_buildings,
                "Pairs": c.n_pairs,
                "Baseline": f"{c.baseline_mean:.4f}",
                "Candidate": f"{c.candidate_mean:.4f}",
                "Delta": f"{c.delta:+.4f}",
                "95% CI": f"[{c.ci_low:+.4f}, {c.ci_high:+.4f}]",
                "p (boot)": f"{c.p_value:.4f}",
                "p (Holm)": "-" if c.is_primary else (f"{c.p_holm:.4f}" if c.p_holm is not None else "-"),
            }
        )
    _write_table(rows, out_dir / "comparisons.csv", out_dir / "comparisons.md", "Paired comparisons (stratified building bootstrap, 10,000 resamples)")


def plot_fig1_differences(comparisons: Sequence[PairedResult], out_dir: Path) -> None:
    if not comparisons:
        return
    fig, ax = plt.subplots(figsize=(7.2, max(2.8, 0.55 * len(comparisons) + 1.2)))
    y = np.arange(len(comparisons))
    deltas = [c.delta for c in comparisons]
    err_lo = [c.delta - c.ci_low for c in comparisons]
    err_hi = [c.ci_high - c.delta for c in comparisons]
    colors = ["#1b6ca8" if c.is_primary else "#4a5568" for c in comparisons]

    ax.axvline(0.0, color="#a0aec0", linestyle="--", linewidth=1.0)
    for i, c in enumerate(comparisons):
        ax.errorbar(
            c.delta,
            i,
            xerr=[[err_lo[i]], [err_hi[i]]],
            fmt="o",
            color=colors[i],
            capsize=4,
            markersize=6 if c.is_primary else 5,
            linewidth=1.8 if c.is_primary else 1.2,
        )
    ax.set_yticks(y)
    ax.set_yticklabels([("* " if c.is_primary else "") + c.name for c in comparisons], fontsize=9)
    ax.invert_yaxis()
    ax.set_xlabel("Paired difference (candidate minus baseline, 95% building bootstrap CI)")
    ax.set_title("Figure 1: Paired differences with 95% bootstrap intervals")
    ax.grid(axis="x", alpha=0.25)
    fig.tight_layout()
    fig.savefig(out_dir / "fig1_differences.png", dpi=220)
    fig.savefig(out_dir / "fig1_differences.pdf")
    plt.close(fig)


def plot_fig2_time_curve(designs: Sequence[DesignData], out_dir: Path) -> None:
    if not designs:
        return
    fig, ax = plt.subplots(figsize=(6.8, 4.2))
    for d in designs:
        curve = compute_time_curve(d)
        xs = [t for t, _ in curve]
        ys = [rate * 100.0 for _, rate in curve]
        ax.plot(xs, ys, marker="o", markersize=4, linewidth=1.8, label=d.label)
    ax.set_xlabel("Time limit (seconds)")
    ax.set_ylabel("Verified success (%)")
    ax.set_title("Figure 2: Verified success against time")
    ax.set_ylim(0, 100)
    ax.grid(alpha=0.25)
    ax.legend(frameon=False, fontsize=8.5)
    fig.tight_layout()
    fig.savefig(out_dir / "fig2_time_curve.png", dpi=220)
    fig.savefig(out_dir / "fig2_time_curve.pdf")
    plt.close(fig)


def plot_fig3_ceilings(ceilings: Sequence[PairedResult], out_dir: Path) -> None:
    if not ceilings:
        return
    fig, ax = plt.subplots(figsize=(6.6, 3.8))
    x = np.arange(len(ceilings))
    deltas = [c.delta * (100.0 if "success" in c.metric else 1.0) for c in ceilings]
    scale = [100.0 if "success" in c.metric else 1.0 for c in ceilings]
    err_lo = [(c.delta - c.ci_low) * s for c, s in zip(ceilings, scale)]
    err_hi = [(c.ci_high - c.delta) * s for c, s in zip(ceilings, scale)]
    ax.axhline(0.0, color="#a0aec0", linestyle="--", linewidth=1.0)
    ax.bar(x, deltas, yerr=[err_lo, err_hi], capsize=4, color="#2b6cb0", alpha=0.85)
    ax.set_xticks(x)
    ax.set_xticklabels([c.name for c in ceilings], rotation=18, ha="right", fontsize=8.5)
    ylabel = "Paired gain (percentage points)" if all("success" in c.metric for c in ceilings) else "Paired gain (verified SPL)"
    ax.set_ylabel(ylabel)
    ax.set_title("Figure 3: Ceilings (perfect reading, route, true beliefs)")
    ax.grid(axis="y", alpha=0.25)
    fig.tight_layout()
    fig.savefig(out_dir / "fig3_ceilings.png", dpi=220)
    fig.savefig(out_dir / "fig3_ceilings.pdf")
    plt.close(fig)


def write_appendix(
    designs: Sequence[DesignData],
    belief_files: Sequence[Path],
    read_sweep: Sequence[DesignData],
    real_floors: Sequence[DesignData],
    out_dir: Path,
) -> None:
    sections: List[str] = ["# Appendix Tables\n"]

    # A.1 Per-family breakdown
    fam_rows = []
    for d in designs:
        by_fam: Dict[str, List[RunObs]] = defaultdict(list)
        for r in d.runs:
            by_fam[r.family].append(r)
        for fam in sorted(by_fam.keys()):
            s = summarize_runs(by_fam[fam])
            fam_rows.append(
                {
                    "Design": d.label,
                    "Family": fam,
                    "Buildings": s["buildings"],
                    "Verified Success (%)": f"{s['verified_success'] * 100:.1f}",
                    "Verified SPL": f"{s['verified_spl']:.3f}",
                    "Wrong-Room (%)": f"{s['wrong_room_rate'] * 100:.1f}",
                }
            )
    if fam_rows:
        sections.append("## A.1 Per-Family Results\n\n" + _markdown_table(fam_rows))
        _write_csv(fam_rows, out_dir / "appendix_per_family.csv")

    # A.2 Known-rule vs unknown-rule split
    split_rows = []
    for d in designs:
        for known_flag, label in [(True, "Known scheme"), (False, "Unknown scheme")]:
            sub = [r for r in d.runs if r.rule_known is known_flag]
            if not sub:
                continue
            s = summarize_runs(sub)
            split_rows.append(
                {
                    "Design": d.label,
                    "Rule Split": label,
                    "Buildings": s["buildings"],
                    "Verified Success (%)": f"{s['verified_success'] * 100:.1f}",
                    "Verified SPL": f"{s['verified_spl']:.3f}",
                    "Wrong-Room (%)": f"{s['wrong_room_rate'] * 100:.1f}",
                }
            )
    if split_rows:
        sections.append("## A.2 Known vs. Unknown Numbering Rules\n\n" + _markdown_table(split_rows))
        _write_csv(split_rows, out_dir / "appendix_rule_split.csv")

    # A.3 Belief scoring
    belief_rows = []
    for bf in belief_files:
        agg = summarize_belief_file(bf)
        for method, stats in agg.items():
            belief_rows.append(
                {
                    "Set": bf.stem,
                    "Method": method,
                    "Buildings": stats["buildings"],
                    "Samples": stats["samples"],
                    "Mean Midrank (lower better)": f"{stats['mean_rank']:.2f}",
                    "Normalized Rank (0-1)": f"{stats['mean_normalized_rank']:.3f}",
                    "Mean Log Score (floor 0.001)": f"{stats['mean_log_score']:.3f}",
                }
            )
    if belief_rows:
        note = (
            "> Note: Follow the Signs' confidence grid was not designed as a calibrated probability "
            "distribution; midrank and normalized rank are therefore given equal prominence alongside log score.\n\n"
        )
        sections.append("## A.3 Direct Belief Scoring (Shared B1 Trajectories)\n\n" + note + _markdown_table(belief_rows))
        _write_csv(belief_rows, out_dir / "appendix_belief_scores.csv")

    # A.4 Reading-rate sensitivity sweep
    if read_sweep:
        sweep_rows = []
        for d in read_sweep:
            s = summarize_runs(d.runs)
            sweep_rows.append(
                {
                    "Condition": d.label,
                    "Buildings": s["buildings"],
                    "Verified Success (%)": f"{s['verified_success'] * 100:.1f}",
                    "Verified SPL": f"{s['verified_spl']:.3f}",
                    "Wrong-Room (%)": f"{s['wrong_room_rate'] * 100:.1f}",
                }
            )
        sections.append("## A.4 Plate-Reading Sensitivity Sweep\n\n" + _markdown_table(sweep_rows))
        _write_csv(sweep_rows, out_dir / "appendix_reading_sweep.csv")

    # A.5 Real floor plans
    if real_floors:
        real_rows = []
        for d in real_floors:
            s = summarize_runs(d.runs)
            real_rows.append(
                {
                    "Design": d.label,
                    "Buildings": s["buildings"],
                    "Runs": s["runs"],
                    "Verified Success (%)": f"{s['verified_success'] * 100:.1f}",
                    "Verified SPL": f"{s['verified_spl']:.3f}",
                    "Wrong-Room (%)": f"{s['wrong_room_rate'] * 100:.1f}",
                }
            )
        sections.append(
            "## A.5 Real Floor Plans (Exploratory)\n\n"
            "> Reported separately because the number of buildings is small; plates placed at door sides by convention.\n\n"
            + _markdown_table(real_rows)
        )
        _write_csv(real_rows, out_dir / "appendix_real_floors.csv")

    (out_dir / "appendix_tables.md").write_text("\n\n".join(sections) + "\n", encoding="utf-8")


def _markdown_table(rows: Sequence[Dict[str, Any]]) -> str:
    if not rows:
        return "_No data._"
    cols = list(rows[0].keys())
    header = "| " + " | ".join(cols) + " |"
    sep = "| " + " | ".join(["---"] * len(cols)) + " |"
    body = ["| " + " | ".join(str(r[c]) for c in cols) + " |" for r in rows]
    return "\n".join([header, sep] + body)


def _write_csv(rows: Sequence[Dict[str, Any]], path: Path) -> None:
    if not rows:
        return
    cols = list(rows[0].keys())
    with path.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        w.writerows(rows)


def _write_table(rows: Sequence[Dict[str, Any]], csv_path: Path, md_path: Path, title: str) -> None:
    _write_csv(rows, csv_path)
    md_path.write_text(f"# {title}\n\n" + _markdown_table(rows) + "\n", encoding="utf-8")


def run_from_manifest(manifest_path: Path, out_dir: Path) -> Dict[str, Any]:
    """
    Runs the complete paper analysis from a manifest JSON specifying:
      - designs: list of {label, path}
      - comparisons: list of {name, baseline, candidate, metric, primary?}
      - time_curve: list of {label, path} (long-limit runs)
      - ceilings: list of {name, baseline, candidate, metric}
      - belief_files: list of paths
      - read_sweep: list of {label, path}
      - real_floors: list of {label, path}
      - known_families / unknown_families: optional lists of family names
    """
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    base_dir = manifest_path.parent
    out_dir.mkdir(parents=True, exist_ok=True)

    known_fams = set(manifest["known_families"]) if "known_families" in manifest else None
    unknown_fams = set(manifest["unknown_families"]) if "unknown_families" in manifest else None

    def resolve(p: str) -> Path:
        cand = Path(p)
        return cand if cand.is_absolute() else (base_dir / cand)

    designs_by_label: Dict[str, DesignData] = {}
    designs_list: List[DesignData] = []
    for item in manifest.get("designs", []):
        d = load_result_file(resolve(item["path"]), label=item["label"], known_families=known_fams, unknown_families=unknown_fams)
        designs_by_label[d.label] = d
        designs_list.append(d)

    comparisons: List[PairedResult] = []
    for item in manifest.get("comparisons", []):
        comparisons.append(
            paired_stratified_bootstrap(
                baseline=designs_by_label[item["baseline"]],
                candidate=designs_by_label[item["candidate"]],
                metric=item.get("metric", "verified_spl"),
                name=item.get("name"),
                is_primary=bool(item.get("primary", False)),
            )
        )
    apply_holm_correction(comparisons)

    ceilings: List[PairedResult] = []
    for item in manifest.get("ceilings", []):
        ceilings.append(
            paired_stratified_bootstrap(
                baseline=designs_by_label[item["baseline"]],
                candidate=designs_by_label[item["candidate"]],
                metric=item.get("metric", "verified_success"),
                name=item.get("name"),
                is_primary=False,
            )
        )

    time_designs = [
        load_result_file(resolve(item["path"]), label=item["label"], known_families=known_fams, unknown_families=unknown_fams)
        for item in manifest.get("time_curve", [])
    ]
    if not time_designs:
        time_designs = designs_list

    read_sweep = [
        load_result_file(resolve(item["path"]), label=item["label"], known_families=known_fams, unknown_families=unknown_fams)
        for item in manifest.get("read_sweep", [])
    ]
    real_floors = [
        load_result_file(resolve(item["path"]), label=item["label"], known_families=known_fams, unknown_families=unknown_fams)
        for item in manifest.get("real_floors", [])
    ]
    belief_files = [resolve(p) for p in manifest.get("belief_files", [])]

    write_table1(designs_list, out_dir)
    write_comparisons(comparisons, out_dir)
    plot_fig1_differences(comparisons, out_dir)
    plot_fig2_time_curve(time_designs, out_dir)
    plot_fig3_ceilings(ceilings, out_dir)
    write_appendix(designs_list, belief_files, read_sweep, real_floors, out_dir)

    return {
        "designs": len(designs_list),
        "comparisons": len(comparisons),
        "ceilings": len(ceilings),
    }


def main(argv: Optional[Sequence[str]] = None) -> None:
    parser = argparse.ArgumentParser(description="ProjectX 2026 statistical analysis & figure generator.")
    parser.add_argument("--manifest", type=Path, help="Manifest JSON describing designs, comparisons, ceilings, and beliefs.")
    parser.add_argument("--compare", nargs=2, type=Path, metavar=("BASELINE", "CANDIDATE"), help="Quick paired comparison of two result JSON files.")
    parser.add_argument("--metric", default="verified_spl", help="Metric for --compare (default: verified_spl).")
    parser.add_argument("--out", type=Path, default=Path("projectx/results/out"), help="Output directory for tables and figures.")
    args = parser.parse_args(argv)

    if args.compare:
        b = load_result_file(args.compare[0])
        c = load_result_file(args.compare[1])
        res = paired_stratified_bootstrap(b, c, metric=args.metric, is_primary=True)
        print(
            f"{res.candidate} vs {res.baseline} [{res.metric}]: "
            f"baseline={res.baseline_mean:.4f}, candidate={res.candidate_mean:.4f}, "
            f"delta={res.delta:+.4f} (95% CI [{res.ci_low:+.4f}, {res.ci_high:+.4f}], "
            f"p={res.p_value:.4f}, buildings={res.n_buildings}, pairs={res.n_pairs})"
        )
        return

    if args.manifest:
        summary = run_from_manifest(args.manifest, args.out)
        print(f"Wrote tables and figures to {args.out}: {summary}")
        return

    parser.error("Specify either --manifest FILE or --compare BASELINE CANDIDATE")


if __name__ == "__main__":
    main()
