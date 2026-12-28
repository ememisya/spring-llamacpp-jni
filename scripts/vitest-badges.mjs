import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'

const { total } = JSON.parse(
  readFileSync('target/site/vitest/coverage-summary.json', 'utf8'),
)
const output = 'target/coverage-badges'
mkdirSync(output, { recursive: true })

for (const metric of ['lines', 'branches', 'functions', 'statements']) {
  const pct = total[metric]?.pct
  if (!Number.isFinite(pct) || pct < 0 || pct > 100) {
    throw new Error(`Invalid Vitest coverage for ${metric}`)
  }

  const label = `Frontend ${metric}`
  const value = `${pct.toFixed(2)}%`
  const split = label.length * 6 + 16
  const width = split + 64
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="20" role="img" aria-label="${label}: ${value}">
  <rect width="${width}" height="20" rx="3" fill="#34495e"/>
  <path d="M${split} 0h61q3 0 3 3v14q0 3-3 3h-61z" fill="#08785b"/>
  <g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" font-size="11">
    <text x="${split / 2}" y="14">${label}</text>
    <text x="${split + 32}" y="14">${value}</text>
  </g>
</svg>
`
  writeFileSync(`${output}/vitest-${metric}.svg`, svg)
}
