import vue from '@vitejs/plugin-vue'
import ElementPlus from 'unplugin-element-plus/vite'
import { defineConfig } from 'vite'
import { fileURLToPath } from 'node:url'

export default defineConfig({
  plugins: [vue(), ElementPlus({ useSource: false })],
  esbuild: { jsx: 'automatic' },
  optimizeDeps: {
    entries: ['index.html', 'src/agent/dsh-question.mjs', 'src/application/dsh-transcript.mjs'],
    include: ['react', 'react-dom/client', 'react/jsx-runtime', 'react/jsx-dev-runtime'],
  },
  resolve: { alias: [
    {find: /^@deepseek-ai\/dsh-client-store$/, replacement: '@deepseek-ai/dsh-client-store/src/index.ts'},
    {find: /^@deepseek-ai\/dsh-session\/surface$/, replacement: fileURLToPath(new URL('./node_modules/@deepseek-ai/dsh-session/src/surface.ts', import.meta.url))},
    {find: /^@deepseek-ai\/dsh-client-ui-primitives$/, replacement: fileURLToPath(new URL('./tools/dsh-question-primitives.mjs', import.meta.url))},
  ] },
  base: './',
  clearScreen: false,
  server: {
    host: '127.0.0.1',
    port: 1420,
    strictPort: true,
    watch: { ignored: ['**/src-tauri/**'] },
  },
})
