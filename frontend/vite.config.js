import http from 'node:http';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import path from 'path';
import { defineConfig } from 'vite';

function isDevConnectBackend(port) {
  return new Promise((resolve) => {
    const req = http.request(
      {
        hostname: '127.0.0.1',
        port,
        path: '/api/auth/signin',
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        timeout: 400,
      },
      (res) => {
        const contentType = String(res.headers['content-type'] || '').toLowerCase();
        resolve((res.statusCode === 400 || res.statusCode === 401) && contentType.includes('application/json'));
      },
    );
    req.on('timeout', () => {
      req.destroy();
      resolve(false);
    });
    req.on('error', () => resolve(false));
    req.write('{}');
    req.end();
  });
}

async function resolveDefaultBackendTarget() {
  const candidatePorts = [8080, 8081, 8082, 8083, 8084, 8085];
  const results = await Promise.all(
    candidatePorts.map(async (port) => ((await isDevConnectBackend(port)) ? port : null)),
  );
  const detectedPort = results.find((port) => port !== null);
  return `http://127.0.0.1:${detectedPort || 8080}`;
}

export default defineConfig(async () => {
  const backendTarget = process.env.VITE_PROXY_TARGET || (await resolveDefaultBackendTarget());

  return {
    plugins: [react(), tailwindcss()],
    resolve: {
      alias: {
        '@': path.resolve(import.meta.dirname || '.', '.'),
      },
    },
    server: {
      // HMR is disabled in AI Studio via DISABLE_HMR env var.
      hmr: process.env.DISABLE_HMR !== 'true',
      watch: process.env.DISABLE_HMR === 'true' ? null : {},
      proxy: {
        '/api': {
          target: backendTarget,
          changeOrigin: true,
        },
        '/ws': {
          target: backendTarget,
          ws: true,
          changeOrigin: true,
        },
      },
    },
  };
});
