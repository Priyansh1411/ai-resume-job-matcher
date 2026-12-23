import assert from 'node:assert/strict'
import { test } from 'node:test'

import { createInFlightGuard } from '../src/inFlightGuard.ts'
import type { InFlightGuard } from '../src/inFlightGuard.ts'

// Models App's handleAnalyzeClick: guard, run the request(s), finish. The
// request is a promise the test resolves or rejects by hand, so it controls
// exactly when each run completes.
function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function analyzeHandler(guard: InFlightGuard, request: () => Promise<string>, applied: string[]) {
  return async () => {
    const token = guard.tryStart()
    if (token === null) {
      return
    }
    try {
      const result = await request()
      if (guard.isCurrent(token)) {
        applied.push(result)
      }
    } catch {
      if (guard.isCurrent(token)) {
        applied.push('error')
      }
    } finally {
      guard.finish(token)
    }
  }
}

test('a double click starts only one request', async () => {
  const guard = createInFlightGuard()
  const pending = deferred<string>()
  let requests = 0
  const applied: string[] = []
  const click = analyzeHandler(guard, () => {
    requests += 1
    return pending.promise
  }, applied)

  // Both clicks land before React could re-render the disabled button.
  const first = click()
  const second = click()
  assert.equal(requests, 1)
  assert.equal(guard.isBusy(), true)

  pending.resolve('result-1')
  await Promise.all([first, second])
  assert.deepEqual(applied, ['result-1'])
  assert.equal(guard.isBusy(), false)
})

test('a failed run can be retried', async () => {
  const guard = createInFlightGuard()
  const attempts = [deferred<string>(), deferred<string>()]
  let requests = 0
  const applied: string[] = []
  const click = analyzeHandler(guard, () => attempts[requests++].promise, applied)

  const failing = click()
  attempts[0].reject(new Error('network down'))
  await failing
  assert.equal(guard.isBusy(), false)

  const retry = click()
  attempts[1].resolve('result-2')
  await retry
  assert.equal(requests, 2)
  assert.deepEqual(applied, ['error', 'result-2'])
})

test('a cancelled run cannot overwrite the results of the run that replaced it', async () => {
  const guard = createInFlightGuard()
  const runs = [deferred<string>(), deferred<string>()]
  let requests = 0
  const applied: string[] = []
  const click = analyzeHandler(guard, () => runs[requests++].promise, applied)

  const stale = click()
  guard.cancel() // e.g. a different resume file was chosen mid-upload
  assert.equal(guard.isBusy(), false)
  const fresh = click()
  assert.equal(requests, 2)

  runs[1].resolve('new-file-result')
  await fresh
  // The old request comes back last - and is ignored, success or failure.
  runs[0].resolve('old-file-result')
  await stale

  assert.deepEqual(applied, ['new-file-result'])
  assert.equal(guard.isBusy(), false)
})

test('a stale run finishing does not unlock a run that is still in flight', async () => {
  const guard = createInFlightGuard()
  const staleToken = guard.tryStart()
  assert.notEqual(staleToken, null)
  guard.cancel()
  const currentToken = guard.tryStart()
  assert.notEqual(currentToken, null)

  guard.finish(staleToken as number)

  assert.equal(guard.isBusy(), true)
  assert.equal(guard.tryStart(), null)
  guard.finish(currentToken as number)
  assert.equal(guard.isBusy(), false)
})
