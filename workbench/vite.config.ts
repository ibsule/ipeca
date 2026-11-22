import { defineConfig } from 'vite';

/** Uses the same browser origin as Compose so Keycloak redirects work during frontend development. */
export default defineConfig({
  server: {
    port: 8080,
    strictPort: true,
    proxy: {
      '/api/policy': {
        target: 'http://127.0.0.1:9080',
        rewrite: path => path.replace(/^\/api\/policy/, ''),
      },
      '/api/accounting': {
        target: 'http://127.0.0.1:9081',
        rewrite: path => path.replace(/^\/api\/accounting/, ''),
      },
    },
  },
});
