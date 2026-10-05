import type { PatchOperation as WireOperation } from '@/model/patch-operation'

export type PatchOperation = Pick<WireOperation, 'path'> &
  (
    | {
        op: Extract<WireOperation['op'], 'add' | 'replace' | 'test'>
        value: unknown
      }
    | { op: Extract<WireOperation['op'], 'remove'> }
    | { op: Extract<WireOperation['op'], 'move'>; from: string }
  )

export interface RuleEdit<Rule> {
  rule: Rule
  previous?: Rule
}

function propertyPath(base: string, property: string): string {
  return base + '/' + property.replaceAll('~', '~0').replaceAll('/', '~1')
}

export function replaceFields(changes: object, base = ''): PatchOperation[] {
  return Object.entries(changes)
    .filter(([, value]) => value !== undefined)
    .map(([field, value]) => ({
      op: 'replace',
      path: propertyPath(base, field),
      value,
    }))
}

/** Translates edits of individual rules into operations against their current positions. */
export function editRules<Rule extends object>(
  before: Rule[],
  after: RuleEdit<Rule>[],
): PatchOperation[] {
  const changes: PatchOperation[] = [
    { op: 'test', path: '/rules', value: before },
  ]
  const retained = new Set(after.map(({ previous }) => previous))
  const order = [...before]

  for (const [index, rule] of [...order.entries()].reverse()) {
    if (!retained.has(rule)) {
      changes.push({ op: 'remove', path: `/rules/${index}` })
      order.splice(index, 1)
    }
  }

  for (const [index, { rule, previous }] of after.entries()) {
    const path = `/rules/${index}`
    if (previous === undefined) {
      const value = Object.fromEntries(
        Object.entries(rule).filter(([field]) => field !== 'id'),
      )
      changes.push({ op: 'add', path, value })
      order.splice(index, 0, rule)
      continue
    }

    const oldIndex = order.indexOf(previous)
    if (oldIndex !== index) {
      changes.push({ op: 'move', from: `/rules/${oldIndex}`, path })
      order.splice(oldIndex, 1)
      order.splice(index, 0, previous)
    }
    const fields = Object.entries(rule).filter(
      ([field, value]) =>
        field !== 'id' &&
        JSON.stringify(value) !== JSON.stringify(Reflect.get(previous, field)),
    )
    changes.push(...replaceFields(Object.fromEntries(fields), path))
  }
  return changes
}
