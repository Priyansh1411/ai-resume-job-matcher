// Rules for the Delete Account form, kept free of React, fetch and imports so
// they can be tested on their own. The backend enforces the same rules
// (DeleteAccountRequest, AccountDeletionService): these only stop the form
// from sending a request that would certainly be refused.

/** What must be typed, exactly, to confirm. Same as the backend's. */
export const DELETE_CONFIRMATION_PHRASE = 'DELETE'

/** Shown on the login screen once the account is gone. */
export const ACCOUNT_DELETED_NOTICE =
  'Your account and all its resumes were permanently deleted. You have been logged out.'

export const ACCOUNT_DELETION_NETWORK_ERROR =
  'Could not reach the server, so your account was not confirmed as deleted. Check your connection and try again.'

export type AccountDeletionForm = {
  currentPassword: string
  confirmation: string
}

/** Whether the confirmation is exactly the phrase: no other case, no spaces. */
export function isConfirmationPhrase(confirmation: string): boolean {
  return confirmation === DELETE_CONFIRMATION_PHRASE
}

/** Whether the form may be sent: a password that is not only spaces, and the exact phrase. */
export function canSubmitAccountDeletion(form: AccountDeletionForm, submitting: boolean): boolean {
  return !submitting && form.currentPassword.trim() !== '' && isConfirmationPhrase(form.confirmation)
}

/**
 * The message for a refused deletion, by status (401 is handled before this,
 * as an ended session). 400, 403 and 429 are refused before anything is
 * deleted; a 503 means the deletion's transaction was rolled back, or, very
 * rarely, that its commit could not be confirmed, in which case a retry is
 * answered 401 if the account is in fact gone.
 */
export function describeAccountDeletionFailure(
  status: number,
  serverMessage: string | null,
  retryAfterHeader: string | null = null,
): string {
  switch (status) {
    case 400:
      return serverMessage ?? 'Check the password and confirmation, then try again.'
    case 403:
      return 'The current password is incorrect. Your account was not deleted.'
    case 429: {
      const seconds = retryAfterHeader === null ? Number.NaN : Number.parseInt(retryAfterHeader, 10)
      const wait =
        Number.isFinite(seconds) && seconds > 0
          ? `Please wait ${seconds} second${seconds === 1 ? '' : 's'}`
          : 'Please wait a minute'
      return `Too many password attempts for this account. ${wait} before trying again. Your account was not deleted.`
    }
    case 503:
      return serverMessage ?? 'Your account could not be deleted right now. Please try again shortly.'
    default:
      return 'Could not delete your account. Please try again.'
  }
}
