// Avoirs clients (page Caisse › Avoirs clients) : produits payés d'avance non disponibles, avoirs en argent.
// Réponses du serveur gardées telles quelles ; passer par ces routes permet au poste de les tenir pendant une coupure
// (stores/offline.js), comme la vente et la caisse.
import { route } from '../registry.js';
import { java } from '../http.js';

route('GET', '/avoirs', async () => ({ rows: await java.get('/customer-avoirs') }));
route('GET', '/avoirs/settings', async () => ({ settings: await java.get('/customer-avoirs/settings') }));
route('GET', '/avoirs/credits', async () => ({ credits: await java.get('/customer-credits') }));
route('POST', '/avoirs', async ({ body }) => ({ avoir: await java.post('/customer-avoirs', body) }));
route('POST', '/avoirs/money', async ({ body }) => ({ result: await java.post('/customer-avoirs/money', body) }));
for (const action of ['contacts', 'deposits', 'delivery', 'cancel']) {
  route('POST', '/avoirs/:id/' + action, async ({ params, body }) => ({ avoir: await java.post('/customer-orders/' + params.id + '/' + action, body) }));
}
