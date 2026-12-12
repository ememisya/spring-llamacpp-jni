import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  unlinkSync,
  writeFileSync,
} from 'node:fs'
import { join } from 'node:path'
import ts from 'typescript'
import { format, resolveConfig } from 'prettier'

const directory = 'src/main/javascript'
const header = '// Generated from Java during Maven process-classes.\n'
const input = 'target/api-contract.ts'
const source = ts.createSourceFile(
  input,
  readFileSync(input, 'utf8'),
  ts.ScriptTarget.Latest,
  true,
)
const { classes } = JSON.parse(
  readFileSync('target/typescript-generator-info.json', 'utf8'),
)
const endpoints = JSON.parse(
  readFileSync('target/controller-metadata.json', 'utf8'),
)
const style = await resolveConfig('package.json')

const filename = (name) =>
  name.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase()
const packages = new Map(
  classes.flatMap(({ javaClass, typeName }) => {
    const folder = javaClass.split('.')[3]
    return folder === 'model' || folder === 'domain' ? [[typeName, folder]] : []
  }),
)

function typeImports(node, folder, ownName) {
  const imports = new Set()
  function visit(child) {
    const reference = ts.isTypeReferenceNode(child)
      ? child.typeName
      : ts.isExpressionWithTypeArguments(child)
        ? child.expression
        : undefined
    if (reference) {
      const name = reference.getText(source)
      if (packages.has(name) && name !== ownName) imports.add(name)
    }
    ts.forEachChild(child, visit)
  }
  visit(node)
  return [...imports]
    .sort()
    .map((name) => {
      const target = packages.get(name)
      const path = target === folder ? './' : `@/${target}/`
      return `import type { ${name} } from '${path}${filename(name)}'\n`
    })
    .join('')
}

function renderEndpoint(controller, method) {
  const name = method.name.getText(source)
  const key = `${controller}.${name}`
  const metadata = endpoints[key]
  if (!metadata) throw new Error(`Missing Spring mapping for ${key}`)
  delete endpoints[key]

  const statement = method.body.statements[0]
  const config = statement.expression.arguments[0]
  if (!ts.isObjectLiteralExpression(config))
    throw new Error(`Unexpected client method for ${key}`)
  const parts = new Map(
    config.properties.map((property) => [
      property.name.getText(source),
      property.initializer.getText(source),
    ]),
  )
  // The generator emits a tagged template. Keep its substitutions and encode each path parameter.
  const template = parts.get('url').replace(/^uriEncoding`/, '`/')
  const url = template.includes('${')
    ? template.replace(
        /\$\{(\w+)\}/g,
        (_, param) => '${encodeURIComponent(' + param + ')}',
      )
    : JSON.stringify(template.slice(1, -1))
  const params = method.parameters.map((param) => param.getText(source))
  const comment =
    method.getFullText(source).match(/\/\*\*[\s\S]*?\*\//)?.[0] ?? ''

  if (metadata.produces.includes('text/event-stream')) {
    return {
      transport: 'openEventSource',
      code: `${comment}\nexport function ${name}(${params.join(', ')}): EventSource {
        return openEventSource(${url})
      }`,
    }
  }

  const result = method.type.typeArguments[0].getText(source)
  const headers = Object.entries(metadata.headers)
  for (const [param] of headers) params.push(`${param}: string`)
  params.push('options?: RequestOptions')
  const headerValues = headers.map(
    ([param, name]) => `${JSON.stringify(name)}: ${param}`,
  )
  if (metadata.consumes.length) {
    headerValues.push(`'Content-Type': ${JSON.stringify(metadata.consumes[0])}`)
  }
  const configFields = [`method: ${parts.get('method')}`, `url: ${url}`]
  if (parts.has('queryParams'))
    configFields.push(`params: ${parts.get('queryParams')}`)
  if (parts.has('data')) configFields.push(`data: ${parts.get('data')}`)
  if (headerValues.length)
    configFields.push(`headers: { ${headerValues.join(', ')} }`)
  if (metadata.produces.includes('text/plain'))
    configFields.push("responseType: 'text'")

  return {
    transport: 'sendRequest',
    code: `${comment}\nexport function ${name}(${params.join(', ')}): Promise<${result}> {
      return sendRequest<${result}>({ ${configFields.join(',\n')} }, options)
    }`,
  }
}

const files = new Map()
function setFile(folder, name, content) {
  files.set(`${folder}/${filename(name)}.ts`, content)
}

for (const declaration of source.statements) {
  if (!declaration.name) continue
  const name = declaration.name.text
  const folder = packages.get(name)
  if (folder) {
    setFile(
      folder,
      name,
      typeImports(declaration, folder, name) +
        '\n' +
        declaration.getText(source),
    )
  } else if (
    ts.isClassDeclaration(declaration) &&
    name.endsWith('ControllerClient')
  ) {
    const controller = name.replace(/Client$/, '')
    const methods = declaration.members.filter(ts.isMethodDeclaration)
    const functions = methods.map((method) =>
      renderEndpoint(controller, method),
    )
    const imports = new Set(functions.map(({ transport }) => transport))
    if (imports.has('sendRequest')) imports.add('type RequestOptions')
    const transport = `import { ${[...imports].join(', ')} } from '@/utils/api-transport'\n`
    setFile(
      'api',
      controller.replace(/Controller$/, ''),
      transport +
        typeImports(declaration, 'api') +
        '\n' +
        functions.map(({ code }) => code).join('\n\n'),
    )
  }
}

if (Object.keys(endpoints).length) {
  throw new Error(
    `Spring mappings missing from generated clients: ${Object.keys(endpoints).join(', ')}`,
  )
}

for (const folder of ['domain', 'model']) {
  const exports = [...packages]
    .filter(([, target]) => target === folder)
    .sort()
    .map(([name]) => `export type { ${name} } from './${filename(name)}'`)
  setFile(folder, 'index', exports.join('\n'))
}

for (const folder of ['api', 'domain', 'model']) {
  const location = join(directory, folder)
  mkdirSync(location, { recursive: true })
  for (const name of readdirSync(location)) {
    const path = join(location, name)
    if (
      name.endsWith('.ts') &&
      !files.has(`${folder}/${name}`) &&
      readFileSync(path, 'utf8').startsWith(header)
    ) {
      unlinkSync(path)
    }
  }
}
for (const [name, code] of files) {
  const path = join(directory, name)
  const content = await format(header + '\n' + code, {
    ...style,
    parser: 'typescript',
  })
  if (!existsSync(path) || readFileSync(path, 'utf8') !== content) {
    writeFileSync(path, content)
  }
}
