import { z } from 'zod'

import { ApiError } from './api.js'

export const emailField = z
  .string()
  .trim()
  .min(1, 'Enter your email address.')
  .pipe(z.email('Enter a valid email address.'))

export const newPasswordField = z
  .string()
  .min(12, 'Use at least 12 characters.')
  .max(128, 'Use 128 characters or fewer.')

/**
 * Shows the server's field errors next to the matching inputs. Returns a message for the
 * whole form when the error is not about particular fields.
 */
export function applyServerErrors(error, setError) {
  if (error instanceof ApiError && error.fieldErrors.length > 0) {
    for (const { field, message } of error.fieldErrors) setError(field, { type: 'server', message })
    return null
  }
  return error?.message ?? 'Something went wrong. Please try again.'
}
