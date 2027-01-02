import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    // Single catch-all to the gateway (localhost:8080): every /api/** call, including
    // /api/accounts used by login/registration, goes through the gateway so it can strip
    // client-supplied identity headers and inject the verified ones. Per-service proxies
    // bypassed the gateway and left /api/accounts unrouted (issue #240).
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
  test: {
    environment: 'jsdom',
    // Process real CSS (instead of stubbing it) so the print layout can be imported with `?raw`
    // and asserted as text in print.test.ts.
    css: true,
    // The JUnit XML lands next to the Maven modules' Surefire reports, where CircleCI collects it.
    reporters: ['default', 'junit'],
    outputFile: { junit: 'target/surefire-reports/TEST-frontend.xml' },
  },
})
