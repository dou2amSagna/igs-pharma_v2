import { defineConfig, loadEnv } from 'vite';
import vue from '@vitejs/plugin-vue';
import basicSsl from '@vitejs/plugin-basic-ssl';

// npm run dev        → http://localhost:5173 (poste de caisse)
// npm run dev:phone  → https://IP-du-PC:5173 : la caméra du téléphone scanner fonctionne (Android et iPhone exigent HTTPS)
// /api et /actuator sont redirigés vers le backend Java IGS Pharma v2 (docker compose : http://localhost:8094).
// Même origine pour le navigateur : le cookie de renouvellement de session (SameSite=Strict) fonctionne sans CORS.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const backend = env.VITE_BACKEND || 'http://localhost:8094';
  // l'en-tête Origin est retiré : pour l'API, l'appel vient du même domaine (pas de contrôle CORS, quel que soit le port)
  const proxy = { target: backend, changeOrigin: true, secure: false, configure: (p) => p.on('proxyReq', (req) => req.removeHeader('origin')) };
  return {
    plugins: [vue(), ...(mode === 'phone' ? [basicSsl()] : [])],
    // date de construction : affichée au survol du nom d'utilisateur (savoir quelle version tourne sur un poste)
    define: { __APP_BUILD__: JSON.stringify(new Date().toISOString()) },
    server: {
      port: 5173,
      host: true, // accessible depuis le téléphone sur le même Wi-Fi
      proxy: { '/api': proxy, '/actuator': proxy }
    },
    build: { outDir: 'dist', chunkSizeWarningLimit: 1200, manifest: true } // manifest : lu par le service worker (application sans réseau)
  };
});
