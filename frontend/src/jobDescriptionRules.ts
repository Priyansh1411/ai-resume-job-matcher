/**
 * The job description limits, shared by JobDescriptionCard and App. The
 * backend enforces the same rules (JobDescriptionTextValidator): the minimum
 * on trimmed length with JavaScript's trim(), the maximum on the untrimmed
 * value.length - both in UTF-16 code units, which is what String.length and
 * the textarea's maxLength count.
 */
export const MIN_JOB_DESCRIPTION_CHARACTERS = 100
export const MAX_JOB_DESCRIPTION_CHARACTERS = 5000

export function isJobDescriptionValid(value: string): boolean {
  return (
    value.trim().length >= MIN_JOB_DESCRIPTION_CHARACTERS &&
    value.length <= MAX_JOB_DESCRIPTION_CHARACTERS
  )
}

export function isJobDescriptionTooShort(value: string): boolean {
  return value.length > 0 && value.trim().length < MIN_JOB_DESCRIPTION_CHARACTERS
}
