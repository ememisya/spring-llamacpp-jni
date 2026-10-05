import { expect } from 'vitest'
import type { PatchOperation } from '@/utils/json-patch'

/** Applies the operations that the rule editor sends to its mocked HTTP resource. */
export function patchRuleFixture<Rule extends object>(
  original: Rule[],
  body: string,
): Rule[] {
  const rules = original.map((rule) => ({ ...rule }))
  const operations: PatchOperation[] = JSON.parse(body)
  for (const operation of operations) {
    const [, , indexText, property] = operation.path.split('/')
    const index = indexText === '-' ? rules.length : Number(indexText)
    switch (operation.op) {
      case 'test':
        expect(rules).toEqual(operation.value)
        break
      case 'add':
        rules.splice(index, 0, operation.value as Rule)
        break
      case 'remove':
        rules.splice(index, 1)
        break
      case 'move': {
        const [item] = rules.splice(Number(operation.from.split('/').at(-1)), 1)
        rules.splice(index, 0, item!)
        break
      }
      case 'replace':
        expect(property).toBeTruthy()
        rules[index] = { ...rules[index]!, [property!]: operation.value }
        break
    }
  }
  return rules
}
