# Method section (draft, 31 December)

Word budget: about 550 words. Numbers belong in Results, not here. Leon and his teammate should rewrite this in
their own voice. Anything in [brackets] is a note and must not reach the paper.

Figure 1 is `figure1_architecture.pdf`. Caption: *The Address method. Blue parts are new in this work.*

## Planning by Address

Our method, Address, answers one question at every step: given everything read so far, and everything looked at
without being read, where is the room? It keeps a probability for each possible answer and searches where success
is likeliest per second. Figure 1 shows the parts.

**Belief.** No sign states how a building is numbered or how its unseen parts are laid out, so we reason about
both together. A hypothesis pairs a numbering scheme *s* with a layout *m*, weighted by

w(s, m) ∝ P(s) P(m | map) ∏ⱼ P(rⱼ | s, m) ∏ᵤ (1 − dᵤ cᵤ(s, m)),

where rⱼ is the j-th plate read, dᵤ is the chance that look u would have read a plate in its view, and cᵤ(s, m) is
1 if the hypothesis places the destination in that view and 0 otherwise. The last product makes looking without
finding count as evidence.

The weights factor into two levels. At the building level, the first digit of a room number may name the floor,
with an offset between the lift's labels and the digits; it may name the wing; or it may mean nothing. Evidence
comes from the digits read on each floor and from lift buttons that turn out not to exist. At the floor level, each
pair of plates proposes a line of numbers along a wall, either alternating between facing walls or running unbroken.
Every other plate then supports or contradicts that line, and the surviving lines are fitted with most weight on
plates numbered close to the destination. Where a line points past the last plate seen, we multiply by the
probability that the corridor continues that far. That probability is exponential in distance, so the sum over
corridor lengths is exact. A fixed share goes to schemes the model has no name for, and shrinks only as plates
beyond the first two agree with a line.

**Doors seen but not read.** A door whose plate could not be read keeps its weight relative to other unread doors,
because its plate would have gone unread whatever it said. Bare wall that has been looked at loses weight.

**Choosing a search.** For a target that does not move, searching places in decreasing order of P(there) ×
P(found | there) / time minimizes the expected time to find it when searches are independent [cite Blackwell's
result; check the primary source and its exact conditions]. We apply this ordering to whole searches: this floor, or
another floor by lift. The ranking is recomputed whenever something new is read, so the robot commits only to
the first search in the list. Within a floor, we leave the choice of corridor to the simulator's existing
exploration, which already follows room numbers.

**Arrival.** Walking along a corridor, a camera sees door plates at a steep angle. A plate may then be unreadable,
or may be read but impossible to locate. When such a plate names the destination, or when the belief places the
destination at the door beside the robot, the robot turns to face that door and waits briefly. Two agreeing readings
are then placed where the LiDAR meets the wall along the line of sight. Each stop is limited to six seconds.

[Before this goes in the paper, check it against the sealed ablations. On development buildings, removing the looks
or the ranking of searches changed nothing measurable. If that holds, keep them as parts of the method but do not
present them as what makes it work. The two parts with measured gains are the arrival step and the belief about what
the first digit means.]

**What is new.** Ranking by probability over time, exploring by frontiers and reasoning from room numbers all
come from earlier work. Our additions are the joint belief over numbering and unseen layout, its use of looks that
read nothing, and the arrival step for plates seen at an angle.

**Ablations.** We remove one part at a time: the arrival step; the comparison of searches, replaced by a fixed rule
that rides whenever another floor is more probable; and the evidence from looks that read nothing.

[If asked what did not work: pulling exploration towards the belief, and going back to doors passed unread. Both
were tried on development buildings and left out. One sentence in Results or the appendix.]

## Appendix A: assumptions

All were set by hand, from judgement or the sensor's geometry, and some were revised after development runs. All are
fixed before the sealed run.

| Quantity | Value |
|---|---|
| First digit means floor / wing / nothing | 0.85 / 0.10 / 0.05 |
| Lift label minus digit: 0 / +1 / -1 | 0.70 / 0.18 / 0.12 |
| A missing lift button, if the scheme needs it | likelihood 0.01 |
| Alternating walls / one unbroken run | 0.75 / 0.25 |
| Share for an unnamed scheme, before evidence | 0.6 against 1 |
| Share for the line through the latest plates alone | 0.4 of named schemes |
| Corridor continues at least x metres | exp(-x / 40), times 0.05 once its end was seen |
| A look reads a readable plate | 0.8, within 4.5 m, 24 degrees of view, 72 degrees of incidence |
| Misread rate | 0.08 |
| Ride / search another floor / find a lift | 25 s / 80 s / 60 s |
| Search this floor | 20 s plus 20 s per way on, up to four |
| Belief needed to stop at a door | 0.35 within 2 m |
| Time per update | about 0.8 ms on a server CPU, with 24 plates and 500 looks |

[State that reading range and view were checked against the simulated camera, and would be measured on a real one.]

## Appendix B: development record

Tuning used all 20 allowed passes on development buildings, counting the single-floor and multi-floor sets
separately. The list is in `projectx/STATUS-1.md`. Three of them were on buildings later found to be faulty.
