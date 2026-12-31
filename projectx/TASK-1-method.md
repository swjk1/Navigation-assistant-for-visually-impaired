# Task 1: the new method, integration and paper assembly

**Owner:** Claude (this chat). **Branch:** `px/method`. Read `README.md` first.

**Goal:** build `robot-rig-chest-c1+addr`, show which part of it helps, and assemble the paper.
**You may edit:** `CORE/**`, `SIM/bench/BenchmarkCli.kt`, `SIM/bench/designs/MethodDesigns.kt`, matching tests.
**Never open:** branch `px/sealed` or anything describing the sealed buildings.

## 1.0 Scaffold (done 31 December)

- [x] Create `px/main` from `f34a602`.
- [x] Add `GoalBelief.kt`, the three design files with empty maps, and the merge in `Designs.modifiers`.
- [x] Route `px*` filters in `Benchmark.select` to `PxEpisodes.kt`, and ship `px-dev`. This one edit to
      `Benchmark.kt` happens before Task 3 takes the file over.
- [x] Fix `closestMeters`: it ignored which floor the robot was on.

**Done when:** both test suites pass, B1 on `proc` matches the committed 324 runs exactly, and `px-dev` lists.

## 1.1 Arrival controller: `+arrive`

**Why:** on single floors, perfect reading is worth +0.100 SPL and +4.6 points of success. A perfect route is
worth neither. Some trips still pass the right door without its plate being read.

**Start from:** `face-the-plate.patch` (in this folder). On `f34a602`, apply it with
`git -c core.autocrlf=true apply`; plain `git apply` can fail on the CRLF files. It turns to face a plate read
without a position. Its pilot gains were measured on the faulty buildings (see README section 3) and are void.

- [ ] Record each plate seen, its viewing angle, distance and number of failed reads.
- [ ] Suspect a door when its predicted number matches the target, or when an unread plate sits where the target should be.
- [ ] Walk to a pose facing it, scan, retry from a second pose, then rule it out or arrive.
- [ ] Revisit doors passed but never read before leaving a corridor.
- [ ] Tests: faces the plate; stops after the retry limit; never announces arrival on a different number.

**Keep if:** SPL rises by at least 0.03 on `px-dev-sf` without losing success, with wrong-room arrivals under 1%.
(Changed on 31 December from "+4 points of success", before any result on the corrected buildings: with B1 at
87.8% there, and perfect reading worth 4.6 points, that gate was close to unreachable.)
**Known dead end:** triangulating a plate from successive bearings. The robot walks straight at it, so the
bearings stay almost parallel.

## 1.2 Big moves and expected time: `+moves`

**Why:** in the mall, perfect routing is worth +42 points. The current planner picks between nearby frontiers
whose true values barely differ. On tuning floors their standard deviation was at most 5.7 s, against 88.5 s
of noise per rollout. That was measured on the faulty buildings and needs repeating before it is quoted.

- [ ] Offer whole-region moves: finish this corridor, cross to that wing, go back to a junction, take the lift.
- [ ] Score each move `a` by expected time, and take the smallest:

      J(a) = c(a) + sum over o of P(o | a, b) * V(b after a, o)

  where `c(a)` is travel plus look time, `b` is the belief in 1.3 and `o` is what might be read.
- [ ] Approximate `V` by searching regions in decreasing order of `b_i * d_i / c_i`: probability it holds the
      target, probability of detecting it there, search time.
- [ ] Commit to a move until it finishes or the belief changes materially, to stop dithering.

**Keep if:** mall success reaches 59% (half of the gap to a perfect route) without losing on `px-dev`.
The mall is a development building, so this is a gate and not a paper result.

## 1.3 Address belief: `+addr`

The main contribution. New file `CORE/belief/AddressBelief.kt`, implementing `GoalBeliefSource`.

**State.** Weighted pairs of a numbering scheme `s` and a layout completion `m`:

    w(s, m)  proportional to  P(s) * P(m | G) * prod_j P(r_j | s, m, z_j) * prod_u (1 - d_u * pi_u(s, m))

- `G`: the map so far. `r_j`: the j-th label read, at place `z_j`.
- `pi_u(s, m)`: probability that the target is in the area covered by look `u`.
- `d_u`: probability that look `u` would have read the target's plate if it were there.

The belief over places is `b(x) = sum of w(s, m) * [address(target | s, m) = x]`.

**Update rules**

| Evidence | Effect |
|---|---|
| Door read as label `l` | Multiply that door's weight by the misread probability `C(l | target)` |
| Door seen, plate unread | No change relative to other unread doors |
| Wall seen, no door | Evidence about the layout only |
| Fraction `f` of region `i` searched, not found | `b_i' = b_i (1 - f) / (1 - b_i f)`; for `b=0.5, f=0.6`, about 0.29 |

- [ ] Look map: what the camera could have read, from where, with `d` from the perception model's published
      rates. Never from ground truth.
- [ ] Schemes: floor digit, wing block, continuous run, gaps, lettered wings, digit-as-wing, plus an
      **"unknown scheme"** with non-zero prior so an unfamiliar building does not break it.
- [ ] Layouts: at least "corridor continues", "ends", "turns", with lengths drawn from the map so far.
      Fuller samples only if time allows.
- [ ] Lift offset and target floor as part of `s`.
- [ ] Cap at 500 pairs, resample, and report milliseconds per update.
- [ ] Tests: each row of the table; weights sum to 1; contradictory plates move weight to "unknown".

**Keep if:** on `px-dev` multi-floor it recovers at least half of the gain that true beliefs give (+14.8 points on `mf`).
**If not:** freeze `+arrive+moves` as the method and report the belief as a negative result.

**Scope risk to state in the paper:** these schemes were chosen knowing the development families. Task 3
reports separately on buildings whose rule is in this list and buildings whose rule is not.

## 1.4 Ablations

- [ ] `+addr` includes 1.1, 1.2 and 1.3. Register `+addr-noarrive`, `+addr-nomoves` and `+addr-nolook`
      (ignores what was looked at and not read), each differing by one part only.
- [ ] Optional, needs budget: `+addr-llm`, where a language model proposes extra schemes.

## 1.5 Integrate and freeze (8 January)

- [ ] Merge the three branches into `px/main`. Rerun the parity check from 1.0.
- [ ] Run every design on `px-dev` once. Tag `px-freeze`. No design changes after this tag.
- [ ] Task 3 performs the sealed run, not this task.

## 1.6 Paper

- [ ] Method section and one architecture figure by 10 January.
- [ ] Full draft on 11 January from the method section, Task 2's baseline section and Task 3's tables.
- [ ] Every number traces to a file in `projectx/results/`. Every citation is opened and checked.
- [ ] Leon and the team rewrite and own the final text.

## Hand over

`px-freeze`; `STATUS-1.md` with every tuning pass and gate result, including failures; a draft.
