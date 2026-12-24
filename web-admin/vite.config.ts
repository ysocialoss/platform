import { resolve } from 'node:path'
import react from '@vitejs/plugin-react'
import { defineConfig, searchForWorkspaceRoot, type Plugin } from 'vite'

const target = process.env.API_URL || 'http://127.0.0.1:3100'
const proxy = { '/api': target, '/auth': target, '/health': target }

// @ysocialoss/shared is linked from the shared library's build output, which
// lives outside this project; let the dev server read it.
const sharedDist = resolve(import.meta.dirname, '../shared/sharedLogic/build/dist/js/productionLibrary')

const build = process.env.APP_BUILD || Date.now().toString(36)
const version = JSON.stringify({ build })

function appVersion(): Plugin {
  return {
    name: 'app-version',
    configureServer(server) {
      server.middlewares.use('/version.json', (_req, res) => {
        res.setHeader('Content-Type', 'application/json')
        res.setHeader('Cache-Control', 'no-store')
        res.end(version)
      })
    },
    generateBundle() {
      this.emitFile({ type: 'asset', fileName: 'version.json', source: version })
    },
  }
}

export default defineConfig({
  define: { __APP_BUILD__: JSON.stringify(build) },
  plugins: [react(), appVersion()],
  // @ysocialoss/shared (Ktor) imports `ws` for Node.js only; see src/ws-stub.ts.
  resolve: { alias: { ws: resolve(import.meta.dirname, './src/ws-stub.ts') } },
  server: { port: 3200, strictPort: true, proxy, fs: { allow: [searchForWorkspaceRoot(process.cwd()), sharedDist] } },
  preview: { port: 3200, strictPort: true, proxy },
})
