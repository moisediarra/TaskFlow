/// <reference types="vitest/config" />
import path from 'node:path'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

const backendUrl = process.env.VITE_BACKEND_URL ?? 'http://localhost:8080'
const keycloakUrl = process.env.VITE_KEYCLOAK_URL ?? 'http://localhost:8091'

/**
 * In development the dev server stands in for nginx: the app, the API and Keycloak share one origin.
 * The Host header is passed through unchanged (changeOrigin stays off), so the tokens Keycloak issues
 * name this origin as their issuer, which is what the backend checks them against.
 */
const proxy = {
  '/api': { target: backendUrl },
  '/auth': { target: keycloakUrl },
  '/ws': { target: backendUrl.replace(/^http/, 'ws'), ws: true },
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': path.resolve(import.meta.dirname, './src'),
    },
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy,
  },
  preview: {
    port: 4173,
    strictPort: true,
    proxy,
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
})
