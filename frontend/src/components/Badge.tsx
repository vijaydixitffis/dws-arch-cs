import { label } from '../api'

const CLASS: Record<string, string> = {
  PASS: 'ok', ALIGNED: 'ok', APPROVED: 'ok', READY: 'ok', AGREE: 'ok',
  FAIL: 'bad', CONCERN: 'bad', REJECTED: 'bad', NOT_READY: 'bad', BLOCKING: 'bad', DISAGREE: 'bad', REVIEW_FAILED: 'bad',
  INSUFFICIENT_INFO: 'warn', NOT_ADDRESSED: 'warn', INFO_REQUESTED: 'warn', MORE_INFO_NEEDED: 'warn', MAJOR: 'warn', REQUESTED: 'warn',
  HIGH: 'bad', MEDIUM: 'warn', LOW: 'neutral', PROPOSED: 'warn', ACCEPTED: 'ok',
  EXCEPTION: 'info', APPROVED_WITH_CONDITIONS: 'info', READY_WITH_CONDITIONS: 'info', PENDING_EA_REVIEW: 'info',
  SUBMITTED: 'neutral', IN_AUTOMATED_REVIEW: 'neutral', NOT_APPLICABLE: 'neutral', MINOR: 'neutral', ADVISORY: 'neutral',
}

export default function Badge({ value }: { value?: string | null }) {
  if (!value) return null
  return <span className={`badge ${CLASS[value] ?? 'neutral'}`}>{label(value)}</span>
}
