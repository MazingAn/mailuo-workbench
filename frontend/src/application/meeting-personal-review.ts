import type { Meeting } from '../api/meetings'

export function personalMeetingReview(meeting: Meeting, employeeId: string | undefined) {
  const people = meeting.participants ?? []
  const person = people.find(p => p.id === employeeId)
  const name = person?.name.trim()
  const mine = employeeId ? meeting.tasks.filter(task => task.ownerId === employeeId) : []
  // Name matches are transcript search results. Only confirmed task receipts identify an assignee.
  const searchable = meeting.status === 'CONFIRMED' && name && name.length >= 2
    && people.filter(p => p.name.trim() === name).length === 1
  const mentions = searchable ? meeting.segments.filter(segment => segment.text.includes(name)) : []
  return { mine, mentions }
}
