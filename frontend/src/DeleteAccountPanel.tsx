import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { UnauthorizedError } from './apiClient'
import { AccountDeletionError, deleteAccount } from './accountApi'
import { canSubmitAccountDeletion, DELETE_CONFIRMATION_PHRASE } from './accountDeletion'
import { createInFlightGuard } from './inFlightGuard'

type DeleteAccountPanelProps = {
  /** True while an upload or analysis is running, so it can't race the deletion. */
  actionsDisabled: boolean
  onUnauthorized: () => void
  /** Called once the server has confirmed the deletion. */
  onDeleted: () => void
}

function DeleteAccountPanel({ actionsDisabled, onUnauthorized, onDeleted }: DeleteAccountPanelProps) {
  const [isOpen, setIsOpen] = useState(false)
  const [currentPassword, setCurrentPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [isDeleting, setIsDeleting] = useState(false)
  const [errorMessage, setErrorMessage] = useState<string | null>(null)
  const [guard] = useState(createInFlightGuard)
  const passwordInputRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    if (isOpen) {
      passwordInputRef.current?.focus()
    }
  }, [isOpen])

  // Back to the (cleared) password field after a refusal - once the request
  // has ended, since a disabled input can't take focus.
  useEffect(() => {
    if (errorMessage && !isDeleting) {
      passwordInputRef.current?.focus()
    }
  }, [errorMessage, isDeleting])

  const form = { currentPassword, confirmation }
  const canSubmit = canSubmitAccountDeletion(form, isDeleting) && !actionsDisabled

  function close() {
    setIsOpen(false)
    setCurrentPassword('')
    setConfirmation('')
    setErrorMessage(null)
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSubmit) {
      return
    }
    const token = guard.tryStart()
    if (token === null) {
      return
    }
    setIsDeleting(true)
    setErrorMessage(null)
    try {
      await deleteAccount(form)
      // The parent unmounts this panel; nothing else to update here.
      onDeleted()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        onUnauthorized()
        return
      }
      setErrorMessage(
        err instanceof AccountDeletionError ? err.message : 'Could not delete your account. Please try again.',
      )
      // Don't keep a password that was just refused (or sent) in the form.
      setCurrentPassword('')
    } finally {
      guard.finish(token)
      setIsDeleting(false)
    }
  }

  return (
    <section className="library account-deletion" aria-labelledby="account-deletion-title">
      <div className="library__header">
        <h2 id="account-deletion-title" className="library__title">
          Delete Account
        </h2>
        {!isOpen && (
          <button
            type="button"
            className="btn btn--secondary"
            onClick={() => setIsOpen(true)}
            disabled={actionsDisabled}
          >
            Delete Account...
          </button>
        )}
      </div>

      <p className="account-deletion__text">
        Permanently deletes your account, every resume saved in it with their extracted text,
        details and skills, and logs out every device where you are logged in.
      </p>

      {isOpen && (
        <form className="account-deletion__form" onSubmit={handleSubmit} aria-describedby="account-deletion-warning">
          <p id="account-deletion-warning" className="library__confirm-text account-deletion__warning">
            This can&apos;t be undone: nothing can be recovered afterwards. You need your current
            password; there is no password reset.
          </p>

          <label className="account-deletion__label" htmlFor="account-deletion-password">
            Current password
          </label>
          <input
            ref={passwordInputRef}
            id="account-deletion-password"
            className="text-input"
            type="password"
            autoComplete="current-password"
            required
            value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)}
            disabled={isDeleting}
          />

          <label className="account-deletion__label" htmlFor="account-deletion-confirmation">
            Type {DELETE_CONFIRMATION_PHRASE} to confirm
          </label>
          <input
            id="account-deletion-confirmation"
            className="text-input"
            type="text"
            autoComplete="off"
            autoCapitalize="characters"
            spellCheck={false}
            required
            value={confirmation}
            onChange={(event) => setConfirmation(event.target.value)}
            disabled={isDeleting}
          />

          {errorMessage && (
            <p className="library__notice library__notice--error" role="alert">
              {errorMessage}
            </p>
          )}

          <div className="library__confirm">
            <button type="submit" className="btn btn--danger" disabled={!canSubmit} aria-busy={isDeleting}>
              {isDeleting ? 'Deleting...' : 'Permanently Delete Account'}
            </button>
            <button type="button" className="btn btn--secondary" onClick={close} disabled={isDeleting}>
              Cancel
            </button>
          </div>
        </form>
      )}
    </section>
  )
}

export default DeleteAccountPanel
