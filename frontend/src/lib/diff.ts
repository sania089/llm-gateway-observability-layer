import type { PromptMessage } from '../api/types'

export type DiffLine = { kind: 'same' | 'added' | 'removed'; text: string }

/** A prompt version as comparable lines: each message is a role header followed by its content lines. */
export function promptLines(messages: PromptMessage[]): string[] {
  return messages.flatMap((m) => [`[${m.role}]`, ...m.content.split('\n')])
}

/**
 * Line diff by longest common subsequence. Prompts are a few dozen lines, so the quadratic table is fine and
 * saves a dependency.
 */
export function diffLines(before: string[], after: string[]): DiffLine[] {
  const table = Array.from({ length: before.length + 1 }, () => new Array<number>(after.length + 1).fill(0))
  for (let i = before.length - 1; i >= 0; i--) {
    for (let j = after.length - 1; j >= 0; j--) {
      table[i][j] = before[i] === after[j] ? table[i + 1][j + 1] + 1 : Math.max(table[i + 1][j], table[i][j + 1])
    }
  }
  const out: DiffLine[] = []
  let i = 0
  let j = 0
  while (i < before.length && j < after.length) {
    if (before[i] === after[j]) {
      out.push({ kind: 'same', text: before[i++] })
      j++
    } else if (table[i + 1][j] >= table[i][j + 1]) out.push({ kind: 'removed', text: before[i++] })
    else out.push({ kind: 'added', text: after[j++] })
  }
  while (i < before.length) out.push({ kind: 'removed', text: before[i++] })
  while (j < after.length) out.push({ kind: 'added', text: after[j++] })
  return out
}
