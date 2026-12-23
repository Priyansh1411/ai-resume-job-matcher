/**
 * Serializes a multi-step async action (Analyze Match: upload -> profile ->
 * match; or Generate AI Analysis) so it can't be started twice at once, and
 * lets a superseded run notice that its results are stale.
 *
 * Disabling the button alone isn't enough: React applies the state change that
 * disables it on the next render, so two clicks dispatched before that render
 * (a fast double-click, or Enter held on a focused button) would both start a
 * request - each uploading the resume again. This guard is synchronous, so the
 * second call is refused immediately.
 *
 * Each run gets a token. cancel() (new file chosen, logged out) invalidates
 * the current token: the old run keeps going until its request returns, but
 * isCurrent(token) is then false, so it must discard its results instead of
 * overwriting newer state. A new run may start right after cancel().
 */
export type InFlightGuard = {
  /** Starts a run and returns its token, or null if one is already running. */
  tryStart(): number | null
  /** Whether `token` still belongs to the latest, uncancelled run. */
  isCurrent(token: number): boolean
  /** Marks the run finished (success, failure or early return). Stale tokens are ignored. */
  finish(token: number): void
  /** Invalidates the running run, if any, and allows a new one. */
  cancel(): void
  isBusy(): boolean
}

export function createInFlightGuard(): InFlightGuard {
  let generation = 0
  let busy = false
  return {
    tryStart() {
      if (busy) {
        return null
      }
      busy = true
      generation += 1
      return generation
    },
    isCurrent(token) {
      return token === generation
    },
    finish(token) {
      if (token === generation) {
        busy = false
      }
    },
    cancel() {
      generation += 1
      busy = false
    },
    isBusy() {
      return busy
    },
  }
}
