-------------------------- MODULE ReaderSession --------------------------
(*
 * TLA+ model of one reader session in BanRead Android: which book is loaded
 * in the renderer, which book the location collector is listening for, and
 * which book DefaultReaderEngine reports as active.
 *
 * Source of truth:
 *   module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt
 *   Sync commit: ab69d29
 *
 * Since ca325e3 ("serialize DefaultReaderEngine session lifecycle under
 * mutex", #14) each public entry point of the engine runs its whole body
 * inside `mutex.withLock`, and the switch guard and the switch load are in the
 * same lock hold. One call is therefore one atomic action here: no other
 * coroutine can run between `rendererPort.load` and the `_activeState` write,
 * or between the switch guard and the switch load. That is the shape
 * ReaderSession.cfg describes, and it must PASS.
 *
 * CONSTANT Unlocked = TRUE turns those actions back into their pre-ca325e3
 * shape, where the load, the collector start, and the switch load ran after
 * the mutex was released. ReaderSessionUnlocked.cfg is the negative control:
 * the four invariants must fail there, which is what proves they still bite.
 * Unlocked = TRUE does not describe any commit; it describes the defect shape
 * ca325e3 removed, and it is kept so the invariants keep a reachable failure.
 *)
EXTENDS Integers, TLC

CONSTANTS
    Works,      \* books the user can open, e.g. {"W1", "W2"}
    Openers,    \* concurrent callers of open()/switchPdfSurface()/goTo()
    Unlocked    \* TRUE: pre-ca325e3 shape, post-lock steps outside the mutex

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
    badWrite      \* BOOLEAN - latched: goTo() recorded a position for a book
                  \* other than the one the renderer displays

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

(* ---------------------------------------------------------------------------
 * open(): in the code as it is, the whole body is inside `mutex.withLock`
 * (115-182) and the call completes before the mutex is released. In one lock
 * hold it does:
 *   116      flushPendingProgressInternal()   (writes deferred positions)
 *   153      rendererPort.load(assetRoot, resolvedInitial)
 *   154-165  dao.upsertProgress(...)        (initial row when saved == null)
 *   166-170  _activeState.value = ReaderSessionState(workId = workId, ...)
 *   171      startCollectingLocationEvents(workId)
 *   172      pushStylesToRendererLocked()
 *   173-175  rendererPort.renderDecorations(existingNotes.filterNotBookmarks())
 * Because all of that is serialized, it is a single action here. The code
 * loads before it writes `_activeState` (comment at 152: "Load before mutating
 * _activeState or replacing locationCollectorJob so cancellation/failure
 * leaves no torn state"); atomically the order does not matter for the
 * invariants below, which only compare the three books once the call settles.
 * -------------------------------------------------------------------------- *)
Open(t, w) ==
    /\ ~Unlocked
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ active' = w
    /\ rendered' = w
    /\ collector' = w
    /\ UNCHANGED <<phase, switching, switchTarget, badWrite>>

(* The pre-ca325e3 shape of open(): the mutex block wrote `_activeState` and
 * released the lock (old lines 96-152, `_activeState` at 141); the collector
 * start and the load then ran outside it. Enabled only when Unlocked = TRUE.
 * Used by ReaderSessionUnlocked.cfg, never by the configs that describe the
 * current code. *)
OpenUnlockedLock(t, w) ==
    /\ Unlocked
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ active' = w
    /\ phase' = [phase EXCEPT ![t] = "LOCKED"]
    /\ UNCHANGED <<switching, switchTarget, rendered, collector, badWrite>>

(* Pre-fix: `startCollectingLocationEvents(workId)`, which cancels the old job
 * and starts one that closes over its own workId (610-617), ran unlocked. *)
OpenUnlockedCollector(t) ==
    /\ Unlocked
    /\ phase[t] = "LOCKED"
    /\ collector' = target[t]
    /\ phase' = [phase EXCEPT ![t] = "COLLECTING"]
    /\ UNCHANGED <<target, switching, switchTarget, active, rendered, badWrite>>

(* Pre-fix: `rendererPort.load(assetRoot, initialAnchor)` ran unlocked. *)
OpenUnlockedLoad(t) ==
    /\ Unlocked
    /\ phase[t] = "COLLECTING"
    /\ rendered' = target[t]
    /\ phase' = [phase EXCEPT ![t] = "LOADED"]
    /\ UNCHANGED <<target, switching, switchTarget, active, collector, badWrite>>

(* Pre-fix: open() returned its handle after the unlocked steps. *)
OpenUnlockedReturn(t) ==
    /\ Unlocked
    /\ phase[t] = "LOADED"
    /\ phase' = [phase EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<target, switching, switchTarget,
                  active, rendered, collector, badWrite>>

(* ---------------------------------------------------------------------------
 * switchPdfSurface(): the guard, the load and the `_activeState` copy all run
 * inside one `mutex.withLock` (204-251). It reads `isActive = _activeState
 * .value.workId == workId` at 207 and, only when that is TRUE, calls
 * `rendererPort.load` at 220, copies the new mode/cursor into `_activeState`
 * at 221-224, persists progress at 225-234, and pushes styles/decorations at
 * 235-238. So a switch can only render the book it was given while that book
 * is the active one, and nothing can change `active` between the test and the
 * load. Modeled as one action, and only for the active-book branch; the
 * non-active branch (239-249) only writes that book's progress row and touches
 * nothing the invariants compare.
 * -------------------------------------------------------------------------- *)
Switch(t, w) ==
    /\ ~Unlocked
    /\ active = w
    /\ rendered' = w
    /\ UNCHANGED <<phase, target, switching, switchTarget,
                  active, collector, badWrite>>

(* Pre-ca325e3 shape: the guard at old line 219 read `_activeState` after the
 * mutex block, and the load at old line 220 ran outside it, so another
 * coroutine could change `active` in between. Enabled only when
 * Unlocked = TRUE. *)
SwitchUnlockedCheck(t, w) ==
    /\ Unlocked
    /\ switching[t] = "IDLE"
    /\ active = w
    /\ switchTarget' = [switchTarget EXCEPT ![t] = w]
    /\ switching' = [switching EXCEPT ![t] = "CHECKED"]
    /\ UNCHANGED <<phase, target, active, rendered, collector, badWrite>>

SwitchUnlockedLoad(t) ==
    /\ Unlocked
    /\ switching[t] = "CHECKED"
    /\ rendered' = switchTarget[t]
    /\ switching' = [switching EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<phase, target, switchTarget, active, collector, badWrite>>

Quiescent ==
    /\ \A t \in Openers : phase[t] = "IDLE"
    /\ \A t \in Openers : switching[t] = "IDLE"

(* ---------------------------------------------------------------------------
 * goTo(): the read of `_activeState.value.workId` (257), the renderer
 * navigation (258-262) and `applyCursorObservationLocked(activeWorkId,
 * anchor)` (263) all run inside one `mutex.withLock` (256-264). The anchor
 * describes a position in the book the user is looking at, that is, the book
 * last handed to `rendererPort.load` (`rendered`); the row it is written to is
 * the book named `active`. When those disagree the position of one book lands
 * in another book's row.
 *
 * The write is deferred now: `applyCursorObservationLocked` (625-633) returns
 * unless `active` still names the caller's book (627), updates the in-memory
 * cursor (629-631), and schedules `scheduleDebouncedProgressPersist` (635-661);
 * the SQLite row is written later by `flushWorkProgress` (677-702). Row and
 * anchor are fixed when the write is scheduled, keyed by the same work id, so
 * latching `badWrite` here still covers the deferred write.
 *
 * Assumption (not enforced by the engine): open() has returned before goTo()
 * runs. BookDetailViewModel.kt (340->341, 366->367, 386->387) and
 * PdfReaderViewModel.kt (onSurfaceRecreated: 285->288) sequence the two;
 * ReflowReaderViewModel.kt (513, 553, 568, 637, 1004, 1016) and
 * CompanionViewModel.kt (934) goTo() handlers are not gated by open().
 * goTo() now blocks on the same mutex as open(), so a jump tap that arrives
 * mid-open waits for the load instead of racing it; the assumption is kept so
 * the model still describes the settled-state write.
 *
 * Only goTo()'s write is modeled. Progress writes driven by the location
 * collector (619-623 -> 625-633) are not.
 * -------------------------------------------------------------------------- *)
GoTo ==
    /\ Quiescent
    /\ active # NONE
    /\ badWrite' = (badWrite \/ (active # rendered))
    /\ UNCHANGED <<phase, target, switching, switchTarget, active, rendered, collector>>

Next ==
    \/ \E t \in Openers, w \in Works : Open(t, w)
    \/ \E t \in Openers, w \in Works : OpenUnlockedLock(t, w)
    \/ \E t \in Openers : OpenUnlockedCollector(t)
    \/ \E t \in Openers : OpenUnlockedLoad(t)
    \/ \E t \in Openers : OpenUnlockedReturn(t)
    \/ \E t \in Openers, w \in Works : Switch(t, w)
    \/ \E t \in Openers, w \in Works : SwitchUnlockedCheck(t, w)
    \/ \E t \in Openers : SwitchUnlockedLoad(t)
    \/ GoTo

Spec == Init /\ [][Next]_vars

(* Property 1: once every in-flight open() and switch has settled, the book the
 * renderer displays is the book the engine calls active. *)
ActiveSessionMatchesRenderer ==
    Quiescent => active = rendered

(* Property 2: once every in-flight open() has settled, the location collector
 * listens for the book the engine calls active. The collector started at 171
 * closes over the work id written to `_activeState` at 166 in the same lock
 * hold, and its writes re-check `active` at 627, so a stale collector drops
 * its observation instead of recording it. *)
ActiveSessionMatchesCollector ==
    Quiescent => active = collector

(* Property 3: after switchPdfSurface() has passed its active-work guard, the
 * engine's active book does not change before the load runs. In the code as
 * it is the guard (207) and the load (220) are in one lock hold, so this holds
 * by construction; it is the regression guard for the Unlocked shape, where
 * the two steps were at old lines 219 and 220. *)
SwitchGuardHoldsUntilLoad ==
    \A t \in Openers : switching[t] = "CHECKED" => active = switchTarget[t]

(* Property 4: goTo() records a position for a book only while that book is
 * the one handed to the renderer — no book's position lands in another book's
 * row. *)
GoToWriteTargetsDisplayedWork ==
    ~badWrite

=============================================================================
