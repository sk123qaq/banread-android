-------------------------- MODULE ReaderSession --------------------------
(*
 * TLA+ model of one reader session in BanRead Android: which book and
 * surface mode ("REFLOW" or "PDF") is loaded in the active renderer adapter,
 * which book and mode the location collector is listening for, and which
 * book and mode DefaultReaderEngine reports as active.
 *
 * Source of truth:
 *   module-reader/src/main/kotlin/app/banread/reader/internal/DefaultReaderEngine.kt
 *   Sync commit: ab69d29 (extended for W3-2 dual-adapter mode routing)
 *
 * Since ca325e3 ("serialize DefaultReaderEngine session lifecycle under
 * mutex", #14) each public entry point of the engine runs its whole body
 * inside `mutex.withLock`, and the switch guard and the switch load are in the
 * same lock hold. W3-2 unifies reflowRendererPort and pdfRendererPort inside
 * one DefaultReaderEngine and rebinds locationCollectorJob inside both open()
 * and switchPdfSurface() under `mutex.withLock`, rejecting stale events from
 * the inactive adapter/work. One call is therefore one atomic action here: no
 * other coroutine can run between `targetRenderer.load`, `_activeState` write,
 * and `startCollectingLocationEvents`, or between the switch guard and switch
 * load/collector rebind. That is the shape ReaderSession.cfg describes, and
 * it must PASS.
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
Modes == {"REFLOW", "PDF"}
ModeIds == Modes \cup {NONE}

VARIABLES
    phase,            \* [Openers -> Phases] progress of each in-flight open()
    target,           \* [Openers -> WorkIds] workId each open() call was given
    targetMode,       \* [Openers -> ModeIds] mode each open() call targets
    switching,        \* [Openers -> {"IDLE","CHECKED"}] progress of each switch
    switchTarget,     \* [Openers -> WorkIds] workId each switch was given
    switchTargetMode, \* [Openers -> ModeIds] mode each switch targets
    active,           \* WorkIds - _activeState.value.workId (defaults to NONE)
    activeMode,       \* ModeIds - _activeState.value.mode
    rendered,         \* WorkIds - book the active-mode renderer currently displays
    renderedMode,     \* ModeIds - adapter mode last handed to rendererFor(mode).load
    collector,        \* WorkIds - workId captured by locationCollectorJob
    collectorMode,    \* ModeIds - mode captured by locationCollectorJob
    badWrite          \* BOOLEAN - latched: goTo() recorded a position for a book/mode
                      \* other than the one the renderer displays

vars == <<phase, target, targetMode, switching, switchTarget, switchTargetMode,
          active, activeMode, rendered, renderedMode, collector, collectorMode, badWrite>>

TypeOK ==
    /\ phase \in [Openers -> Phases]
    /\ target \in [Openers -> WorkIds]
    /\ targetMode \in [Openers -> ModeIds]
    /\ switching \in [Openers -> {"IDLE", "CHECKED"}]
    /\ switchTarget \in [Openers -> WorkIds]
    /\ switchTargetMode \in [Openers -> ModeIds]
    /\ active \in WorkIds
    /\ activeMode \in ModeIds
    /\ rendered \in WorkIds
    /\ renderedMode \in ModeIds
    /\ collector \in WorkIds
    /\ collectorMode \in ModeIds
    /\ badWrite \in BOOLEAN

Init ==
    /\ phase = [t \in Openers |-> "IDLE"]
    /\ target = [t \in Openers |-> NONE]
    /\ targetMode = [t \in Openers |-> NONE]
    /\ switching = [t \in Openers |-> "IDLE"]
    /\ switchTarget = [t \in Openers |-> NONE]
    /\ switchTargetMode = [t \in Openers |-> NONE]
    /\ active = NONE
    /\ activeMode = NONE
    /\ rendered = NONE
    /\ renderedMode = NONE
    /\ collector = NONE
    /\ collectorMode = NONE
    /\ badWrite = FALSE

(* ---------------------------------------------------------------------------
 * open(): the whole body is inside `mutex.withLock` and routes to
 * `targetRenderer = rendererFor(effectiveMode)`. In one lock hold it flushes
 * pending writes, loads `targetRenderer`, initializes progress if missing,
 * updates `_activeState` (`workId`, `mode`), rebinds `locationCollectorJob`
 * to `(workId, effectiveMode, targetRenderer)`, pushes styles, and renders
 * decorations on `targetRenderer`.
 * -------------------------------------------------------------------------- *)
Open(t, w, m) ==
    /\ ~Unlocked
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ targetMode' = [targetMode EXCEPT ![t] = m]
    /\ active' = w
    /\ activeMode' = m
    /\ rendered' = w
    /\ renderedMode' = m
    /\ collector' = w
    /\ collectorMode' = m
    /\ UNCHANGED <<phase, switching, switchTarget, switchTargetMode, badWrite>>

(* Pre-ca325e3 unlocked shape of open(). Used only by ReaderSessionUnlocked.cfg. *)
OpenUnlockedLock(t, w, m) ==
    /\ Unlocked
    /\ phase[t] = "IDLE"
    /\ target' = [target EXCEPT ![t] = w]
    /\ targetMode' = [targetMode EXCEPT ![t] = m]
    /\ active' = w
    /\ activeMode' = m
    /\ phase' = [phase EXCEPT ![t] = "LOCKED"]
    /\ UNCHANGED <<switching, switchTarget, switchTargetMode,
                  rendered, renderedMode, collector, collectorMode, badWrite>>

OpenUnlockedCollector(t) ==
    /\ Unlocked
    /\ phase[t] = "LOCKED"
    /\ collector' = target[t]
    /\ collectorMode' = targetMode[t]
    /\ phase' = [phase EXCEPT ![t] = "COLLECTING"]
    /\ UNCHANGED <<target, targetMode, switching, switchTarget, switchTargetMode,
                  active, activeMode, rendered, renderedMode, badWrite>>

OpenUnlockedLoad(t) ==
    /\ Unlocked
    /\ phase[t] = "COLLECTING"
    /\ rendered' = target[t]
    /\ renderedMode' = targetMode[t]
    /\ phase' = [phase EXCEPT ![t] = "LOADED"]
    /\ UNCHANGED <<target, targetMode, switching, switchTarget, switchTargetMode,
                  active, activeMode, collector, collectorMode, badWrite>>

OpenUnlockedReturn(t) ==
    /\ Unlocked
    /\ phase[t] = "LOADED"
    /\ phase' = [phase EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<target, targetMode, switching, switchTarget, switchTargetMode,
                  active, activeMode, rendered, renderedMode, collector, collectorMode, badWrite>>

(* ---------------------------------------------------------------------------
 * switchPdfSurface(): inside one `mutex.withLock`, checks `isActive =
 * (_activeState.value.workId == workId)` and when TRUE loads `targetRenderer =
 * rendererFor(targetMode)`, updates `_activeState.mode`, rebinds
 * `locationCollectorJob` to `(workId, targetMode, targetRenderer)`, persists
 * progress, and pushes styles/decorations.
 * -------------------------------------------------------------------------- *)
Switch(t, w, m) ==
    /\ ~Unlocked
    /\ active = w
    /\ activeMode' = m
    /\ rendered' = w
    /\ renderedMode' = m
    /\ collector' = w
    /\ collectorMode' = m
    /\ UNCHANGED <<phase, target, targetMode, switching, switchTarget, switchTargetMode,
                  active, badWrite>>

(* Pre-ca325e3 unlocked shape of switchPdfSurface(). Used only by ReaderSessionUnlocked.cfg. *)
SwitchUnlockedCheck(t, w, m) ==
    /\ Unlocked
    /\ switching[t] = "IDLE"
    /\ active = w
    /\ switchTarget' = [switchTarget EXCEPT ![t] = w]
    /\ switchTargetMode' = [switchTargetMode EXCEPT ![t] = m]
    /\ switching' = [switching EXCEPT ![t] = "CHECKED"]
    /\ UNCHANGED <<phase, target, targetMode, active, activeMode,
                  rendered, renderedMode, collector, collectorMode, badWrite>>

SwitchUnlockedLoad(t) ==
    /\ Unlocked
    /\ switching[t] = "CHECKED"
    /\ rendered' = switchTarget[t]
    /\ renderedMode' = switchTargetMode[t]
    /\ switching' = [switching EXCEPT ![t] = "IDLE"]
    /\ UNCHANGED <<phase, target, targetMode, switchTarget, switchTargetMode,
                  active, activeMode, collector, collectorMode, badWrite>>

Quiescent ==
    /\ \A t \in Openers : phase[t] = "IDLE"
    /\ \A t \in Openers : switching[t] = "IDLE"

(* ---------------------------------------------------------------------------
 * goTo(): reads `_activeState.value` (`workId`, `mode`), routes navigation to
 * `rendererFor(mode)`, and records cursor via `applyCursorObservationLocked`
 * inside one `mutex.withLock`. Latches `badWrite` if active book or mode
 * disagrees with the rendered book or mode.
 * -------------------------------------------------------------------------- *)
GoTo ==
    /\ Quiescent
    /\ active # NONE
    /\ badWrite' = (badWrite \/ (active # rendered) \/ (activeMode # renderedMode))
    /\ UNCHANGED <<phase, target, targetMode, switching, switchTarget, switchTargetMode,
                  active, activeMode, rendered, renderedMode, collector, collectorMode>>

Next ==
    \/ \E t \in Openers, w \in Works, m \in Modes : Open(t, w, m)
    \/ \E t \in Openers, w \in Works, m \in Modes : OpenUnlockedLock(t, w, m)
    \/ \E t \in Openers : OpenUnlockedCollector(t)
    \/ \E t \in Openers : OpenUnlockedLoad(t)
    \/ \E t \in Openers : OpenUnlockedReturn(t)
    \/ \E t \in Openers, w \in Works, m \in Modes : Switch(t, w, m)
    \/ \E t \in Openers, w \in Works, m \in Modes : SwitchUnlockedCheck(t, w, m)
    \/ \E t \in Openers : SwitchUnlockedLoad(t)
    \/ GoTo

Spec == Init /\ [][Next]_vars

(* Property 1: once settled, both active workId and active mode match the renderer. *)
ActiveSessionMatchesRenderer ==
    Quiescent => /\ active = rendered
                 /\ activeMode = renderedMode

(* Property 2: once settled, both active workId and active mode match the collector. *)
ActiveSessionMatchesCollector ==
    Quiescent => /\ active = collector
                 /\ activeMode = collectorMode

(* Property 3: after switchPdfSurface() passes its active-work guard, active does not change before load. *)
SwitchGuardHoldsUntilLoad ==
    \A t \in Openers : switching[t] = "CHECKED" => active = switchTarget[t]

(* Property 4: goTo() records a position only for the book and mode currently rendered. *)
GoToWriteTargetsDisplayedWork ==
    ~badWrite

=============================================================================
