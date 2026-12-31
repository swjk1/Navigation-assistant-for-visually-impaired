# Task 2: fair baselines from past papers

**Owner:** Agent 2. **Folder:** `D:\nav-baselines`. **Branch:** `px/baselines`. Read `README.md` first.

**Goal:** reimplement two published methods inside this simulator well enough that beating them means something.
**You may edit:** `SIM/advice/baselines/**` (new) and `SIM/bench/designs/BaselineDesigns.kt`, plus tests.
**Never open:** branch `px/sealed`. Do not read Task 1's method branch either; you should not tune against it.

## What the repo has today, and why it is not enough

- `SIM/advice/FollowTheSignsAdviser.kt` (`fts-aNN`) contains no language model. It is **told the true
  direction** at a set accuracy. It tests the mechanism only.
- `+b2` lets a model pick among nearby plates and signs. ReasonNav picks among **all** landmarks and
  frontiers, with a memory of which were visited.

Keep both. Add new classes beside them.

## Shared rules

- Implement `LongTermPlanner` (`CORE/strategy/LongTermPlanner.kt`). Read **only** `PlannerContext`.
- Same sensors, plate reader, tactical layer and safety as every other design. Build them on
  `robot-rig-chest-c1`, through `Designs.withPlanner`, so they get the same settings as B4.
- Use the same model for both baselines, and log calls, tokens and cost per trip. The simulator does not
  charge thinking time, which favours the baselines. State that in the paper.
- `SIM/advice/OpenAiClient.kt` already has caching, dry runs and a budget cap. Reuse it. Its cache makes the
  final numbers reproducible for free, so commit the cache.
- If a reply fails or cannot be parsed, fall back to plain exploration and **count it**.

## 2.1 Follow the Signs: `+fts`

Cao, Kumar and Curtis, 2026, arXiv 2601.06652. Read the paper itself before coding.

**Loop in the paper**

1. If the goal label has been observed, plan straight to it.
2. Otherwise add newly observed labels to a semantic grid.
3. Periodically ask the model which region, relative to the robot, likely holds the goal.
4. Decay a confidence grid by `alpha` and raise the answered region.
5. Head for the high-confidence region. If there is none, explore the nearest frontier.

**Not given in the text we extracted:** window size, `alpha`, query interval, time limit, model name, full
prompts, episode count, code. Check the PDF and its video for each. Choose the rest on `px-dev`, and list
every choice in a table for the appendix. Draft a short email to the authors for Leon to send.

- [ ] `FollowTheSignsPlanner.kt`: confidence grid in the engine frame over **observed** space plus a margin. The
      existing adapter uses the true building outline; do not copy that.
- [ ] Turn the chosen region into `EXPLORE_FRONTIER` on the frontier nearest to it.
- [ ] Implement `GoalBeliefSource` by normalising the confidence grid.
- [ ] `+fts-rule`: identical, but a fixed pattern rule replaces the model. Free, so use it to debug the pipeline.

**Results the paper reports (SPL / success)**

| Large maps | Frontier | Theirs |
|---|---|---|
| H-shape | 0.74 / 1.00 | 0.82 / 1.00 |
| L-shape | 0.64 / 1.00 | 0.87 / 1.00 |
| Offices | 0.56 / 1.00 | 0.53 / 0.90 |
| Average | 0.65 / 1.00 | 0.74 / 0.97 |

Its robot sees perfectly on a grid, so our numbers will be lower for every method. Compare the **gain over
frontier exploration**, never the raw figures.

## 2.2 ReasonNav-style: `+rnav`

Chandaka et al., CoRL 2025, arXiv 2509.21189, https://reasonnav.github.io. The paper says code release is
planned: check first whether it is out.

**From the paper**

- Memory bank as JSON: frontiers, doors, direction signs, people. Each has an index and a visited flag; doors
  carry their label; signs carry text by compass direction.
- The model sees the target, a north-up map image and the JSON, and answers with one landmark index. It is told
  about number ranges and rising or falling door numbers, and never to pick a visited landmark.
- Behaviour per type: go to a frontier and look all round; approach a door and read it; approach a sign and read it.
- Success there means the target label was read. Limit 900 s. GPT-4.1.

- [ ] `ReasonNavStylePlanner.kt`, mapping behaviours to `EXPLORE_FRONTIER` then `SCAN_INTERSECTION`,
      `INSPECT_ROOM_LABEL` and `INSPECT_SIGN`.
- [ ] Leave out people, and say so. The paper reports 42.86% without signs and people against 57.14% in full.
- [ ] Map image: include it if the approved model accepts images. Their ablation without the image fell to
      14.29%, so a text-only version is a **weakened** baseline and must be labelled as one.
- [ ] `+rnav-near`: the same, always choosing the nearest unvisited landmark. Free; matches one of their ablations.

## 2.3 Prove they are fair

- [ ] Register `+nohints`: `weightSemantic = 0f`, as the existing `frontier-only` design sets. This is plain
      exploration. Both baselines must beat `robot-rig-chest-c1+nohints` on `px-dev`.
- [ ] If one does not, spend up to the 20 allowed passes finding out why. Then report it as it is, with the
      reason. A weak baseline that is not explained will sink the paper.
- [ ] Watch five failed trips per method and classify them: perception, model reasoning, motion, or our adaptation.
- [ ] Tests: prompt contains no ground truth; malformed replies fall back; visited landmarks are not re-chosen;
      confidence decays as specified.

## 2.4 Cost

- [ ] Do the dry run on `px-dev` before any live call. Quote Leon the model, calls, tokens and dollars for
      tuning **and** the sealed run. Wait for approval.
- [ ] If cost is too high, reduce seeds before buildings, and use the same seeds for every design compared.
- [ ] Free alternative to offer: an open model run locally (his PC has an Ollama folder; ask whether it is usable).
      A small model may weaken both baselines, so record which one and test it on 50 saved prompts first.
- [ ] If no budget is approved, submit `+fts-rule` and `+rnav-near`, and the paper says plainly that no
      language model was run.

## Hand over by 8 January

Working designs on `px/baselines`; `STATUS-2.md` with the choices table, tuning passes and cost; 250 words on
the baselines plus an appendix page listing every difference from the original papers.
