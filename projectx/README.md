# ProjectX 2026 paper: shared brief

Read this first, then your own task file. Leon approved the plan on 31 December; section 9 lists what is
still open.

| File | Owner | Size | Scope |
|---|---|---|---|
| `TASK-1-method.md` | Claude (this chat) | largest | Shared scaffold, the new method, ablations, integration, paper assembly |
| `TASK-2-baselines.md` | Agent 2 | medium | Fair reimplementations of Follow the Signs and ReasonNav |
| `TASK-3-evaluation.md` | Agent 3 | medium | Metrics, sealed test buildings, real floor plans, statistics, the final run |

Task 3 is separate from Task 1 on purpose: whoever builds the method must not see the test buildings.

## 1. What is being submitted

ProjectX is UofT AI's undergraduate research competition. Rules below were read on 31 Dec 2026 from the
participant guidelines linked at https://www.uoftai.ca/projectx.

- **Deadline: Friday 15 January 2027, 11:59 PM ET.** Research Stream.
- **Submit once per team** at https://forms.gle/NhFk7hrjMtgkwfVM7 (confirmed by the organisers' announcement;
  ignore the other form linked on the website). Uploading needs a Google sign-in.
- **Length:** 4-10 pages, excluding references and appendix.
- **Format:** 12 pt Times New Roman, double spaced, 1 inch margins, first lines indented, page numbers, APA 7.
- **Sections:** Abstract, Introduction, Related Work, Methodology, Results/Discussion, Conclusion, References.
- **Two PDFs:** the paper, and an advisor note with name, email and signature. The advisor must be above PhD
  level (faculty or a senior expert). Graduate students cannot sign. The form has a template for the note.
- **Rubric:** originality 25%, rigour 20%, theme 20% (all or nothing), clarity 20%, judge's choice 15%.
- **Theme:** "What is Progress?" The paper has to engage with it.
- **Office hours:** Thursday 7 January, 10-11 AM ET.

Ten double-spaced pages is roughly 2,500 words, less with figures. Protocol, prompts and full tables go in
the appendix.

## 2. The paper

**Working title:** What counts as progress in first-visit indoor navigation?

**Task studied:** a robot enters an unknown building with no map and must find a named room from door plates
and signs.

**Argument:** published gains on this task come from different buildings, sensors, success rules and model
budgets, so they cannot be compared. We put earlier methods and a new one under one protocol and ask which
gains survive.

| Question | Evidence | Task |
|---|---|---|
| Q1. Do published gains hold under matched conditions? | Two reimplemented methods against plain exploration | 2, 3 |
| Q2. Does a joint belief over numbering and layout do better? | New method against the best earlier method, plus ablations | 1, 3 |
| Q3. What limits progress now: beliefs, or reading the plate? | Ceilings with perfect reading, perfect route, true beliefs | 1, 3 |

This paper stands whichever way the results fall. **No agent may tune, drop or rename anything after seeing
sealed test results.** A null result is reported as a null result.

## 3. The repo

`D:\nav` (GitHub `swjk1/Navigation-assistant-for-visually-impaired`). Work starts from branch `px/main`, which is
`planner-v2` at `f34a602` plus the scaffold. Neither is on GitHub.

All paths below are under `my-app/`. Kotlin packages abbreviate to:

- `CORE` = `navigation-core/src/main/kotlin/com/navassist/navcore`
- `SIM` = `navigation-sim/src/main/kotlin/com/navassist/sim`

| Where | What |
|---|---|
| `CORE/NavigationEngine.kt` (1,677 lines) | Main loop. Holds `longTermPlanner` and `submitSubgoal` |
| `CORE/NavigationConfig.kt` | Every tunable, each with its reason |
| `CORE/strategy/LongTermPlanner.kt` | Planner interface: `decide(PlannerContext): StrategicSubgoal?` |
| `CORE/strategy/HypothesisPlanner.kt` | `Candidate`, `CandidateScorer`, `CandidatePlanner`, and B4 |
| `CORE/strategy/Subgoal.kt` | The 12 skills a planner may ask for |
| `CORE/belief/HypothesisStore.kt` | Hypotheses about numbering, floors and the lift |
| `CORE/world/WorldStateSnapshot.kt` | What a planner may see. Never ground truth |
| `CORE/semantic/{RoomNumberModel,SemanticHintStore}.kt` | Numbering fit; sightings and "glimpses" (plates read without a position) |
| `SIM/bench/Benchmark.kt` | Episodes, `select`, `runOne`, `RunRecord`, result files |
| `SIM/bench/BenchmarkCli.kt` | `Designs`: named designs and `+modifiers` |
| `SIM/advice/` | Model clients, the current Follow the Signs stand-in, prompts |
| `SIM/world/{ProceduralFloor,MultiFloorBuilding}.kt` | Generated buildings |
| `SIM/perception/PerceptionModel.kt` | Simulated plate reading: 85% read rate, 8% misread |
| `docs/RELATED_WORK.md`, `docs/LAYERED_NAVIGATION_DESIGN.md` | Literature notes; design and results to date |
| `../TECHNICAL.md` section 9 | Earlier results |

`ARCHITECTURE.md` is out of date. Do not rely on it.

### Designs

Everything in the paper uses the robot with a chest camera and 2D LiDAR: `robot-rig-chest-c1`.

| Name | Meaning |
|---|---|
| B1: `robot-rig-chest-c1` | Exploration with number hints, no long-term planner |
| B4: `...+b4` | B1 plus hypotheses and one-step information gain |
| `...+perfect`, `...+truth`, `oracle-rig-chest-c1` | Ceilings: perfect reading, true beliefs, true route |
| `...+addr` | The new method (Task 1). Includes `+arrive`, the arrival controller |
| `...+recover+arrive+b4` | B4 with the same arrival step and navigation fixes: the fair multi-floor baseline |
| `...+nohints` | Plain exploration, no use of numbers (Task 2) |
| `...+fts`, `...+rnav` | Follow the Signs and ReasonNav-style (Task 2) |

### Numbers to know (3 seeds)

**Results on generated buildings from before 31 December are void.** Until commit `9ab2139`, the first two room
plates of every side wing hung in mid-air, where nothing could range them. School and mall were not affected.
The `px-ref-*` and `px-dev-*` files replace `fin-proc-*`, `fin-mf-*` and `ph1-*`. The fork data
(`datasets/fork-tune-v1.jsonl`), and so `+p`, came from the old buildings too.

| Generated buildings | Success | SPL | Change in success | Change in SPL |
|---|---|---|---|---|
| One floor (`proc`): B1 | 92.3% | 0.517 | | |
| B4 against B1 | 88.0% | 0.502 | -4.3 (-9.0 to +0.6) | -0.015 (-0.053 to +0.020) |
| Perfect reading against B1 | 96.9% | 0.617 | +4.6 (+1.9 to +7.7) | +0.100 (+0.066 to +0.132) |
| Perfect route against B1 | 91.4% | 0.536 | -0.9 (-4.0 to +2.5) | +0.020 (-0.016 to +0.054) |
| Multi-floor (`mf`): B1 | 23.1% | 0.118 | | |
| B4 against B1 | 52.8% | 0.236 | +29.6 (+7.4 to +51.9) | +0.118 (+0.023 to +0.216) |
| B4 with true beliefs, against B4 | 67.6% | 0.305 | +14.8 (+4.6 to +25.9) | +0.069 (+0.030 to +0.112) |

Brackets are 95% intervals from resampling buildings: 36 single-floor, 12 multi-floor.
On the development trips, B1 scores 87.8% and 0.468 on `px-dev-sf`, and 26.4% and 0.108 on `px-dev-mf`.

| Drawn buildings | B1 | Perfect reading | Perfect route |
|---|---|---|---|
| Mall | 37.8% | 33.3% (not significant) | 80.0% (+42.2, +24 to +58) |
| School | 77.8% | 79.2% (not significant) | 81.9% (not significant) |

So single floors are limited by **reading the plate**, mostly in walking distance and not in success; malls by
**route choice**; multi-floor buildings partly by **beliefs**. With B1 near 90% on single floors, success has little
room to improve there. That is one more reason SPL is the primary measure.

### Running it

JDK 21, from `my-app/navigation-sim` (`gradlew.bat` on Windows):

```
gradlew test
gradlew run --args="--benchmark --name NAME --design DESIGN --seeds 3 --filter FILTER"
gradlew run --args="--compare benchmarks/a.json benchmarks/b.json"
```

Filters: none = school, mall and simple scenes; `heldout`; `proc`; `mf`; `px-dev-sf` (120 trips) and `px-dev-mf`
(48 trips) for development. Results go to `benchmarks/NAME.json`. To list trips, put the filter first:
`--filter px-dev --episodes`.
Core tests: `gradlew test` in `my-app/navigation-core`.

Leon's PC is short of memory. Set `BENCH_THREADS=3`, cap the heap at 2 GB, and **run one benchmark at a time
across all agents**. Task 1 runs its benchmarks in its own cloud workspace.

## 4. Rules for every agent

1. **Own copy, own branch, own files.** See "Where each agent works" below. Edit only the files your task lists.
2. **Commit on your own branch only.** `git push origin px/<yours>` goes to Leon's `D:\nav`, not to GitHub. Never
   add a GitHub remote, touch `main` or `planner-v2`, or rewrite history unless Leon asks.
3. **No paid model calls without Leon's approval of a quoted cost.** Use `NAV_LLM_DRY_RUN=1` first. Live calls
   need `NAV_LLM_ALLOW=1` and `LLM_BUDGET_USD`. Never print or commit a key.
4. **No ground truth in a design.** A planner may read `PlannerContext` only. `Adviser.advise` also receives the
   `Simulation`, which contains the true building: do not use that interface for baselines.
5. **Off by default.** With new flags off, existing results must be unchanged, run for run. Check that B1 on
   `proc` at 3 seeds still matches `benchmarks/px-ref-proc-b1.json` (324 runs).
6. **Unit tests** for every new rule. CI runs both Kotlin test suites.
7. **Report honestly.** Give the commit, command, run count, and a confidence interval over buildings. Say what
   you did not check. Result files from uncommitted code (`+dirty`) cannot be used in the paper.
8. Git stores LF line endings and Windows shows CRLF. Leave `core.autocrlf` on, or diffs become unreadable.
9. Keep `D:\nav\projectx\STATUS-<task number>.md` up to date: done, blocked, next. Write only your own. Read the
   others at the start of every session. Git ignores these files, so there is one live copy and no merging.

### Where each agent works

| Agent | Folder | Branch |
|---|---|---|
| Task 1 | Its own cloud workspace | `px/method` |
| Task 2 | `D:\nav-baselines` | `px/baselines` |
| Task 3 | `D:\nav-eval` | `px/eval`, and `px/sealed` |

Leon makes the two copies once:

```
git clone --branch px/main D:\nav D:\nav-baselines
git clone --branch px/main D:\nav D:\nav-eval
```

Then each agent runs `git switch -c px/<yours>`. To pick up a change to the shared code: `git pull origin px/main`.
Work in your own copy only. In `D:\nav` itself, write nothing except your status file.

**Agents cannot see each other's updates by themselves.** Leon prompts each one: "read the status files and
continue". There are three points where work has to line up: scaffold (done), code freeze on 8 January, and the
sealed run on 9-10 January.

## 5. Shared contracts

These are on `px/main`. Changing one needs all three owners to agree.

**Goal belief**, `CORE/strategy/GoalBelief.kt`. Lets one script score every method's belief.
`GoalBelief.normalised(...)` builds one from raw weights:

```kotlin
/** Where a planner believes the destination is. Weights and [elsewhere] sum to 1. */
data class GoalBelief(val places: List<WeightedPlace>, val elsewhere: Float)

/** [floor] is the label as read by the agent, or null for the current floor. Engine frame. */
data class WeightedPlace(val position: Vec2, val floor: String?, val weight: Float)

interface GoalBeliefSource {
    fun goalBelief(context: PlannerContext): GoalBelief?
}
```

A planner that has a belief implements both `LongTermPlanner` and `GoalBeliefSource`. `goalBelief` must not
change the planner's state or use shared randomness.

**Design registration.** `Designs.modifiers` in `BenchmarkCli.kt` merges three maps, so nobody else edits that file.
A name registered twice is an error. `Designs.withPlanner(settings) { planner }` adds a planner with the settings
B4 has: unread signs reported, and arrival only once the plate is read at the door.

| File in `SIM/bench/designs/` | Owner |
|---|---|
| `MethodDesigns.kt` | Task 1 |
| `BaselineDesigns.kt` | Task 2 |
| `EvalModifiers.kt` | Task 3 |

**Episode sets.** Any filter starting with `px` goes to `SIM/bench/PxEpisodes.kt`, owned by Task 3.
It holds `px-dev`: 60 single-floor and 24 multi-floor buildings, 2 trips each, from the existing families on
seeds nobody has used. Tasks 1 and 2 tune on `px-dev` only. B1's results on it are in
`benchmarks/px-dev-sf-b1.json` and `px-dev-mf-b1.json`.

**File ownership**

| Owner | Files |
|---|---|
| Task 1 | `CORE/**`, `SIM/bench/BenchmarkCli.kt`, `MethodDesigns.kt` |
| Task 2 | `SIM/advice/baselines/**` (new), `BaselineDesigns.kt` |
| Task 3 | `SIM/bench/Benchmark.kt`, `PxEpisodes.kt`, `EvalModifiers.kt`, `SIM/world/**`, `projectx/analysis/**` |

Need a change in someone else's file? Write the request in your status file.

## 6. Main comparison

Fixed here so it cannot drift. Task 3 turns it into the frozen protocol.

- **Primary:** new method (`+addr`) against Follow the Signs (`+fts`), **single-floor sealed buildings**,
  **SPL with verified success**. SPL is shortest path / path walked, counted as 0 on failure.
- **Verified success:** the target's own plate was read correctly during the trip, and the robot announced
  arrival within 2 m of it on the right floor.
- **Test:** mean paired difference per building, 95% bootstrap interval over buildings, 10,000 resamples.
- **Secondary:** against B1 and ReasonNav-style; multi-floor against B4; real floor plans; ablations; ceilings.

An earlier note proposed multi-floor as the primary test. That was wrong: Follow the Signs works on one floor,
so beating it across floors would prove nothing.

**Size:** 120 single-floor and 60 multi-floor sealed buildings. Going by past variance, 120 buildings detect
about 5 points of success or about 0.03 SPL. Sixty multi-floor buildings detect about 8 points.

**Equal effort:** each method gets at most 20 tuning passes on `px-dev`, counted in its status file.

## 7. Schedule

| Date | Task 1 | Task 2 | Task 3 | Leon and team |
|---|---|---|---|---|
| 31 Dec - 1 Jan | Scaffold on `px/main` | Read papers and code | Read code, check KTH data | Approve; **contact advisor** |
| 2 - 4 Jan | Arrival, big moves | Both baselines, no paid calls | Metrics, belief scoring | Approve model budget |
| 5 - 6 Jan | Address belief | Paid pilot, tuning | Sealed buildings, protocol | Review protocol |
| 7 Jan | Tuning | Tuning | **Protocol frozen** | Office hours, 10 AM |
| 8 Jan | **Code frozen** `px-freeze` | **Code frozen** | Dry run on `px-dev` | |
| 9 - 10 Jan | Draft method section | Draft baseline section | **Sealed run, once** | |
| 11 Jan | Full draft | Check claims about past work | Figures and tables | **Draft to advisor** |
| 12 - 13 Jan | Revisions | | Reproduce every number | Rewrite in own voice; advisor signs |
| 14 Jan | | | | **Submit** (one day spare) |

If time runs short, cut in this order: real floor plans, layout samples, ReasonNav-style, multi-floor.
Never cut the frozen protocol, the primary comparison or verified success.

## 8. Claims to avoid

- "First to use room numbers or signs for navigation." Follow the Signs, ReasonNav and older work did this.
- "Outperforms ReasonNav." Ours is a reimplementation without people to ask or a real robot. Say
  "ReasonNav-style".
- "State of the art", or any comparison of our percentages with another paper's percentages.
- Anything about blind users' safety or benefit. No user has tested this.
- New elements limited to: a **joint** probabilistic belief over numbering scheme and unseen layout, updated by
  what was looked at and not read; an arrival controller for unread plates; a matched comparison.
  Expected-time planning, information gain and model-proposed hypotheses are borrowed or already in the repo.

## 9. Decisions Leon must make

- [ ] A model and a spending cap for Task 2, once it quotes a cost
- [ ] Real floor plans: KTH set, Waterloo buildings, or neither
- [ ] Which agents take Tasks 2 and 3

**Settled on 31 December**

- The split, the topic, and local branches with nothing sent to GitHub. The primary comparison is agreed as a
  starting point; it becomes final in the frozen protocol.
- Advisor: the team is contacting one. The signed note is still outstanding.
- Team: Leon has a teammate, so the two-person minimum is met.
- Submission form: confirmed, see section 1.
- AI assistance: the guidelines do not mention it, and Leon decided not to ask. APA 7 style, which the paper
  must follow, asks authors to describe generative AI use, so the draft will carry a short statement for
  Leon to keep or cut.
