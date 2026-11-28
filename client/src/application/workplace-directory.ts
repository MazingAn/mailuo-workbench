import { readWorkplacePeople, type WorkplacePerson } from '../api/workplace-directory'
import { normalizeSearch } from './directory'
import { withSession } from './session'

export const loadWorkplacePeople = () => withSession(readWorkplacePeople)

export function filterWorkplacePeople(people: WorkplacePerson[], query: string) {
  const terms = normalizeSearch(query).split(/\s+/).filter(Boolean)
  if (!terms.length) return people
  return people.filter(person => {
    const fields = [person.name, person.organizationName ?? '', ...person.positions, ...person.managedDepartments].map(normalizeSearch)
    return terms.every(term => fields.some(field => field.includes(term)))
  })
}
