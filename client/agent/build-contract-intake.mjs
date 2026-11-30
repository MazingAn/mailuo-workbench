import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
import { copyFile, mkdir, readFile, readdir, stat } from 'node:fs/promises'
import { dirname, resolve } from 'node:path'
import { build } from 'esbuild'

const output = dirname(process.argv[2])
const vendor = fileURLToPath(new URL('./vendor/deepseek-harness', import.meta.url))
const packageRoots = new Map()
for (const group of await readdir(resolve(vendor, 'packages'), { withFileTypes: true })) {
  if (!group.isDirectory()) continue
  const directory = resolve(vendor, 'packages', group.name)
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue
    const root = resolve(directory, entry.name)
    const manifest = await readFile(resolve(root, 'package.json'), 'utf8').catch(error => {
      if (error.code !== 'ENOENT') throw error
    })
    if (manifest) packageRoots.set(JSON.parse(manifest).name, root)
  }
}

const harnessSource = {
  name: 'vendored-harness-source',
  setup(build) {
    // The pinned npm package ships its original TypeScript sources. Retain the same Cordis runtime as the other DSH plugins.
    const questions = dirname(createRequire(import.meta.url).resolve('@deepseek-ai/dsh-user-questions/package.json'))
    packageRoots.set('@deepseek-ai/dsh-user-questions', questions)
    build.onResolve({filter:/^@deepseek-ai\/(cordis|schemastery)$/}, ({path,importer}) => {
      if (importer.startsWith(questions)) return {path:resolve(vendor,'vendor',path.split('/')[1],'src/index.ts')}
    })
    build.onResolve({ filter: /^@deepseek-ai\/dsh-/ }, async ({ path }) => {
      const [, scope, name, subpath] = /^(.*?)\/([^/]+)(?:\/(.*))?$/.exec(path)
      const root = packageRoots.get(scope + '/' + name)
      if (!root) throw new Error('Missing vendored Harness package ' + path)
      const source = subpath === 'package.json' ? resolve(root, subpath)
        : resolve(root, 'src', subpath ? subpath.replace(/\.js$/, '') + '.ts' : 'index.ts')
      if ((await stat(source).catch(() => undefined))?.isFile()) return { path: source }
      throw new Error('Missing vendored Harness entry ' + path)
    })
    build.onLoad({ filter: /[\\/]llm[\\/]llm[\\/]src[\\/]attribution\.ts$/ }, async ({ path }) => {
      const { version } = JSON.parse(await readFile(resolve(dirname(path), '../package.json'), 'utf8'))
      const source = await readFile(path, 'utf8')
      return { contents: source.replace("createRequire(import.meta.url)('../package.json')", JSON.stringify({ version })),
        loader: 'ts' }
    })
  },
}
const nativeAddon = {
  name: 'embedded-harness-native-addon',
  setup(build) {
    build.onResolve({ filter: /^koffi$/ }, () => ({ path: 'koffi', namespace: 'embedded-native' }))
    build.onLoad({ filter: /.*/, namespace: 'embedded-native' }, () => ({
      contents: 'export default require("./koffi.node")',
      loader: 'js',
    }))
  },
}
const shared = { bundle: true, platform: 'node', target: 'node24', external: ['./koffi.node'],
  nodePaths: [fileURLToPath(new URL('./node_modules', import.meta.url))] }

await mkdir(output, { recursive: true })
if (process.platform === 'win32') {
  const pkg = createRequire(import.meta.url).resolve(`@koromix/koffi-win32-${process.arch}/package.json`)
  await copyFile(resolve(dirname(pkg), `win32_${process.arch}/koffi.node`), resolve(output, 'koffi.node'))
}
await build({
  ...shared,
  entryPoints: [resolve(packageRoots.get('@deepseek-ai/dsh-session-persistence-jsonl'), 'src/worker.ts')],
  outfile: resolve(output, 'worker.cjs'),
  format: 'cjs',
  plugins: [harnessSource, nativeAddon],
})

await build({
  ...shared,
  entryPoints: [fileURLToPath(new URL('./contract-intake.mjs', import.meta.url))],
  outfile: process.argv[2],
  format: 'esm',
  banner: { js: "import { createRequire as __createRequire } from 'node:module'; const require = __createRequire(import.meta.url);" },
  plugins: [harnessSource, nativeAddon],
})
