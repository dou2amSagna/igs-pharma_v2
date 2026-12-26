// Assistant IA : une seule API réglée par IGS Pharma dans la console, pour toutes les pharmacies.
// Questions (données de la pharmacie en lecture seule selon le rôle, aide du logiciel, IGS Dico), relecture d'une
// proposition de commande ; la lecture des BL par l'IA passe par /supply/import/preview (routes/purchases.js).
import { route } from '../registry.js';
import { java } from '../http.js';

const OFF = { ai: false, documents: false, reorder: false, dico: false, provider: '', model: '', monthlyLimit: 0, usedThisMonth: 0, suggestions: [] };

route('GET', '/assistant/info', async () => java.get('/assistant/info').catch(() => OFF));

route('POST', '/assistant/ask', async ({ body }) => {
  const messages = (body.messages || []).filter((m) => m && (m.role === 'user' || m.role === 'assistant') && String(m.content || '').trim())
    .slice(-12).map((m) => ({ role: m.role, content: String(m.content).slice(0, 6000) }));
  const r = await java.post('/assistant/ask', { messages });
  return { answer: r.answer, ai: r.ai, topics: r.topics || [], sources: r.sources || [], notice: r.notice || '' };
});

// état de l'IA pour l'approvisionnement (relecture de commande, lecture des BL) : réglé dans la console, pas ici
route('GET', '/supply/ai-config', async () => {
  const i = await java.get('/assistant/info').catch(() => OFF);
  return { configured: i.ai || i.documents || i.reorder, enabled: i.documents || i.reorder, documents: i.documents, reorder: i.reorder,
    provider: i.provider, model: i.model, monthlyLimit: i.monthlyLimit, usedThisMonth: i.usedThisMonth };
});

route('POST', '/supply/ai-review', async ({ body }) => {
  const lines = (body.lines || []).slice(0, 400).map((l) => ({ productId: l.productId, name: l.name || l.productName || '',
    stock: Number(l.stock) || 0, avgDaily: Number(l.avgDaily) || 0, daysLeft: l.daysLeft === null || l.daysLeft === undefined ? null : Number(l.daysLeft),
    qty: Math.round(Number(l.qty) || 0), unitCost: Math.round(Number(l.unitCost) || 0), priority: l.priority || '', reason: String(l.reason || '').slice(0, 300) }));
  if (!lines.length) throw new Error('Aucune ligne retenue à relire.');
  const params = Object.fromEntries(Object.entries(body.params || {}).filter(([, v]) => v !== '' && v !== null && v !== undefined));
  const r = await java.post('/assistant/order-review', { params, lines });
  return { summary: r.summary || '', adjustments: r.adjustments || [] };
});
