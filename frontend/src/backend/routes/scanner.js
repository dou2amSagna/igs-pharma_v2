// Téléphone scanner relié à la caisse (QR d'appairage ou code à 6 chiffres).
// Caisse (connectée) : /api/v1/scanner/pairings ; téléphone (sans compte) : /api/v1/public/scanner/{jeton}.
import { route } from '../registry.js';
import { java } from '../http.js';

let streamKey = '';
/** Clé du flux temps réel de la caisse (EventSource ne peut pas porter l'en-tête Authorization). */
export const scannerStreamKey = () => streamKey;

route('POST', '/scanner/pair', async () => {
  const r = await java.post('/scanner/pairings', {});
  streamKey = r.streamKey;
  return { token: r.token, code: r.code, codeExpiresAt: r.codeExpiresAt, streamKey: r.streamKey, lanUrls: r.lanUrls || [] };
});
route('POST', '/scanner/:token/code', async ({ params }) => java.post('/scanner/pairings/' + encodeURIComponent(params.token) + '/code', {}));
route('DELETE', '/scanner/:token/phones/:phone', async ({ params }) =>
  java.del('/scanner/pairings/' + encodeURIComponent(params.token) + '/phones/' + encodeURIComponent(params.phone)));
route('DELETE', '/scanner/:token', async ({ params }) => { await java.del('/scanner/pairings/' + encodeURIComponent(params.token)); return {}; });

// côté téléphone : aucune connexion, le jeton du QR suffit
route('POST', '/scanner/join', async ({ body }) => java.post('/public/scanner/join', { code: String(body.code || '') }));
route('POST', '/scanner/:token/hello', async ({ params, body }) =>
  java.post('/public/scanner/' + encodeURIComponent(params.token) + '/hello', { deviceId: body.deviceId || '', label: body.label || '' }));
route('POST', '/scanner/:token/scan', async ({ params, body }) => {
  const r = await java.post('/public/scanner/' + encodeURIComponent(params.token) + '/scan', { code: body.code, deviceId: body.deviceId || '' });
  return { state: r.state, name: r.name || '', price: r.price, productId: r.productId, duplicate: !!r.duplicate };
});
