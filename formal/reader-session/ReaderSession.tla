-------------------------- MODULE ReaderSession --------------------------
(*
 * TLA+ model of one reader session in BanRead Android: which book is loaded
 * in the renderer, which book the location collector is listening for, and
 * which book DefaultReaderEngine reports as active.
 *
 * Source of truth:
 *   module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt
 *   Sync commit: e61e4d99e66774f7e90ccb5561e5c9891d191156
 *
 * Every action below names the lines of DefaultReaderEngine.kt it models.
 * One indivisible step in the code is one action here; a step that runs
 * outside `mutex.withLock` is its own action, so another coroutine can run
 * between it and its neighbours, exactly as in the real engine.
 *
 * Constants FixOpenAtomic and FixSwitchAtomic exist only to show that the
 * invariants are satisfiable: set them to TRUE to model open() and
 * switchPdfSurface() holding the lock across their post-lock steps. Each
 * switched-on fix keeps its own return step (OpenReturnAtomic), so a settled
 * session can still be reached and the quiescence guards stay meaningful.
 * ReaderSession.cfg leaves both FALSE and describes the code as it is.
 *)
EXTENDS Integers, TLC

CONSTANTS
    Works,          \* books the user can open, e.g. {"W1", "W2"}
    Openers,        \* concurrent callers of open()/switchPdfSurface()
    FixOpenAtomic,  \* TRUE: open() runs its post-lock steps inside the lock
    FixSwitchAtomic \* TRUE: switchPdfSurface() runs its load inside the lock

NONE == "NONE"
Phases == {"IDLE", "LOCKED", "COLLECTING", "LOADED"}
WorkIds == Works \cup {NONE}

VARIABLES
    phase,        \* [Openers -> Phases] progress of each in-flight open()
    target,       \* [Openers -> WorkIds] workId each open() call was given
    switching,    \* [Openers -> {"IDLE","CHECKED"}] progress of each switch
    switchTarget, \* [Openers -> WorkIds] workId each switch was given
    active,       \* WorkIds - _activeState.value.workId (defaults to NONE)
    rendered,     \* WorkIds - book the renderer currently displays
    collector,    \* WorkIds - workId captured by locationCollectorJob
    badWrite      \* BOOLEAN - latched: goTo() wrote progress while the book
                  \* it wrote was not the book it was displaying

vars == <<phase, target, switching, switchTarget,
          active, rendered, collector, badWrite>>

TypeOK ==
    /\ phase \in [Openers -> Phases]
    /\ target \in [Openers -> WorkIds]
    /\ switching \in [Openers -> {"IDLE", "CHECKED"}]
    /\ switchTarget \in [Openers -> WorkIds]
    /\ active \in WorkIds
    /\ rendered \in WorkIds
    /\ collector \in WorkIds
    /\ badWrite \in BOOLEAN

Init ==
    /\ phase = [t \in Openers |-> "IDLE"]
    /\ target = [t \in Openers |-> NONE]
    /\ switching = [t \in Openers |-> "IDLE"]
    /\ switchTarget = [t \in Openers |-> NONE]
    /\ active = NONE
    /\ rendered = NONE
    /\ collector = NONE
    /\ badWrite = FALSE

(* open(): the `mutex.withLock` block at lines 96-152 reads the saved cursor,
 * resolves the initial anchor and writes `_activeState.value = ReaderSessionState(
 * workId = workId, ...)` at line 141. Everything in that block is serialized,
 * so it is one atomic action here. *)
OpenLock(t, w) ==
    /\ ~FixOpenAtomic
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ active' = w
    /\ phase' = [phase EXCEPT ![t] = "LOCKED"]
    /\ UNCHANGED <<switching, switchTarget, rendered, collector, badWrite>>

(* open(): `startCollectingLocationEvents(workId)` at line 154 runs after the
 * mutex is released. It cancels locationCollectorJob and starts a new collector
 * that closes over its own workId (lines 395-401). *)
OpenStartCollector(t) ==
    /\ ~FixOpenAtomic
    /\ phase[t] = "LOCKED"
    /\ collector' = target[t]
    /\ phase' = [phase EXCEPT ![t] = "COLLECTING"]
    /\ UNCHANGED <<target, switching, switchTarget, active, rendered, badWrite>>

(* open(): `rendererPort.load(assetRoot, initialAnchor)` at line 155, also
 * after the mutex is released, loads the asset root of its own workId. *)
OpenLoad(t) ==
    /\ ~FixOpenAtomic
    /\ phase[t] = "COLLECTING"
    /\ rendered' = target[t]
    /\ phase' = [phase EXCEPT ![t] = "LOADED"]
    /\ UNCHANGED <<target, switching, switchTarget, active, collector, badWrite>>

(* open() returns ReaderSessionHandle (lines 161-165). *)
OpenReturn(t) ==
    /\ ~FixOpenAtomic
    /\ phase[t] = "LOADED"
    /\ phase' = [phase EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<target, switching, switchTarget,
                  active, rendered, collector, badWrite>>

(* The same three steps as one atomic action: the shape of open() if
 * startCollectingLocationEvents() and rendererPort.load() moved inside the
 * mutex block. Used only by ReaderSessionFixed.cfg. *)
OpenAtomic(t, w) ==
    /\ FixOpenAtomic
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ active' = w
    /\ collector' = w
    /\ rendered' = w
    /\ phase' = [phase EXCEPT ![t] = "LOADED"]
    /\ UNCHANGED <<switching, switchTarget, badWrite>>

(* open() returns, with the fixed shape. Without this step a fixed open()
 * would stay "LOADED" forever, Quiescent would never hold again, and every
 * quiescence invariant would pass without ever being exercised. *)
OpenReturnAtomic(t) ==
    /\ FixOpenAtomic
    /\ phase[t] = "LOADED"
    /\ phase' = [phase EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<target, switching, switchTarget,
                  active, rendered, collector, badWrite>>

Quiescent ==
    /\ \A t \in Openers : phase[t] = "IDLE"
    /\ \A t \in Openers : switching[t] = "IDLE"

(* switchPdfSurface(): its `mutex.withLock` block spans lines 187-217. The
 * check at line 219 reads `_activeState.value.workId == workId` without the
 * mutex, and line 220 calls `rendererPort.load(...)`. The guard and the load
 * are two actions, because nothing serializes them. *)
SwitchCheck(t, w) ==
    /\ ~FixSwitchAtomic
    /\ switching[t] = "IDLE"
    /\ active = w
    /\ switchTarget' = [switchTarget EXCEPT ![t] = w]
    /\ switching' = [switching EXCEPT ![t] = "CHECKED"]
    /\ UNCHANGED <<phase, target, active, rendered, collector, badWrite>>

SwitchLoad(t) ==
    /\ ~FixSwitchAtomic
    /\ switching[t] = "CHECKED"
    /\ rendered' = switchTarget[t]
    /\ switching' = [switching EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<phase, target, switchTarget, active, collector, badWrite>>

(* Guard and load as one atomic action: the shape of switchPdfSurface() if the
 * load moved inside the mutex block. Used only by ReaderSessionFixed.cfg. *)
SwitchAtomic(t, w) ==
    /\ FixSwitchAtomic
    /\ switching[t] = "IDLE"
    /\ active = w
    /\ rendered' = w
    /\ UNCHANGED <<phase, target, switching, switchTarget, active, collector, badWrite>>

(* goTo(): line 230 reads `_activeState.value.workId`, then line 231 calls
 * applyCursorObservation(activeWorkId, anchor), which writes that book's
 * progress row with the anchor it was given (lines 404-430). The anchor
 * describes a position in the book the user is looking at, that is, the book
 * last handed to rendererPort.load (`rendered`); when `active` and `rendered`
 * disagree the write puts one book's position into another book's row.
 *
 * Assumption (not enforced by the engine): open() has returned before goTo()
 * runs. Only BookDetailViewModel.kt:145->:163 sequences the two; jump taps
 * (ReflowReaderViewModel.kt:202, PdfReaderViewModel.kt:113) are not gated.
 *
 * Only goTo()'s write is modeled. Progress writes driven by the location
 * collector (DefaultReaderEngine.kt:398-399 -> 413-421) are not. *)
GoTo ==
    /\ Quiescent
    /\ active # NONE
    /\ badWrite' = (badWrite \/ (active # rendered))
    /\ UNCHANGED <<phase, target, switching, switchTarget, active, rendered, collector>>

Next ==
    \/ \E t \in Openers, w \in Works : OpenLock(t, w)
    \/ \E t \in Openers : OpenStartCollector(t)
    \/ \E t \in Openers : OpenLoad(t)
    \/ \E t \in Openers : OpenReturn(t)
    \/ \E t \in Openers : OpenReturnAtomic(t)
    \/ \E t \in Openers, w \in Works : OpenAtomic(t, w)
    \/ \E t \in Openers, w \in Works : SwitchCheck(t, w)
    \/ \E t \in Openers : SwitchLoad(t)
    \/ \E t \in Openers, w \in Works : SwitchAtomic(t, w)
    \/ GoTo

Spec == Init /\ [][Next]_vars

(* Property 1: once every in-flight open() and switch has settled, the book the
 * renderer displays is the book the engine calls active. *)
ActiveSessionMatchesRenderer ==
    Quiescent => active = rendered

(* Property 2: once every in-flight open() has settled, the location collector
 * listens for the book the engine calls active. *)
ActiveSessionMatchesCollector ==
    Quiescent => active = collector

(* Property 4: after switchPdfSurface() has passed the active-work guard at
 * line 219, the engine's active book does not change before the load at
 * line 220 runs. *)
SwitchGuardHoldsUntilLoad ==
    \A t \in Openers : switching[t] = "CHECKED" => active = switchTarget[t]

(* Property 3: goTo() writes progress for a book only while that book is the
 * one handed to the renderer — no book's position lands in another book's
 * row. *)
GoToWriteTargetsDisplayedWork ==
    ~badWrite

=============================================================================
