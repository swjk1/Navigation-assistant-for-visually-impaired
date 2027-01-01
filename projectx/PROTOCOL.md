# ProjectX 2026 Evaluation Protocol (DRAFT — awaiting Task 2 cost quote & Leon approval)

**Status:** Draft prepared 31 December 2026. Freeze target: **7 January 2027** (prior to `px-freeze` on 8 January and the single sealed run on 9–10 January).  
**Sealed test set commit (`px/sealed`, local to `D:\nav-eval`, unpushed):** `80049aa01384b3277e2fd9c81d3ec1ff12b1b73d` (`80049aa`)  
**Analysis script:** `projectx/analysis/analyze.py` (fixed bootstrap seed `20260107`, 10,000 resamples).

---

## 1. Comparisons (copied verbatim from `README.md` section 6)

- **Primary:** new method (`+addr`) against Follow the Signs (`+fts`), **single-floor sealed buildings**, **SPL with verified success**. SPL is shortest path / path walked, counted as 0 on failure.
- **Verified success:** the target's own plate was read correctly during the trip, and the robot announced arrival within 2 m of it on the right floor.
- **Test:** mean paired difference per building, 95% bootstrap interval over buildings, 10,000 resamples.
- **Secondary:** against B1 and ReasonNav-style; multi-floor against B4; real floor plans; ablations; ceilings.

All designs use the same robot and sensor rig (`robot-rig-chest-c1`), perception profile (unless modified by a ceiling or sweep), and tactical layer. No design may read ground truth or `maxSeconds` (confirmed in code: `maxSeconds` is read only by the simulator timeout loop).

---

## 2. Test Sets, Pairing, and Seed Count

- **Sealed single-floor (`px-sealed-sf`):** 120 buildings (2 trips each = 240 trips). Relabelled against the actual implemented scheme list in `TASK-1-method.md` section 1.3 (`ac9359c`): **20 known-scheme / 100 unknown-scheme** buildings (the final method covers fewer schemes than the initial brief proposed; buildings themselves were not altered after creation). Scheme labels will be rechecked once more at `px-freeze`.
- **Sealed multi-floor (`px-sealed-mf`):** 60 buildings (2 trips each = 120 trips), **30 known-scheme / 30 unknown-scheme** against `TASK-1-method.md` section 1.3 (`ac9359c`).
- **Real floor plans (optional, separate exploratory table):** pending Leon's decision after the KTH licence gap (see `STATUS-3.md`). If included, 10–20 floors chosen by a pre-written selection rule, 6 trips each; reported separately without pooled significance claims.
- **Independent building RNG streams:** on `px-sealed-*`, `Benchmark.runOne` mixes `episodeId` with the logical seed index so buildings do not share identical initial RNG streams (preventing the cross-building seed-1/seed-2 correlation observed on `px-dev` and `proc`), while every design compared receives the exact same RNG stream for each `(episode, seed)` pair.
- **Seed count (buildings preferred over seeds):** empirical paired variance on the corrected reference runs (`px-ref-proc-b1` vs. `px-ref-proc-b4` for SF; `px-ref-mf-b4` vs. `px-ref-mf-truth` for MF, post-`9ab2139`) paired with Task 2's approved `gpt-4.1-mini` model ($0.40/M input, $1.60/M output; **$30 hard cap**; corrected dry-run ~$2.43 per 120 SF trips x 1 seed; multi-floor `+rnav` omitted since it has no lift behavior):
  - **3 seeds (recommended — fits inside the $30 cap):** 720 SF / 360 MF runs per design; projected paired 95% CI half-width `±0.027` SPL (`±3.2` pp success) on SF, `±0.025` SPL (`±5.7` pp success) on MF vs. B4 (`±0.048` SPL / `±10.7` pp vs. B1). Estimated sealed SF LLM cost: **`~$14.57`** (`~$1.85` FTS + `~$12.71` ReasonNav; `~$19.43` total including two 1-seed SF tuning passes).
  - **2 seeds (cost fallback if live token usage exceeds dry run):** 480 SF / 240 MF runs; half-width `±0.033` SPL (`±3.8` pp) on SF, `±0.031` SPL (`±6.6` pp) on MF vs. B4. Estimated sealed SF LLM cost: `~$9.71`.
  - **1 seed (tight-budget floor):** 240 SF / 120 MF runs; half-width `±0.047` SPL (`±5.3` pp) on SF, `±0.044` SPL (`±8.7` pp) on MF vs. B4. Estimated sealed SF LLM cost: `~$4.86`.
  - Final seed count (`3`, unless live pilot tokens force `2` or `1`) locks here on 7 January; **every design compared uses the exact same buildings, trips, and seeds**.

---

## 3. Metrics and Diagnostics

- **Primary metric:** Verified SPL (`shortest / max(walked, shortest)` when `verifiedSuccess` is true, else `0`).
- **Additional trip metrics (Table 1 & Appendix):** verified success (2 m), raw (unverified) success (2 m), verified success within 1 m, wrong-room rate (`falseArrival`: arrived outside 2 m or on wrong floor), fall rate, mean time to verified success, model calls/trip, and USD/trip.
- **Success against time (Figure 2):** computed from arrival times in a single run under `+limit-900` (900 s cap) evaluated at cutoffs `30, 60, 90, 120, 180, 240, 300, 420, 540, 720, 900` s.
- **Plate-reading sensitivity (Appendix):** `+read-half` (7.5% OCR miss rate), default (15%), `+read-double` (30%).
- **Direct belief scoring (`ShadowPlanner`, Appendix):** B1 drives while every `GoalBeliefSource` observer (plus `uniform` and `RoomNumberModel` references) sees identical `PlannerContext` evidence. Beliefs are sampled on every plate reading and every 10 m walked, projected onto shared 5 m floor cells plus one `elsewhere` cell, and scored by **midrank** (normalized and raw) and **log score** (`ln(max(p, 0.001))`). Because Follow the Signs' confidence grid is not a calibrated probability distribution, midrank is given equal prominence alongside log score.

---

## 4. Statistical Procedure

1. Match runs strictly by `(episode, seed)`.
2. Average trips and seeds within each building (`buildingId`) for baseline and candidate, yielding one paired difference $d_b = \bar{y}_{\text{cand},b} - \bar{y}_{\text{base},b}$ per building.
3. Draw 10,000 bootstrap replicates by resampling buildings with replacement **within each building family** (preserving family counts) and computing the overall mean paired difference.
4. Report the 95% percentile bootstrap interval and two-sided bootstrap p-value.
5. **Primary test** (`+addr` vs. `+fts` on SF verified SPL): unadjusted two-sided $\alpha = 0.05$ (95% CI excluding 0).
6. **Secondary tests** (Q1 baselines vs. `+nohints`; SF `+addr` vs. B1, `+rnav`, and **`+fts+arrive`**—isolating what the joint belief adds when Follow the Signs receives the same arrival controller; MF `+addr` vs. plain **`+b4`** and fair B4 **`+recover+arrive+b4`**—isolating what the belief adds with matched arrival and navigation fixes; ablations `+addr-noarrive`, `+addr-nomoves`, `+addr-nolook`; ceilings `+perfect`, `oracle-rig-chest-c1`, `+truth`): report unadjusted 95% bootstrap CIs **and** Holm-Bonferroni step-down adjusted p-values across the pre-specified secondary family.

---

## 5. Pre-Registered Interpretation Rules (Written Before Any Sealed Result)

| Outcome | What the paper will claim |
|---|---|
| **Primary CI strictly > 0** (`+addr` > `+fts` on SF verified SPL) | Joint address/layout belief + arrival/moves beats Follow the Signs under matched sensors, perception, and verified success. |
| **Primary CI spans 0** | No evidence that `+addr` beats `+fts` on single-floor buildings under matched conditions; report effect size and interval bounds as a null/inconclusive result. |
| **Primary CI strictly < 0** | Follow the Signs outperforms `+addr` on single-floor buildings; report honestly and diagnose via ablations and belief scores. |
| **Gain only on known-scheme families; null/negative on unknown-scheme** | Gains depend on knowing the building's numbering template in advance and do not generalize to unfamiliar rules. |
| **Baselines (`+fts`, `+rnav`) fail to beat `+nohints` (Holm-adjusted)** | Published gains do not survive matched imperfect plate reading and realistic tactics (Q1). |
| **Perfect-reading ceiling > routing/belief ceilings on SF** | Plate reading remains the binding bottleneck on numbered single-floor buildings; planning/beliefs cannot close that gap alone (Q3). |

---

## 6. Failure Handling and Run Discipline

- **Single clean run:** sealed evaluation runs **once** after `px-freeze` from a clean checkout (`+dirty` commits are invalid for the paper).
- **No tuning or editing after unsealing:** no agent may tune parameters, modify prompts, drop buildings, or rename designs after viewing sealed results.
- **Crashes & model failures:** an uncaught crash or timeout counts as `verifiedSuccess = false`, `verifiedSpl = 0.0`. Unanswered or unparseable model calls fall back per design spec, are counted in `modelUsage.failures`, and are **never rerun** for a better outcome.
- **Archival:** raw JSON result files, belief traces, exact CLI commands, commit hashes, and manifest go into `projectx/results/` so `analyze.py` regenerates every table and figure deterministically.

---

## 7. Approval and Dated Deviations

- **Approved by Leon:** _pending_
- **Frozen date:** _target 7 January 2027_
- **Deviations after freeze:** _none_
