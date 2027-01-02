import { copyFileSync, existsSync, mkdirSync, readdirSync, rmSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath, URL } from 'node:url'
import vue from '@vitejs/plugin-vue'
import { defineConfig, type Plugin } from 'vite'

const root = fileURLToPath(new URL('.', import.meta.url))
const backendStatic = fileURLToPath(new URL('../../platform/onto_console/src/main/resources/static', import.meta.url))

/** 递归复制目录（逐文件读写，不依赖额外 npm 包或 Python）。 */
function copyDir(src: string, dst: string): void {
  mkdirSync(dst, { recursive: true })
  for (const entry of readdirSync(src, { withFileTypes: true })) {
    const from = join(src, entry.name)
    const to = join(dst, entry.name)
    if (entry.isDirectory()) {
      copyDir(from, to)
    } else {
      copyFileSync(from, to)
    }
  }
}

/**
 * 构建完成后把 dist 同步到后端 static/（设计 §11）。
 * 使用 Node 内置 fs，不依赖 Python 或额外 npm 包。
 */
function syncToBackend(): Plugin {
  return {
    name: 'onto-console-sync-static',
    apply: 'build',
    writeBundle() {
      const dist = fileURLToPath(new URL('./dist', import.meta.url))
      mkdirSync(dirname(backendStatic), { recursive: true })
      rmSync(backendStatic, { recursive: true, force: true })
      copyDir(dist, backendStatic)
      if (!existsSync(join(backendStatic, 'index.html'))) {
        throw new Error(`[onto-console] 同步静态产物失败：${backendStatic}`)
      }
      console.log(`[onto-console] dist synced to ${backendStatic}`)
    }
  }
}

export default defineConfig({
  root,
  plugins: [vue(), syncToBackend()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:7320',
        changeOrigin: false
      }
    }
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    sourcemap: false
  }
})
