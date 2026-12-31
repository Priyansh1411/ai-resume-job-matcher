import { protectedFetch, UnauthorizedError } from './apiClient'
import { extractErrorMessage } from './apiErrors'
import { ACCOUNT_DELETION_NETWORK_ERROR, describeAccountDeletionFailure } from './accountDeletion'
import type { AccountDeletionForm } from './accountDeletion'

export class AccountDeletionError extends Error {}

/**
 * Permanently deletes the logged-in account (DELETE /api/account). Resolves
 * once the server has confirmed it (204, or any other success). Throws UnauthorizedError if the
 * session has already ended, and AccountDeletionError for anything else; the
 * account is not deleted in those cases, except possibly a network failure
 * after the server received the request, which a retry then reports as an
 * ended session.
 */
export async function deleteAccount(form: AccountDeletionForm): Promise<void> {
  let response: Response
  let data: unknown
  try {
    ;({ response, data } = await protectedFetch('/api/account', {
      method: 'DELETE',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ currentPassword: form.currentPassword, confirmation: form.confirmation }),
    }))
  } catch (err) {
    if (err instanceof UnauthorizedError) {
      throw err
    }
    throw new AccountDeletionError(ACCOUNT_DELETION_NETWORK_ERROR)
  }

  if (!response.ok) {
    throw new AccountDeletionError(
      describeAccountDeletionFailure(response.status, extractErrorMessage(data), response.headers.get('Retry-After')),
    )
  }
}
