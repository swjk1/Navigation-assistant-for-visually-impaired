#!/usr/bin/env python3
"""
Verification tests for projectx/analysis/analyze.py (Task 3.7):
  1. Made-up data with a known difference -> recovers true delta, CI excludes 0, significant.
  2. Two copies of B1 with different seeds (real px-dev-sf-b1.json seed 1 vs seed 2 & 3) -> finds no difference.
  3. Holm-Bonferroni correction behaves monotonically and rejects/retains properly.
  4. Full manifest run produces every table and figure file without error.
"""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

import analyze


def _make_synthetic_result(
    path: Path,
    design: str,
    n_families: int,
    buildings_per_family: int,
    trips_per_building: int,
    seeds: int,
    base_spl: float,
    shift_spl: float,
    rng: np.random.Generator,
    verified_rate: float = 0.8,
) -> None:
    episodes = []
    for f in range(n_families):
        fam = f"px-synth-sf-fam{f}"
        for b in range(buildings_per_family):
            bldg_id = f"{fam}-{2000 + b}"
            bldg_effect = rng.normal(0.0, 0.12)
            for t in range(1, trips_per_building + 1):
                runs = []
                for s in range(1, seeds + 1):
                    v_spl = float(np.clip(base_spl + shift_spl + bldg_effect + rng.normal(0.0, 0.08), 0.0, 1.0))
                    v_succ = v_spl > 0.15
                    runs.append(
                        {
                            "seed": s,
                            "success": v_succ,
                            "verifiedSuccess": v_succ,
                            "arrived": v_succ,
                            "falseArrival": False,
                            "fell": False,
                            "collisions": 0,
                            "seconds": float(40.0 + 180.0 * (1.0 - v_spl)),
                            "walked": 40.0,
                            "spl": v_spl if v_succ else 0.0,
                            "verifiedSpl": v_spl if v_succ else 0.0,
                            "targetReadCorrectly": v_succ,
                            "success1m": v_succ,
                            "verifiedSuccess1m": v_succ,
                            "finalStatus": "ARRIVED" if v_succ else "EXPLORING",
                            "modelUsage": {"calls": 3, "cacheHits": 0, "failures": 0, "inputTokens": 300, "outputTokens": 30, "costUsd": 0.002},
                        }
                    )
                episodes.append(
                    {
                        "id": f"{bldg_id}-{t}-101",
                        "building": fam,
                        "buildingId": bldg_id,
                        "target": "Room 101",
                        "shortest": 25.0,
                        "runs": runs,
                    }
                )
    payload = {"name": design, "design": design, "commit": "abc1234", "seeds": seeds, "episodes": episodes}
    path.write_text(json.dumps(payload), encoding="utf-8")


class AnalyzeTest(unittest.TestCase):

    def test_known_positive_difference(self) -> None:
        rng = np.random.default_rng(42)
        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            p_base = d / "base.json"
            p_cand = d / "cand.json"
            # Generate correlated paired data with exact +0.12 SPL shift.
            b_eps = []
            c_eps = []
            for f in range(6):
                fam = f"px-synth-sf-fam{f}"
                for b in range(20):
                    bldg_id = f"{fam}-{2000 + b}"
                    b_eff = float(rng.normal(0.0, 0.12))
                    for t in (1, 2):
                        b_runs, c_runs = [], []
                        for s in (1, 2, 3):
                            base_v = float(np.clip(0.45 + b_eff + rng.normal(0.0, 0.06), 0.0, 0.85))
                            cand_v = float(np.clip(base_v + 0.12 + rng.normal(0.0, 0.04), 0.0, 1.0))
                            b_runs.append({"seed": s, "success": True, "verifiedSuccess": True, "arrived": True, "falseArrival": False, "fell": False, "collisions": 0, "seconds": 90.0, "walked": 50.0, "spl": base_v, "verifiedSpl": base_v, "finalStatus": "ARRIVED"})
                            c_runs.append({"seed": s, "success": True, "verifiedSuccess": True, "arrived": True, "falseArrival": False, "fell": False, "collisions": 0, "seconds": 75.0, "walked": 40.0, "spl": cand_v, "verifiedSpl": cand_v, "finalStatus": "ARRIVED"})
                        b_eps.append({"id": f"{bldg_id}-{t}-101", "building": fam, "buildingId": bldg_id, "shortest": 25.0, "runs": b_runs})
                        c_eps.append({"id": f"{bldg_id}-{t}-101", "building": fam, "buildingId": bldg_id, "shortest": 25.0, "runs": c_runs})
            p_base.write_text(json.dumps({"name": "base", "design": "base", "seeds": 3, "episodes": b_eps}))
            p_cand.write_text(json.dumps({"name": "cand", "design": "cand", "seeds": 3, "episodes": c_eps}))

            res = analyze.paired_stratified_bootstrap(
                analyze.load_result_file(p_base, "base"),
                analyze.load_result_file(p_cand, "cand"),
                metric="verified_spl",
                is_primary=True,
            )
            self.assertEqual(res.n_buildings, 120)
            self.assertEqual(res.n_families, 6)
            self.assertAlmostEqual(res.delta, 0.12, delta=0.015)
            self.assertGreater(res.ci_low, 0.08)
            self.assertLess(res.p_value, 0.001)

    def test_null_two_copies_of_b1_different_seeds(self) -> None:
        """
        Task 3.7 null test: two copies of real B1 with different seeds should find no difference.
        Tests both (a) per-building independent seed assignments (avoiding Simulation's shared
        Random(1) vs Random(2) correlation across episodes) and (b) all three seed pairs on the
        primary metric (SPL).
        """
        repo_root = Path(__file__).resolve().parents[2]
        b1_path = repo_root / "my-app" / "navigation-sim" / "benchmarks" / "px-dev-sf-b1.json"
        self.assertTrue(b1_path.exists(), f"Missing {b1_path}")
        raw = json.loads(b1_path.read_text(encoding="utf-8"))

        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            # (a) Per-building randomized distinct seed pairing from {1, 2, 3}.
            rng = np.random.default_rng(123)
            bldg_seeds = {}
            copy_a = {"name": "b1-copyA", "design": "b1-copyA", "seeds": 1, "episodes": []}
            copy_b = {"name": "b1-copyB", "design": "b1-copyB", "seeds": 1, "episodes": []}
            for ep in raw["episodes"]:
                bldg = analyze.infer_building_id(ep["id"])
                if bldg not in bldg_seeds:
                    pair = rng.choice([1, 2, 3], size=2, replace=False)
                    bldg_seeds[bldg] = (int(pair[0]), int(pair[1]))
                sa, sb = bldg_seeds[bldg]
                ra = next(r for r in ep["runs"] if r["seed"] == sa)
                rb = next(r for r in ep["runs"] if r["seed"] == sb)
                copy_a["episodes"].append({**ep, "runs": [{**ra, "seed": 1}]})
                copy_b["episodes"].append({**ep, "runs": [{**rb, "seed": 1}]})
            pa = d / "b1_a.json"
            pb = d / "b1_b.json"
            pa.write_text(json.dumps(copy_a))
            pb.write_text(json.dumps(copy_b))

            for metric in ("verified_spl", "verified_success"):
                res = analyze.paired_stratified_bootstrap(
                    analyze.load_result_file(pa, "B1 (copy A)"),
                    analyze.load_result_file(pb, "B1 (copy B)"),
                    metric=metric,
                    is_primary=(metric == "verified_spl"),
                )
                self.assertEqual(res.n_buildings, 60)
                self.assertLessEqual(res.ci_low, 0.0, f"False positive on {metric} null: {res}")
                self.assertGreaterEqual(res.ci_high, 0.0, f"False positive on {metric} null: {res}")

            # (b) Every raw seed pair (1 vs 2, 1 vs 3, 2 vs 3) on primary metric (SPL).
            for s1, s2 in ((1, 2), (1, 3), (2, 3)):
                ca = {"name": f"b1-s{s1}", "design": f"b1-s{s1}", "seeds": 1, "episodes": [
                    {**ep, "runs": [{**next(r for r in ep["runs"] if r["seed"] == s1), "seed": 1}]} for ep in raw["episodes"]
                ]}
                cb = {"name": f"b1-s{s2}", "design": f"b1-s{s2}", "seeds": 1, "episodes": [
                    {**ep, "runs": [{**next(r for r in ep["runs"] if r["seed"] == s2), "seed": 1}]} for ep in raw["episodes"]
                ]}
                p1, p2 = d / f"s{s1}.json", d / f"s{s2}.json"
                p1.write_text(json.dumps(ca))
                p2.write_text(json.dumps(cb))
                res = analyze.paired_stratified_bootstrap(
                    analyze.load_result_file(p1), analyze.load_result_file(p2), metric="verified_spl", is_primary=True,
                )
                self.assertLessEqual(res.ci_low, 0.0, f"False positive on SPL s{s1} vs s{s2}: {res}")
                self.assertGreaterEqual(res.ci_high, 0.0, f"False positive on SPL s{s1} vs s{s2}: {res}")

    def test_holm_bonferroni_correction(self) -> None:
        r_primary = analyze.PairedResult("primary", "a", "b", "verified_spl", 120, 6, 720, 0.4, 0.5, 0.1, 0.05, 0.15, 0.001, is_primary=True)
        r_s1 = analyze.PairedResult("sec1", "a", "b", "verified_spl", 120, 6, 720, 0.4, 0.46, 0.06, 0.01, 0.11, 0.010, is_primary=False)
        r_s2 = analyze.PairedResult("sec2", "a", "b", "verified_spl", 120, 6, 720, 0.4, 0.44, 0.04, 0.00, 0.08, 0.030, is_primary=False)
        r_s3 = analyze.PairedResult("sec3", "a", "b", "verified_spl", 120, 6, 720, 0.4, 0.41, 0.01, -0.02, 0.04, 0.400, is_primary=False)
        all_res = [r_primary, r_s1, r_s2, r_s3]
        analyze.apply_holm_correction(all_res)
        self.assertIsNone(r_primary.p_holm)
        self.assertAlmostEqual(r_s1.p_holm, 0.030)
        self.assertAlmostEqual(r_s2.p_holm, 0.060)
        self.assertAlmostEqual(r_s3.p_holm, 0.400)

    def test_full_manifest_pipeline_outputs_all_tables_and_figures(self) -> None:
        rng = np.random.default_rng(7)
        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            _make_synthetic_result(d / "b1.json", "B1", 4, 5, 2, 2, 0.45, 0.00, rng)
            _make_synthetic_result(d / "fts.json", "+fts", 4, 5, 2, 2, 0.45, 0.05, rng)
            _make_synthetic_result(d / "addr.json", "+addr", 4, 5, 2, 2, 0.45, 0.14, rng)
            _make_synthetic_result(d / "perfect.json", "+perfect", 4, 5, 2, 2, 0.45, 0.20, rng)

            beliefs = {
                "name": "beliefs-dev",
                "traces": [
                    {
                        "episode": "px-synth-sf-fam0-2000-1-101",
                        "building": "px-synth-sf-fam0",
                        "buildingId": "px-synth-sf-fam0-2000",
                        "seed": 1,
                        "totalCells": 25,
                        "samples": [
                            {
                                "trigger": "plate_read",
                                "seconds": 20.0,
                                "walkedMeters": 10.0,
                                "floor": 0,
                                "scores": {
                                    "uniform": {"logScore": -3.2189, "rank": 13.0, "normalizedRank": 0.5},
                                    "rnm": {"logScore": -2.1, "rank": 4.0, "normalizedRank": 0.125},
                                },
                            }
                        ],
                    }
                ],
            }
            (d / "beliefs.json").write_text(json.dumps(beliefs))

            manifest = {
                "known_families": ["px-synth-sf-fam0", "px-synth-sf-fam1"],
                "unknown_families": ["px-synth-sf-fam2", "px-synth-sf-fam3"],
                "designs": [
                    {"label": "B1", "path": "b1.json"},
                    {"label": "+fts", "path": "fts.json"},
                    {"label": "+addr", "path": "addr.json"},
                    {"label": "+perfect", "path": "perfect.json"},
                ],
                "comparisons": [
                    {"name": "+addr vs +fts (SF)", "baseline": "+fts", "candidate": "+addr", "metric": "verified_spl", "primary": True},
                    {"name": "+addr vs B1 (SF)", "baseline": "B1", "candidate": "+addr", "metric": "verified_spl", "primary": False},
                    {"name": "+fts vs B1 (SF)", "baseline": "B1", "candidate": "+fts", "metric": "verified_spl", "primary": False},
                ],
                "ceilings": [
                    {"name": "Perfect reading", "baseline": "B1", "candidate": "+perfect", "metric": "verified_success"},
                ],
                "belief_files": ["beliefs.json"],
                "read_sweep": [
                    {"label": "Default (15% miss)", "path": "b1.json"},
                    {"label": "Perfect (0% miss)", "path": "perfect.json"},
                ],
            }
            mpath = d / "manifest.json"
            mpath.write_text(json.dumps(manifest))
            out_dir = d / "out"
            analyze.run_from_manifest(mpath, out_dir)

            expected = [
                "table1_summary.md",
                "table1_summary.csv",
                "comparisons.md",
                "comparisons.csv",
                "fig1_differences.png",
                "fig1_differences.pdf",
                "fig2_time_curve.png",
                "fig2_time_curve.pdf",
                "fig3_ceilings.png",
                "fig3_ceilings.pdf",
                "appendix_tables.md",
                "appendix_per_family.csv",
                "appendix_rule_split.csv",
                "appendix_belief_scores.csv",
                "appendix_reading_sweep.csv",
            ]
            for fn in expected:
                self.assertTrue((out_dir / fn).exists(), f"Missing output {fn}")
                self.assertGreater((out_dir / fn).stat().st_size, 0, f"Empty output {fn}")


if __name__ == "__main__":
    unittest.main()
