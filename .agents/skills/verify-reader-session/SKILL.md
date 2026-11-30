---
name: verify-reader-session
description: Model-check the reader session lifecycle in DefaultReaderEngine with TLA+. Use when touching open(), switchPdfSurface(), goTo(), applyCursorObservation(), applyCursorObservationLocked(), scheduleDebouncedProgressPersist(), flushPendingProgressInternal(), startCollectingLocationEvents(), `_activeState`, `locationCollectorJob`, the `mutex` in module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt, or the reader ViewModels that call open() (ReflowReaderViewModel, PdfReaderViewModel, BookDetailViewModel).
---

# Verify the reader session lifecycle

A TLA+ model of `DefaultReaderEngine` that checks whether, after every in-flight
`open()` / `switchPdfSurface()` settles, the renderer, the location collector and
`_activeState` name the same book. Model checking is exhaustive for the bounds
below; a pass covers the model at those bounds, not the whole app.

## What is verified

| Property (invariant) | Plain meaning | Harm when it breaks |
| --- | --- | --- |
| `ActiveSessionMatchesRenderer` | the book handed to the renderer is the book the engine calls active | page turns and progress writes go to a book the user is not reading; a second book appears without the user choosing it |
| `ActiveSessionMatchesCollector` | the location collector listens for the active book | page turns in book B are recorded against book A's session state and cursor |
| `SwitchGuardHoldsUntilLoad` | after `switchPdfSurface()` passes its active-work guard, the active book does not change before the load | the renderer is asked to load book A after the engine moved to book B |
| `GoToWriteTargetsDisplayedWork` | `goTo()` records a position only for the book the renderer displays | one book's reading position is overwritten with another book's anchor |

`TypeOK` is the model's own typing invariant; it should never fail.

`GoToWriteTargetsDisplayedWork` is named for exactly what is checked: the write
path reached from `goTo()` (`applyCursorObservationLocked`, 478-486). Progress
writes driven by the location collector run the same locked helper and are *not*
modeled; see "What this does not cover".

## What the check found, and what happened to it

All four invariants had real counterexamples at sync commit `e61e4d9`
(`open()` released `mutex` before starting the collector and loading the
renderer; `switchPdfSurface()` checked at 219 and loaded at 220 without the
mutex; `applyCursorObservation` wrote progress without an active-work guard).
Those four defects are gone from the code as of **`ca325e3`**
("fix(reader): serialize DefaultReaderEngine session lifecycle under mutex"):

- `open()` now runs its whole body inside one `mutex.withLock` (109-176): the
  load at 147, the `_activeState` write at 160-164, the collector start at 165
  and the style push at 166 are all in the same lock hold.
- `switchPdfSurface()` reads `isActive = _activeState.value.workId == workId` at
  201 and calls `rendererPort.load` at 214 in the same lock hold.
- `goTo()` holds the mutex from the `_activeState` read at 251 through the
  navigate at 252-256 to the cursor write at 257.
- `applyCursorObservationLocked` returns early when `active` no longer names the
  caller's book (480), so a stale collector observation is dropped instead of
  written.

That is an intentional promise change, with evidence in the same commit:
`DefaultReaderEngineConcurrencyTest.kt` (added by `ca325e3`) asserts the
invariants by name — "ActiveSessionMatchesRenderer violated",
"SwitchGuardHoldsUntilLoad violated", "GoToWriteTargetsDisplayedWork violated" —
plus a test that a cancelled or failed `rendererPort.load` leaves `active`,
the renderer and the collector on the previous book.

The model keeps the pre-fix step split behind `CONSTANT Unlocked`. Set it to
`TRUE` (`ReaderSessionUnlocked.cfg`) and the four counterexamples are reachable
again, which is what keeps the invariants from going vacuous. That config
describes the defect shape `ca325e3` removed, not any commit.

## Where the model lives

```
formal/reader-session/ReaderSession.tla            model + the four invariants
formal/reader-session/ReaderSession.cfg            the code as it is (must PASS)
formal/reader-session/ReaderSessionCore.cfg        one book, one opener (must PASS)
formal/reader-session/ReaderSessionUnlocked.cfg    pre-ca325e3 shape (must FAIL)
formal/reader-session/run-tlc.sh                   runner
```

`ReaderSessionUnlocked.cfg` is the negative control: `Unlocked = TRUE` turns
`Open` and `Switch` back into the four unlocked steps the old code ran, and the
four invariants must fail there with the counts below. If it ever passes, the
invariants stopped being reachable and the check is vacuous, not green.

## Run it

```bash
cd formal/reader-session
./run-tlc.sh ReaderSessionCore.cfg        # ~1s, must print "No error has been found"
./run-tlc.sh ReaderSession.cfg            # ~1s, must print "No error has been found"
./run-tlc.sh ReaderSessionUnlocked.cfg    # ~1s, must report a violation
./run-tlc.sh ReaderSessionUnlocked.cfg -continue   # ~5s, reports every violated invariant
```

`run-tlc.sh` uses `$TLA2TOOLS_JAR`, else `$HOME/.local/share/tlaplus/tla2tools.jar`,
else downloads TLC v1.8.0 into `.cache/` (gitignored). Set `$JAVA` if `java` is not
on `PATH`. TLC leaves `states/` and `ReaderSession_TTrace_*.tla` behind when it
finds a violation; both are gitignored, but delete them so a rerun does not reuse
them.

The numbers below were measured with the local jar, TLC 2026.11.06.222357; the
downloaded v1.8.0 fallback may report slightly different state counts. State
counts also depend on the order of the `INVARIANTS` list, so treat them as
evidence that a run happened, not as fixtures.

Expected at the sync commit below: `ReaderSessionCore.cfg` passes with 2
distinct states at depth 2, `ReaderSession.cfg` passes with 11 distinct states
at depth 3, the quiescence probe below is violated, and
`ReaderSessionUnlocked.cfg -continue` reports `SwitchGuardHoldsUntilLoad` 6176
times, `GoToWriteTargetsDisplayedWork` 5406 times,
`ActiveSessionMatchesRenderer` 204 times and `ActiveSessionMatchesCollector` 72
times, over 17,577 distinct states at depth 23. The unlocked violations are the
pre-fix defect shape; do not weaken the model or an invariant to remove them.

### Check that the passes still bite

The as-is model is atomic by construction, so its pass says "the lock covers
each call", not "the code is correct" — that judgement lives in
`DefaultReaderEngineConcurrencyTest`. Two things keep the configs honest. First,
the quiescence probe: copy a config without its `INVARIANTS` section and ask TLC
whether quiescence always means "no book":

```bash
printf 'SPECIFICATION Spec\nCONSTANTS\n    Works = {"W1","W2"}\n    Openers = {"T1","T2"}\n    Unlocked = FALSE\n' > TmpProbe.cfg
./run-tlc.sh TmpProbe.cfg -inv 'Quiescent => (active = NONE)'   # MUST be violated
rm -f TmpProbe.cfg
```

A violation means settled sessions with a book are reachable, so the
quiescence-guarded invariants are really being tested. `No error has been
found` here means the config went vacuous. With `-inv` on an expression TLC
says `Error: The behavior up to this point is:` (not `Invariant ... is
violated`); that is the violation.

Second, break the atomic action on a scratch copy of `ReaderSession.tla` and
confirm the invariant fires:

- replace `rendered' = w` in `Open` with `rendered' = NONE` →
  `ActiveSessionMatchesRenderer` (and, once `active # rendered`,
  `GoToWriteTargetsDisplayedWork`) must fail;
- replace `collector' = w` in `Open` with `collector' = NONE` →
  `ActiveSessionMatchesCollector` must fail;
- set `Unlocked = TRUE` (the committed negative control) →
  `SwitchGuardHoldsUntilLoad` and the rest must fail.

## How the model maps to the code

`module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt`:

| Model action | Code |
| --- | --- |
| `Open(t, w)` | the whole `open()` body in one `mutex.withLock` (109-176): load at 147, `_activeState.value = ReaderSessionState(...)` at 160-164, `startCollectingLocationEvents(workId)` at 165 |
| `Switch(t, w)` | `switchPdfSurface()` in one `mutex.withLock` (198-243): `isActive` at 201, `rendererPort.load` at 214, `_activeState.value.copy(...)` at 215-218. Modeled only for the active-book branch; the else branch at 233-241 writes that book's progress row and touches nothing the invariants compare |
| `GoTo` | `goTo()` (250-258): `_activeState.value.workId` at 251, navigate at 252-256, `applyCursorObservationLocked` at 257 → guard at 480, cursor at 482-484, `scheduleDebouncedProgressPersist` at 485 (row written later by `flushWorkProgress`, 530-556) |
| `OpenUnlockedLock`, `OpenUnlockedCollector`, `OpenUnlockedLoad`, `OpenUnlockedReturn` | not in the code: the pre-`ca325e3` split of `open()` into a locked state write, then an unlocked collector start and load. Used only by `ReaderSessionUnlocked.cfg` |
| `SwitchUnlockedCheck`, `SwitchUnlockedLoad` | not in the code: the pre-`ca325e3` guard-then-load window. Used only by `ReaderSessionUnlocked.cfg` |

Variables: `active` is `_activeState.value.workId`, `rendered` is the work whose
asset root was last passed to `rendererPort.load`, `collector` is the `workId`
the running `locationCollectorJob` captured, `phase`/`target` track each `open()`
call, `switching`/`switchTarget` track each `switchPdfSurface()` call, and
`badWrite` latches the first `goTo()` write made while `active # rendered`.

`Quiescent` means no `open()` and no `switchPdfSurface()` is in flight; every
property except `SwitchGuardHoldsUntilLoad` is stated at quiescence, because
that is when the user sees a settled reader. With `Unlocked = FALSE` each call
is one action, so `phase` and `switching` stay `IDLE` and `Quiescent` holds in
every reachable state — the invariants are then checked after every step, which
is stronger than at quiescence. `GoTo` is enabled only at quiescence: the model
assumes `open()` has returned before a jump tap arrives. The engine does not
enforce that; `goTo()` now blocks on the same mutex, so a tap that arrives
mid-open waits for the load, but `BookDetailViewModel.kt:145`→`:163` is still
the only caller that sequences the two explicitly
(`ReflowReaderViewModel.kt:202` and `PdfReaderViewModel.kt:113` tap handlers do
not).

## Reading a counterexample

Read every TLC result with the `/statechart` skill: it turns the invariant
violation into its shortest path in plain words. Then translate the state names
back to the code: `OpenUnlockedLock("T1","W2")` is "the coroutine T1 entered
`open()` and, inside the mutex, wrote `_activeState = W2`", the next
`OpenUnlockedCollector("T1")` is "T1 then started its collector for W2", and
`OpenUnlockedLoad("T1")` is "T1 then loaded W2 into the renderer". A trace is a
real bug only if every step can happen in the code — with `Unlocked = TRUE`
none of the unlocked steps exist any more, so those traces are the negative
control, not current findings.

One slot stands for one thread of control, not one object: a trace may show
`phase["T1"] = "LOCKED"` (T1 is inside `open()`) together with
`switching["T1"] = "CHECKED"` (T1 is between the guard and the load of
`switchPdfSurface()`). That is two coroutines on one slot, which the model
allows because a slot is reusable; it is not a claim that one coroutine ran both.

## Tell a real bug from a modeling error

Check these before reporting a finding, because each has bitten this model:

- A pass in a config where no settled session is reachable is vacuous, not a
  proof. Run the quiescence probe above before trusting `ReaderSession.cfg` or a
  new config, and keep `ReaderSessionUnlocked.cfg` failing.
- `ReaderSession.tla` has no `Unlocked` default: every config must set it, or
  TLC stops at semantic processing with a missing-value error for that
  constant.
- `Error: Successor state is not completely specified by action X ... variable
  is not defined` means an action's `UNCHANGED` list is missing a variable. All
  eight variables in `vars` must be assigned or in `UNCHANGED` in every action.
- `TLC threw an unexpected exception` or a variable value of `null` usually
  means an action conjunct mixed `/\` and `\/` without parentheses; write
  `badWrite' = (badWrite \/ (active # rendered))`.
- `Model checking completed. No error has been found.` printed after a violation
  with `-continue` just means exploration finished; trust the
  `Invariant ... is violated` lines.
- `-invariant` is not a TLC option. To check one invariant, use a config file
  that lists only it, `-inv <expr>`, or `-continue`. `-inv` on an expression
  reports `Error: The behavior up to this point is:`, not `Invariant ... is
  violated`.
- If you add an action with an independent `(t, w)` pair, one call can change
  `workId` mid-call. A call's `workId` is fixed at its lock step; later steps
  read `target[t]`.
- An operator must be defined before it is used in the same module; `Quiescent`
  sits above `GoTo` for that reason.

If the steps replay against the code, it is a bug: name the code lines, state
the harm, and leave the invariant alone.

## Updating the verification

When the covered code changes, update the model **from the code**, then rerun:

- **A post-lock step added, removed or reordered** in `open()` or
  `switchPdfSurface()`: if it stays inside the `mutex.withLock` block it is part
  of `Open`/`Switch`; if it moves outside, split it back into its own action so
  another coroutine can still run between it and its neighbours. Keep one
  indivisible step in the code as one action.
- **The mutex now covers a step**: fold that action into `Open`/`Switch` or
  delete it (this is what `ca325e3` did).
- **A new path that writes progress** (a new caller of
  `applyCursorObservationLocked`, a new writer of `_activeState`, a new way to
  enqueue a `PendingProgressWrite`) must appear as its own action, or
  `GoToWriteTargetsDisplayedWork` stops covering it. A deferred write is fine to
  latch at scheduling time only when the row (work id) and the anchor are fixed
  together at that moment, as they are in `scheduleDebouncedProgressPersist`.
- **A promise changed on purpose**: change an invariant only with evidence in
  the same change (doc comment, test, changelog, commit message). Record the old
  wording, the new wording and that evidence in the commit message.
- **Bounds**: `Works` is two books and `Openers` is two coroutines, which is the
  smallest set that exposes an interleaving. Raising them only adds states; do
  not lower them.
- **Sync commit**: `ReaderSession.tla` records the commit it was confirmed
  against. Move that line forward only after you have read every change to the
  covered lines since the old commit and confirmed the model still describes
  them, and after `ReaderSessionCore.cfg` and `ReaderSession.cfg` pass with the
  quiescence probe and `ReaderSessionUnlocked.cfg` fails. If you cannot confirm
  it, leave the sync commit alone and say so.

## What this does not cover

- Progress writes driven by the location collector: `applyCursorObservation`
  (472-476) takes the mutex and calls the same locked helper as `goTo()`, but it
  is not an action here. It cannot write another book's row (the guard at 480),
  yet it is unmodeled.
- The deferred write itself: `scheduleDebouncedProgressPersist` (488-514) and
  `flushWorkProgress` (530-556) are keyed by work id, so the row and the anchor
  cannot be paired across books; the model latches `badWrite` when the pair is
  created, not when SQLite is written. `open()` and `switchPdfSurface()` flush
  pending writes first (110, 199) and `migrateWorkState` flushes before it moves
  rows; none of that ordering is modeled.
- `saveAnnotation` (306-328) renders decorations outside the mutex, unlike
  `mergeRemoteAnnotations` and `deleteAnnotation`, which check
  `_activeState.value.workId == workId` under the lock. A note saved during a
  book switch can therefore paint the old book's decorations into the new
  renderer. No invariant here constrains decorations.
- `snapshotProgress`, `mergeRemoteAnnotations`, `deleteAnnotation`,
  `migrateWorkState`, `applyTypography`, `applyTheme`, `applyAppearance`,
  `invalidateFontCache`, `close()`: they take the same mutex but no invariant
  here constrains them.
- Anything about the renderer's own state after `load()`: the model treats
  `rendererPort.load` as one step that succeeds, and the OK book's display is
  asynchronous.
- Three or more concurrent `open()` calls, four-way concurrency (two opens plus
  two switches), and three or more books. Opening the same book twice
  concurrently *is* covered, because `Open` does not restrict the work.
- The `switchPdfSurface` non-active branch (233-241), which writes a progress row
  for a book it does not render.
- Liveness: nothing here says an `open()` eventually returns or that the
  collector eventually fires.
- The rest of `module-reader`, the ViewModels' own session bookkeeping, and
  anything outside Kotlin coroutines (real threads, the WebView).

## Coverage record

- Covered code: `module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt`
  `open()` 90-177, `switchPdfSurface()` 179-246, `goTo()` 249-259,
  `startCollectingLocationEvents` 463-470, `applyCursorObservation` 472-476,
  `applyCursorObservationLocked` 478-486, `scheduleDebouncedProgressPersist`
  488-514, `flushPendingProgressInternal` 516-528, `flushWorkProgress` 530-556.
- Sync commit: `13b87a5` (`ReaderSession.tla` header). Read since the previous
  sync commit `e61e4d9`: `ca325e3` (mutex serialization, added
  `DefaultReaderEngineConcurrencyTest`), `c5be2d9` (debounced progress writes,
  style/font caching), `13b87a5` (settings only; no reader file).
- Confirmed at `13b87a5`: `ReaderSessionCore.cfg` passes (2 distinct states,
  depth 2) and `ReaderSession.cfg` passes (11 distinct states, depth 3), both
  non-vacuous by the probe in "Check that the passes still bite";
  `ReaderSessionUnlocked.cfg` fails on all four invariants over 17,577 distinct
  states, depth 23, with the pre-fix counts (6176 / 5406 / 204 / 72).
- Break tests at `13b87a5` (scratch copies, not committed): `rendered' = NONE`
  in `Open` reports `ActiveSessionMatchesRenderer` and, with `-continue`,
  `GoToWriteTargetsDisplayedWork` (20 and 10 violations at 2 and 3 distinct
  states); `collector' = NONE` in `Open` reports
  `ActiveSessionMatchesCollector`.
- The four violations the model found at `e61e4d9` were real code defects and
  were fixed by `ca325e3`; the check now guards against their return.
