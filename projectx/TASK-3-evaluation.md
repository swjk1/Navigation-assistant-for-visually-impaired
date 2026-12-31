# Task 3: evaluation, test buildings and statistics

**Owner:** Agent 3. **Folder:** `D:\nav-eval`. **Branches:** `px/eval`, and `px/sealed`
for test buildings. Read `README.md` first.

**Goal:** a protocol that can show an improvement if there is one and cannot manufacture one if there is not.
**You may edit:** `SIM/bench/Benchmark.kt`, `SIM/bench/PxEpisodes.kt`, `SIM/bench/designs/EvalModifiers.kt`,
`SIM/world/**`, `projectx/analysis/**`, plus tests. Do not edit any planner.

**You are the referee.** Do not help tune a method. Do not tell Tasks 1 and 2 what is in the sealed set.

## 3.1 Metrics

- [ ] **Verified success** in `RunRecord` and the result files: the target's own plate was read correctly at
      least once during the trip, **and** arrival was announced within `SUCCESS_RADIUS` (2 m) of it on the
      right floor. `PerceptionModel.onCapture` reports every sighting with its `sign`, `fate` and `misread`.
      Keep the old `success` field unchanged beside it.
- [ ] SPL using verified success. Also report wrong-room rate, time, and success within 1 m.
- [ ] Success against time: run once with a long limit and compute the curve from arrival times. First confirm
      that no design reads the limit. Today's limit is `120 s + 6 s per metre`, at most 540 s, and is arbitrary.
- [ ] Model calls and dollars per trip.

## 3.2 Belief scoring

Trip success is noisy. Scoring beliefs directly can show a difference with far fewer trips.

- [ ] `ShadowPlanner`: B1 drives, while each `GoalBeliefSource` watches the same trip. Every method then sees
      identical evidence. Check that B1's runs are unchanged by it.
- [ ] Sample when a plate is read and every 10 m walked.
- [ ] Spread each belief over the same 5 m cells per floor, plus one "elsewhere" cell. Report the log score of the
      cell holding the true door (floor probabilities at 0.001) and that cell's rank.
- [ ] Follow the Signs' confidence was never meant as a probability. Give rank equal prominence and say so.
- [ ] Reference points: uniform belief, and `RoomNumberModel`'s estimate.

## 3.3 Sealed buildings

**The problem:** the existing test buildings come from the same kinds of rule the methods assume, and all
existing held-out families have been looked at during development. They can no longer serve as a test.

- [ ] On `px/sealed`, write new generators: 120 single-floor and 60 multi-floor buildings, 2 trips each.
- [ ] Base numbering rules on **documented real buildings**, not on this repo or your own imagination. Record a
      source for each. Vary layout as well: loops, dead ends, unequal wings, missing plates.
- [ ] Mark each family "rule known to the new method" or "not", using the scheme list in
      `TASK-1-method.md` section 1.3. Aim for half of each. Recheck the labels against the frozen code.
- [ ] Pass `PlatesOnWallsTest`: add your buildings to it. It exists because the old generator hung plates in mid-air.
- [ ] Check every trip is solvable: `Benchmark.prepare` fails if there is no route. Run B1 on 5 trips only, to
      catch crashes, and look at no other design.
- [ ] Keep `px/sealed` in `D:\nav-eval` only. **Do not push it**, because everyone can read `D:\nav`. Write its commit
      hash into the protocol, and do not merge it until `px-freeze` exists.

## 3.4 Real floor plans

- [ ] **First hour:** open the KTH campus set (https://www.csc.kth.se/~aydemir/floorplans.html, direct download,
      XML; cite Aydemir et al., IROS 2012). Check three things we could **not** confirm: real room numbers, door
      positions, and terms of use. The page states no licence.
- [ ] If any is missing, tell Leon the same day. Next options: Waterloo plans he can legitimately get, or drop this.
- [ ] Do not use MIT plans without written permission.
- [ ] If usable, choose 10-20 floors **by a rule written down in advance**, convert them to `SceneBuilder`, and
      run 6 trips each. Plates on every door at the usual side are an assumption: state it.
- [ ] Report as a separate table. Too few buildings for a firm conclusion.

## 3.5 Sensitivity to plate reading

- [ ] Modifiers `+read-half` and `+read-double`, scaling the miss rate (now 15%) by 0.5 and 2.
- [ ] A small set of real corridor photos would help if the team can take them. Avoid recognisable people.

## 3.6 Frozen protocol (7 January)

`projectx/PROTOCOL.md`, two pages at most:

- [ ] The primary comparison and secondary list from `README.md` section 6, word for word.
- [ ] Buildings, trips and seeds, the same for every design compared. Work out seeds from `px-dev` variance and
      Task 2's cost quote. Prefer buildings over seeds.
- [ ] Analysis: average trips and seeds within a building, take the paired difference, bootstrap buildings within
      family, 10,000 resamples, 95% interval. Holm correction for the secondary tests.
- [ ] What each possible result will let us say, written **before** any result exists.
- [ ] Failure handling: crashes and unanswered model calls count as failures. Never rerun a trip for a better result.
- [ ] Leon approves it. Later changes go in a dated "deviations" section.

## 3.7 Analysis and the final run

- [ ] `projectx/analysis/analyze.py`: result files in, every table and figure out, one command. Test it on made-up
      data with a known difference, and on two copies of B1 with different seeds, where it should find none.
- [ ] Full rehearsal on `px-dev` on 8 January.
- [ ] After `px-freeze`: merge `px/sealed`, commit, and run every design **once** from a clean checkout.
      About 0.8 s per run on two threads, before any model calls.
- [ ] Save raw results, the commit and the commands under `projectx/results/`.

**Outputs for the paper**

| Item | Shows |
|---|---|
| Table 1 | Every design: verified success, SPL, wrong-room rate, cost |
| Figure 1 | Differences from B1 and Follow the Signs, with intervals |
| Figure 2 | Success against time |
| Figure 3 | Ceilings: what perfect reading, route and beliefs would add |
| Appendix | Per family, known against unknown rules, belief scores, reading-rate sweep, real floors |

- [ ] On 12-13 January, regenerate everything from raw files and check each number in the draft.

## Hand over

`PROTOCOL.md` by 7 January; results, tables and figures by 11 January; `STATUS-3.md` with anything that
would make a careful reader doubt the numbers.
