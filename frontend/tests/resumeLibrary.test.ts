import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  describeProcessingStatus,
  describeTruncation,
  formatFileSize,
  formatUploadedAt,
  isResumeList,
  withoutResume,
} from '../src/resumeLibrary.ts'
import type { ResumeList } from '../src/resumeLibrary.ts'

const item = (id: string) => ({
  id,
  originalFilename: `${id}.pdf`,
  contentType: 'application/pdf',
  fileSizeBytes: 2048,
  processingStatus: 'COMPLETED',
  uploadedAt: '2026-12-01T10:15:30Z',
})

test('accepts the backend list shape, including a null upload time', () => {
  assert.equal(isResumeList({ resumes: [item('a'), { ...item('b'), uploadedAt: null }], totalCount: 2, limit: 100 }), true)
  assert.equal(isResumeList({ resumes: [], totalCount: 0, limit: 100 }), true)
})

test('rejects anything else', () => {
  assert.equal(isResumeList(null), false)
  assert.equal(isResumeList([]), false)
  assert.equal(isResumeList({ resumes: [{ ...item('a'), id: 7 }], totalCount: 1, limit: 100 }), false)
  assert.equal(isResumeList({ resumes: [item('a')], limit: 100 }), false)
})

test('removing a resume keeps the total consistent and ignores unknown ids', () => {
  const list: ResumeList = { resumes: [item('a'), item('b')], totalCount: 5, limit: 2 }
  assert.deepEqual(withoutResume(list, 'a'), { resumes: [item('b')], totalCount: 4, limit: 2 })
  assert.deepEqual(withoutResume(list, 'zzz'), list)
})

test('mentions truncation only when the list is capped', () => {
  assert.equal(describeTruncation({ resumes: [item('a')], totalCount: 1, limit: 100 }), null)
  assert.equal(
    describeTruncation({ resumes: [item('a'), item('b')], totalCount: 130, limit: 2 }),
    'Showing the newest 2 of 130 resumes.',
  )
})

test('labels processing status and sizes for people', () => {
  assert.equal(describeProcessingStatus('COMPLETED'), 'Text extracted')
  assert.equal(describeProcessingStatus('FAILED'), 'Text could not be read')
  assert.equal(describeProcessingStatus('PROCESSING'), 'Processing')
  assert.equal(formatFileSize(200), '1 KB')
  assert.equal(formatFileSize(10 * 1024), '10 KB')
  assert.equal(formatFileSize(3.5 * 1024 * 1024), '3.5 MB')
})

test('formats upload times and tolerates bad values', () => {
  assert.equal(formatUploadedAt(null), 'Unknown date')
  assert.equal(formatUploadedAt('not a date'), 'Unknown date')
  assert.notEqual(formatUploadedAt('2026-12-01T10:15:30Z'), 'Unknown date')
})
