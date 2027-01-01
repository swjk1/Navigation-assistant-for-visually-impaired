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

## 1.1 Arrival controller: `+arrive` (done 31 December)

`CORE/planning/DoorInspector.kt`. Faces a plate read in passing, or a door never read where the destination is
expected, for at most six seconds. Two agreeing readings are placed where the LiDAR meets the wall.

**Gate:** SPL +0.03 on `px-dev-sf` without losing success, wrong rooms under 1%. **Passed:** +0.073.
(Changed on 31 December from "+4 points of success", before any result on the corrected buildings: B1 is at 87.8%
there, so that gate was close to unreachable.)

**Dead end:** triangulating a plate from successive bearings. The robot walks straight at it.

## 1.2 Choice of search (done, without measurable effect)

`CORE/strategy/AddressPlanner.kt`. Takes the search with the best probability per second: this floor, or another
by lift. Part of `+addr`; there is no separate `+moves`.

**Gate:** mall success of 59%. **Not met:** the mall is unchanged at 37.8%. Shops have no numbers, so this method
has nothing to say there. The paper must not claim anything about unnumbered places.

Removing the ranking (`+addr-nomoves`) changes nothing measurable either.

## 1.3 Address belief: `+addr` (done)

`CORE/belief/AddressBelief.kt` and `LookMap.kt`. The equations and every assumption are in `paper/method.md`.

**Schemes it names, for Task 3's known or unknown labels:**

- first digit = floor, with the lift's labels equal to, one above or one below the digit;
- first digit = wing;
- within a floor, runs of numbers along a straight wall: odd and even on facing walls, or one unbroken run.
  Skipped numbers are tolerated if the spacing stays roughly even.

Everything else is "unknown": letters that carry meaning, numbers that restart without a new first digit, runs that
turn corners, and lift labels that differ by more than one. Wing blocks (x50s, x70s) have no scheme of their own.

**Gate:** on `px-dev-mf`, recover at least half of what true beliefs give. **Passed on success** (16 of 20 points),
**not on SPL** (0.037 of 0.098).

## 1.4 Ablations (registered)

`+addr-noarrive`, `+addr-nomoves`, `+addr-nolook`. Tried and left out: `+addr-back` and `+addr-steer`.
`+recover` gives any planner the two navigation fixes the method relies on.

## 1.5 Integrate and freeze (8 January)

- [x] Merge the three branches into `px/main` (first merge 31 December; repeat as Tasks 2 and 3 finish).
- [ ] Run every design on `px-dev` once. Tag `px-freeze`. No design changes after this tag.
- [ ] Task 3 performs the sealed run, not this task.

## 1.6 Paper

- [x] Method section and architecture figure: `projectx/paper/`.
- [ ] Full draft on 11 January from the method section, Task 2's baseline section and Task 3's tables.
- [ ] Every number traces to a file in `projectx/results/`. Every citation is opened and checked.
- [ ] Leon and the team rewrite and own the final text.

## Hand over

`px-freeze`; `STATUS-1.md` with every tuning pass and gate result, including failures; a draft.
