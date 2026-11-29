---
name: verify-reader-session
description: Model-check the reader session lifecycle in DefaultReaderEngine with TLA+. Use when touching open(), switchPdfSurface(), goTo(), applyCursorObservation(), startCollectingLocationEvents(), `_activeState`, `locationCollectorJob`, the `mutex` in module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt, or the reader ViewModels that call open() (ReflowReaderViewModel, PdfReaderViewModel, BookDetailViewModel).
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
| `GoToWriteTargetsDisplayedWork` | `goTo()` writes a position only while the book it writes is the book the renderer displays | one book's reading position is overwritten with another book's anchor |

`TypeOK` is the model's own typing invariant; it should never fail.

`GoToWriteTargetsDisplayedWork` is named for exactly what is checked: the write
path reached from `goTo()` (`applyCursorObservation`). Progress writes driven by
the location collector run the same write and are *not* modeled; see "What this
does not cover".

## Known defects at the sync commit

These are findings, not part of the check. Fixing the code should make
`ReaderSession.cfg` pass; when that happens, re-measure and move the sync commit
instead of deleting the record.

1. **Renderer mismatch** (`ActiveSessionMatchesRenderer`). T1 enters `open()`
   for W1 and the mutex writes `_activeState = W1` (141). T2 enters `open()`
   for W2 and the mutex overwrites it to W2. T1 then starts its collector for
   W1, T2 starts its collector for W2, T2 loads W2 (155), T1 loads W1 (155).
   Settled: `_activeState = W2`, renderer shows W1. Cause: the mutex is released
   at 152 and 154-155 run unlocked.
2. **Collector mismatch alone** (`ActiveSessionMatchesCollector`). T2 locks W1,
   T1 locks W2, T1 starts its collector for W2, T2 starts its collector for W1,
   T2 loads W1, T2 returns, T1 loads W2, T1 returns. Settled:
   `_activeState = W2`, renderer W2, `locationCollectorJob` listening for W1.
   Same cause: the last `startCollectingLocationEvents` call wins, and it can be
   the older `open()`.
3. **Switch guard broken** (`SwitchGuardHoldsUntilLoad`). A open(W1) returns.
   B calls `switchPdfSurface(W1)` and passes the guard at 219. A's `open(W2)`
   takes the mutex and writes `_activeState = W2` at 141. B then calls
   `rendererPort.load(assetRootOfW1, ...)` at 220: the renderer is asked to show
   W1 while the engine's active book is W2. Cause: 219 checks and 220 loads
   without the mutex.
4. **Position written into the wrong book** (`GoToWriteTargetsDisplayedWork`).
   After case 1 settles (`_activeState = W2`, renderer W1), a jump tap calls
   `goTo()`: 230 reads W2, 231 calls `applyCursorObservation(W2, anchor)` and
   413-421 write W2's row with an anchor that describes the displayed W1.
   Cause: neither 230 nor 231 checks that the active book is the displayed one.

Fix shape the model verifies: move 154-155 and the 219-220 guard+load inside
the `mutex.withLock` blocks (`FixOpenAtomic` + `FixSwitchAtomic`, 33 distinct
states, no violations). That Kotlin patch has **not** been compiled: this host's default `java` is JDK 25, which AGP
rejects, so build and test with
`JAVA_HOME=$HOME/.local/share/jdks/temurin-21`. Until that Kotlin patch is
compiled and its tests pass, "the fix makes it green" is unverified.

## Where the model lives

```
formal/reader-session/ReaderSession.tla        model + the four invariants
formal/reader-session/ReaderSession.cfg        the code as it is (must FAIL)
formal/reader-session/ReaderSessionCore.cfg    one book, one opener (must PASS)
formal/reader-session/ReaderSessionFixed.cfg   idealized atomic open/switch (must PASS)
formal/reader-session/run-tlc.sh               runner
```

`ReaderSessionFixed.cfg` sets `FixOpenAtomic` and `FixSwitchAtomic`, which add
`OpenAtomic`/`OpenReturnAtomic` and `SwitchAtomic`. Each fixed shape keeps its
own return step on purpose: a fix without a return would never settle, and every
quiescence invariant would pass without being exercised.

## Run it

```bash
cd formal/reader-session
./run-tlc.sh ReaderSessionCore.cfg    # ~1s, must print "No error has been found"
./run-tlc.sh ReaderSessionFixed.cfg   # ~1s, must print "No error has been found"
./run-tlc.sh ReaderSession.cfg        # ~1s, must report a violation
./run-tlc.sh ReaderSession.cfg -continue   # ~5s, reports every violated invariant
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

Expected at the sync commit below: `ReaderSessionCore.cfg` passes with 19
distinct states at depth 8, `ReaderSessionFixed.cfg` passes with 33 distinct
states at depth 5, `ReaderSession.cfg` stops on `SwitchGuardHoldsUntilLoad` (the
violation TLC reaches first), and `ReaderSession.cfg -continue` reports
`SwitchGuardHoldsUntilLoad` 6176 times, `GoToWriteTargetsDisplayedWork` 5406
times, `ActiveSessionMatchesRenderer` 204 times and
`ActiveSessionMatchesCollector` 72 times, over 17,577 distinct states at depth
23. Those violations are findings about the code, not drift. Do not weaken the
model or an invariant to make them go away.

### Check that the passes still bite

A passing config proves nothing if no settled session is reachable in it. Run
the probe whenever you touch `Init`, the fixed shapes, or the `Quiescent`
definition: copy a config without its `INVARIANTS` section and ask TLC whether
quiescence always means "no book":

```bash
printf 'SPECIFICATION Spec\nCONSTANTS\n    Works = {"W1","W2"}\n    Openers = {"T1","T2"}\n    FixOpenAtomic = TRUE\n    FixSwitchAtomic = TRUE\n' > /tmp/probe.cfg
cp /tmp/probe.cfg ./TmpProbe.cfg
./run-tlc.sh TmpProbe.cfg -inv 'Quiescent => (active = NONE)'   # MUST be violated
rm -f TmpProbe.cfg
```

A violation means settled sessions with a book are reachable, so the
quiescence-guarded invariants are really being tested. `No error has been
found` here means the config went vacuous.

## How the model maps to the code

`module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt`:

| Model action | Code |
| --- | --- |
| `OpenLock(t, w)` | the `mutex.withLock` block of `open()` at 96-152, ending in `_activeState.value = ReaderSessionState(...)` at 141 |
| `OpenStartCollector(t)` | `startCollectingLocationEvents(workId)` at 154, which cancels `locationCollectorJob` and starts a collector closing over its own `workId` (395-401) |
| `OpenLoad(t)` | `rendererPort.load(assetRoot, initialAnchor)` at 155 |
| `OpenReturn(t)` | returning `ReaderSessionHandle` at 161-165 |
| `SwitchCheck(t, w)` | the guard `if (_activeState.value.workId == workId)` at 219, after the mutex block at 187-217 |
| `SwitchLoad(t)` | `rendererPort.load(assetRoot, convertedAnchor)` at 220 |
| `GoTo` | `goTo()` reading `_activeState.value.workId` at 230 and calling `applyCursorObservation(activeWorkId, anchor)` at 231; that function takes the mutex at 405 and writes progress at 413-421, inside `withContext(ioDispatcher)` |
| `OpenAtomic`, `OpenReturnAtomic`, `SwitchAtomic` | not in the code: the shape of `open()`/`switchPdfSurface()` if their post-lock steps moved inside the `mutex.withLock` block. Used only by `ReaderSessionFixed.cfg` |

Variables: `active` is `_activeState.value.workId`, `rendered` is the work whose
asset root was last passed to `rendererPort.load`, `collector` is the `workId`
the running `locationCollectorJob` captured, `phase`/`target` track each `open()`
call, `switching`/`switchTarget` track each `switchPdfSurface()` call, and
`badWrite` latches the first `goTo()` write made while `active # rendered`.

`Quiescent` means no `open()` and no `switchPdfSurface()` is in flight; every
property except `SwitchGuardHoldsUntilLoad` is stated at quiescence, because
that is when the user sees a settled reader. `GoTo` is enabled only at
quiescence: the model assumes `open()` has returned before a jump tap arrives.
The engine does not enforce that. Only `BookDetailViewModel.kt:145`→`:163`
sequences the two; `ReflowReaderViewModel.kt:202` and `PdfReaderViewModel.kt:113`
call `goTo()` from tap handlers without waiting for `open()`.

## Reading a counterexample

Read every TLC result with the `/statechart` skill: it turns the invariant
violation into its shortest path in plain words. Then translate the state names
back to the code: `OpenLock("T1","W2")` is "the coroutine T1 entered `open()`
and, inside the mutex, wrote `_activeState = W2`", `OpenStartCollector("T1")`
is "T1 then started its collector for W2", `OpenLoad("T1")` is "T1 then loaded
W2 into the renderer". A trace is a real bug only if every step can happen in
the code.

One slot stands for one thread of control, not one object: a trace may show
`phase["T1"] = "LOCKED"` (T1 is inside `open()`) together with
`switching["T1"] = "CHECKED"` (T1 is between the guard and the load of
`switchPdfSurface()`). That is two coroutines on one slot, which the model
allows because a slot is reusable; it is not a claim that one coroutine ran both.

## Tell a real bug from a modeling error

Check these before reporting a finding, because each has bitten this model:

- A pass in a config where no settled session is reachable is vacuous, not a
  proof. Run the quiescence probe above before trusting
  `ReaderSessionFixed.cfg` or a new config.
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
  that lists only it, `-inv <expr>`, or `-continue`.
- If you add an action with an independent `(t, w)` pair, one call can change
  `workId` mid-call. A call's `workId` is fixed at its lock step; later steps
  read `target[t]`.

If the steps replay against the code, it is a bug: name the code lines, state
the harm, and leave the invariant alone.

## Updating the verification

When the covered code changes, update the model **from the code**, then rerun:

- **A post-lock step added, removed or reordered** in `open()` or
  `switchPdfSurface()`: add, remove or reorder the matching action. Keep one
  indivisible step in the code as one action; keep every step outside the
  `mutex.withLock` block separate, so another coroutine can still run between
  them.
- **The mutex now covers a step**: fold that action into `OpenLock`/`SwitchCheck`
  or delete it.
- **A new path that writes progress** (a new caller of `applyCursorObservation`,
  a new writer of `_activeState`) must appear as its own action, or
  `GoToWriteTargetsDisplayedWork` stops covering it.
- **A promise changed on purpose**: change an invariant only with evidence in
  the same change (doc comment, test, changelog, commit message). Record the old
  wording, the new wording and that evidence in the commit message.
- **Bounds**: `Works` is two books and `Openers` is two coroutines, which is the
  smallest set that exposes an interleaving. Raising them only adds states; do
  not lower them.
- **Sync commit**: `ReaderSession.tla` records the commit it was confirmed
  against. Move that line forward only after you have read every change to the
  covered lines since the old commit and confirmed the model still describes
  them, and after `ReaderSessionCore.cfg` and `ReaderSessionFixed.cfg` pass with
  the quiescence probe. If you cannot confirm it, leave the sync commit alone
  and say so.

`ReaderSessionFixed.cfg` exists to show the invariants are satisfiable: if it
ever fails, the fix is wrong or the model itself is broken, not the product.

## What this does not cover

- Progress writes driven by the location collector: `applyCursorObservation` is
  reached from `goTo()` and from the collector at 398-399 with the collector's
  captured `workId`. Only the `goTo()` path is modeled, so a stale collector
  writing its own book's row is outside the check.
- `snapshotProgress`, `mergeRemoteAnnotations`, `deleteAnnotation`,
  `migrateWorkState`, `applyTypography`, `close()`: they take the same mutex
  but no invariant here constrains them.
- Anything about the renderer's own state after `load()`: the model treats
  `rendererPort.load` as one step that succeeds, and the OK book's display is
  asynchronous.
- Three or more concurrent `open()` calls, four-way concurrency (two opens plus
  two switches), and three or more books. Opening the same book twice
  concurrently *is* covered, because `OpenLock` does not restrict the work.
- The `switchPdfSurface` guard at 219 and the `_activeState` copy at 207-208 use
  the same active-work test inside the lock; the model keeps that test out of
  `SwitchCheck`, so only the 219→220 window is modeled.
- Liveness: nothing here says an `open()` eventually returns or that the
  collector eventually fires.
- The rest of `module-reader`, the ViewModels' own session bookkeeping, and
  anything outside Kotlin coroutines (real threads, the WebView).

## Coverage record

- Covered code: `module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt`
  96-152, 154-155, 161-165, 187-217, 219-220, 229-231, 395-401, 404-430.
- Sync commit: `e61e4d99e66774f7e90ccb5561e5c9891d191156` (`ReaderSession.tla` header).
- Confirmed at that commit: `ReaderSessionCore.cfg` passes (19 distinct states,
  depth 8) and `ReaderSessionFixed.cfg` passes (33 distinct states, depth 5),
  both non-vacuous by the probe in "Check that the passes still bite";
  `ReaderSession.cfg` fails on all four invariants over 17,577 distinct states,
  depth 23. The Core pass can still fail: setting `rendered' = NONE` in
  `OpenLoad` reports `ActiveSessionMatchesRenderer`, and setting
  `collector' = NONE` in `OpenStartCollector` reports
  `ActiveSessionMatchesCollector` (both tried on scratch copies, not committed).
- The four failures at the sync commit come from `open()` releasing `mutex`
  before 154-155, `switchPdfSurface()` checking at 219 but loading at 220
  without the mutex, `applyCursorObservation` writing at 413-421 without an
  active-work guard, and `goTo()` reading `_activeState` at 230 outside any
  lock.
