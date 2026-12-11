// Test de bout en bout : fonctions reprises de la nouvelle version d'IGS (igsapi.com/v2), décembre 2026.
// Stock au rayon / en réserve et historique des transferts, contrôles de stock à la caisse et écarts, produits
// demandés, messagerie (directe, groupe, fichier, temps réel, appel audio / vidéo), cartes de visite, Mon espace
// (demandes à la direction, notes de service), registre du courrier, audit financier, réglages WhatsApp Business,
// inventaire à plusieurs téléphones par QR code. Rejouable (aucune trace qui gêne le passage suivant).
// Usage : node scripts/smoke-test-parite-igs-api.mjs [http://localhost:8094] [motDePasseDemo]
import { randomUUID } from 'node:crypto';

const BASE = process.argv[2] ?? 'http://localhost:8094';
const DEMO_PASSWORD = process.argv[3] ?? 'demo1234';
const RUN = randomUUID().slice(0, 6);

let failures = 0;
const check = (label, ok, extra = '') => {
  console.log(`${ok ? 'OK  ' : 'FAIL'} ${label}${extra !== '' ? ' - ' + extra : ''}`);
  if (!ok) failures++;
};

async function call(method, path, { token, body, headers: extra, form } = {}) {
  const headers = { ...(extra ?? {}) };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const type = res.headers.get('content-type') ?? '';
  return { status: res.status, json: type.includes('json') ? await res.json() : null };
}
const ok2xx = (r) => r.status >= 200 && r.status < 300;
const refused = (r) => r.status >= 400 && r.status < 500;

const login = async (username) => (await call('POST', '/api/v1/auth/login', {
  body: { tenantCode: 'PH-DEMO', username, password: DEMO_PASSWORD, channel: 'WEB' },
})).json?.accessToken;

/** Flux temps réel (SSE) : événements reçus, attente d'un événement précis. */
async function stream(path) {
  const ctrl = new AbortController();
  const res = await fetch(BASE + path, { headers: { Accept: 'text/event-stream' }, signal: ctrl.signal });
  const events = [];
  const waiters = [];
  (async () => {
    const reader = res.body.getReader();
    const dec = new TextDecoder();
    let buf = '';
    try {
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        buf += dec.decode(value, { stream: true });
        let i;
        while ((i = buf.indexOf('\n\n')) >= 0) {
          const block = buf.slice(0, i);
          buf = buf.slice(i + 2);
          let name = 'message';
          const data = [];
          for (const line of block.split('\n')) {
            if (line.startsWith('event:')) name = line.slice(6).trim();
            else if (line.startsWith('data:')) data.push(line.slice(5).trimStart());
          }
          if (!data.length) continue;
          let payload = data.join('\n');
          try { payload = JSON.parse(payload); } catch { /* texte */ }
          const ev = { name, data: payload };
          events.push(ev);
          waiters.slice().forEach((w) => { if (w.pred(ev)) { waiters.splice(waiters.indexOf(w), 1); w.resolve(ev); } });
        }
      }
    } catch { /* flux fermé */ }
  })();
  return {
    status: res.status,
    type: res.headers.get('content-type') ?? '',
    waitFor(pred, ms = 8000) {
      const found = events.find(pred);
      if (found) return Promise.resolve(found);
      return new Promise((resolve) => {
        const w = { pred, resolve };
        waiters.push(w);
        setTimeout(() => { const i = waiters.indexOf(w); if (i >= 0) { waiters.splice(i, 1); resolve(null); } }, ms);
      });
    },
    close() { ctrl.abort(); },
  };
}

const t = await login('titulaire');
const c = await login('caissier');
const a = await login('assistant');
const rh = await login('rh');
const compta = await login('comptable');
const stag = await login('stagiaire');
check('Connexions titulaire, caissier, assistant, RH, comptable, stagiaire', [t, c, a, rh, compta, stag].every(Boolean));
const today = new Date().toISOString().slice(0, 10);
const month = today.slice(0, 7);

// ================================================================== rayon / réserve
const rows = (await call('GET', '/api/v1/stock/shelf-reserve?where=all', { token: t })).json ?? [];
check('Stock rayon / réserve : articles suivis', rows.length > 0, rows.length);
const row = rows.find((r) => Number(r.total) >= 3 && Number(r.shelf) >= 2);
check('Article avec au moins 3 boîtes trouvé', !!row, row?.name);
if (row) {
  const pid = row.productId;
  const toRes = await call('POST', `/api/v1/stock/shelf-reserve/${pid}/transfer`, {
    token: c, body: { boxes: 1, direction: 'TO_RESERVE', location: 'Arrière-boutique', source: 'smoke', comment: 'Rangement ' + RUN },
  });
  check('Caisse : 1 boîte rangée en réserve', ok2xx(toRes) && toRes.json?.row?.reserve === row.reserve + 1, toRes.status);
  check('Le total ne bouge pas, le rayon perd 1 boîte', Number(toRes.json?.row?.total) === Number(row.total)
    && Math.abs(Number(toRes.json?.row?.shelf) - (Number(row.shelf) - 1)) < 1e-6);
  const back = await call('POST', `/api/v1/stock/shelf-reserve/${pid}/transfer`, {
    token: c, body: { boxes: 1, direction: 'TO_SHELF', source: 'smoke' },
  });
  check('Sortie de réserve vers le rayon', ok2xx(back) && back.json?.row?.reserve === row.reserve);
  const tooMuch = await call('POST', `/api/v1/stock/shelf-reserve/${pid}/transfer`, {
    token: c, body: { boxes: Math.ceil(Number(row.total)) + 5, direction: 'TO_RESERVE' },
  });
  check('Plus de boîtes que le stock : refusé', refused(tooMuch), tooMuch.status);
  const outOfReserve = await call('POST', `/api/v1/stock/shelf-reserve/${pid}/transfer`, {
    token: c, body: { boxes: row.reserve + 1, direction: 'TO_SHELF' },
  });
  check('Sortir plus que la réserve : refusé', refused(outOfReserve), outOfReserve.status);
  const hist = (await call('GET', `/api/v1/stock/shelf-reserve/transfers?productId=${pid}&from=${today}&to=${today}`, { token: t })).json ?? [];
  check('Historique des transferts (aller et retour)', hist.some((h) => h.direction === 'TO_RESERVE' && h.comment === 'Rangement ' + RUN)
    && hist.some((h) => h.direction === 'TO_SHELF'));
  const set = await call('PUT', `/api/v1/stock/shelf-reserve/${pid}/settings`, { token: t, body: { location: 'Étagère R' + RUN, shelfMin: 1 } });
  check('Emplacement de réserve et minimum au rayon', set.json?.location === 'Étagère R' + RUN && set.json?.shelfMin === 1);
  const sum = await call('GET', '/api/v1/stock/shelf-reserve/summary', { token: t });
  check('Synthèse rayon / réserve et écarts', ok2xx(sum) && typeof sum.json === 'object');

  // audit d'un produit : quantité initiale + entrées - sorties + annulations (+ internes) = quantité finale = stock
  const yearAgo = new Date(Date.now() - 365 * 86400000).toISOString().slice(0, 10);
  const pa = (await call('GET', `/api/v1/stock/products/${pid}/audit?from=${yearAgo}&to=${today}`, { token: t })).json;
  check('Audit d\'un produit : bilan de la période équilibré', pa
    && pa.initial + pa.entries - pa.exits + pa.cancellations + pa.internal === pa.last, pa && `${pa.initial} + ${pa.entries} - ${pa.exits} + ${pa.cancellations} = ${pa.last} ${pa.unit}`);
  const ps = (await call('GET', `/api/v1/stock/products/${pid}`, { token: t })).json;
  check('Audit d\'un produit : quantité finale = stock actuel', pa && ps && pa.last === (pa.retail ? ps.totalUnits : ps.boxes));
  check('Audit d\'un produit : solde de la dernière ligne = quantité finale', pa && (!pa.lines.length || pa.lines[pa.lines.length - 1].balance === pa.last));
  check('Audit d\'un produit inconnu : introuvable', (await call('GET', `/api/v1/stock/products/${randomUUID()}/audit`, { token: t })).status === 404);
  check('Audit d\'un produit refusé sans droit de lecture du stock', (await call('GET', `/api/v1/stock/products/${pid}/audit`, { token: rh })).status === 403);

  // ================================================================ contrôle de stock à la caisse
  const fresh = (await call('GET', `/api/v1/stock/shelf-reserve?where=all&q=${encodeURIComponent(row.code || row.name)}`, { token: t })).json
    ?.find((r) => r.productId === pid) ?? row;
  const okCtl = await call('POST', '/api/v1/stock/controls', { token: c, body: { scope: 'SHELF', lines: [{ productId: pid, counted: Number(fresh.shelf) }] } });
  check('Contrôle de stock juste (rayon)', okCtl.json?.status === 'OK' && /^CTL-/.test(okCtl.json?.number ?? ''), okCtl.json?.number);
  const gapCtl = await call('POST', '/api/v1/stock/controls', { token: c, body: { scope: 'SHELF', lines: [{ productId: pid, counted: Math.max(0, Number(fresh.shelf) - 1) }] } });
  check('Contrôle avec écart signalé', gapCtl.json?.status === 'GAP' && gapCtl.json?.gapsCount === 1 && gapCtl.json?.gapValue !== 0);
  const gaps = (await call('GET', '/api/v1/stock/controls/gaps', { token: t })).json ?? [];
  const gap = gaps.find((g) => g.controlId === gapCtl.json?.id);
  check('Écart visible par le titulaire (liste des écarts)', !!gap);
  if (gap) {
    check('Le caissier ne régularise pas un écart', (await call('POST', `/api/v1/stock/controls/lines/${gap.lineId}/resolve`, { token: c, body: { action: 'KEEP' } })).status === 403);
    const kept = await call('POST', `/api/v1/stock/controls/lines/${gap.lineId}/resolve`, { token: t, body: { action: 'KEEP', note: 'Recompté : stock juste (smoke)' } });
    check('Écart classé sans ajustement', kept.json?.lines?.[0]?.resolution === 'KEPT');
    const after = (await call('GET', `/api/v1/stock/shelf-reserve?where=all&q=${encodeURIComponent(row.code || row.name)}`, { token: t })).json?.find((r) => r.productId === pid);
    check('Stock inchangé après « garder »', after && Number(after.total) === Number(fresh.total));
  }
  const list = (await call('GET', `/api/v1/stock/controls?from=${today}&to=${today}`, { token: t })).json ?? [];
  check('Liste des contrôles du jour', list.some((x) => x.id === okCtl.json?.id) && list.some((x) => x.id === gapCtl.json?.id));
  const notifs = (await call('GET', '/api/v1/notifications?size=20', { token: t })).json;
  const items = notifs?.content ?? notifs ?? [];
  check('Titulaire prévenu de l\'écart (notification)', Array.isArray(items) && items.some((n) => /écart/i.test((n.title ?? '') + (n.body ?? ''))));
}

// ================================================================== produits demandés
const pr = await call('POST', '/api/v1/product-requests', {
  token: c, body: { productName: 'Produit demandé ' + RUN, qty: 2, customer: 'Client smoke', phone: '771234567', note: 'Ordonnance' },
});
check('Produit demandé noté depuis la caisse', ok2xx(pr) && pr.json?.status === 'OPEN' && pr.json?.qty === 2, pr.status);
const prList = (await call('GET', '/api/v1/product-requests', { token: t })).json ?? [];
check('Liste des produits demandés', prList.some((r) => r.id === pr.json?.id));
const prUp = await call('PUT', `/api/v1/product-requests/${pr.json?.id}`, { token: t, body: { status: 'ORDERED', note: 'Commandé chez le grossiste' } });
check('Suivi : commandé', prUp.json?.status === 'ORDERED');
await call('PUT', `/api/v1/product-requests/${pr.json?.id}`, { token: t, body: { status: 'DROPPED' } });
check('Comptable : pas de saisie de produit demandé', (await call('POST', '/api/v1/product-requests', { token: compta, body: { productName: 'x' } })).status === 403);

// ================================================================== messagerie
const contacts = (await call('GET', '/api/v1/chat/contacts', { token: c })).json ?? [];
const owner = contacts.find((x) => /Awa/.test(x.name));
const assistantC = contacts.find((x) => /Moussa/.test(x.name));
check('Contacts de la pharmacie', !!owner && !!assistantC, contacts.length);
const me = (await call('GET', '/api/v1/chat/contacts', { token: t })).json?.find((x) => /Fatou/.test(x.name));
const ice = (await call('GET', '/api/v1/chat/ice', { token: c })).json;
check('Serveurs STUN / TURN pour les appels', Array.isArray(ice?.iceServers) && ice.iceServers.length >= 1);

const ticket = (await call('POST', '/api/v1/chat/stream-ticket', { token: t })).json?.ticket;
const live = ticket ? await stream('/api/v1/public/chat/events?k=' + encodeURIComponent(ticket)) : null;
check('Flux temps réel ouvert avec un ticket', live?.status === 200 && live.type.includes('text/event-stream'));
check('Ticket à usage unique', ticket && (await stream('/api/v1/public/chat/events?k=' + encodeURIComponent(ticket))).status >= 400);

const direct = (await call('POST', `/api/v1/chat/direct/${owner?.id}`, { token: c })).json;
const again = (await call('POST', `/api/v1/chat/direct/${owner?.id}`, { token: c })).json;
check('Conversation directe (sans doublon)', direct?.kind === 'DIRECT' && again?.id === direct?.id);
const text = 'Bonjour, rupture de Doliprane ' + RUN;
const sent = await call('POST', `/api/v1/chat/threads/${direct?.id}/messages`, { token: c, body: { kind: 'TEXT', body: text } });
check('Message envoyé', sent.json?.body === text);
const pushed = live ? await live.waitFor((e) => e.name === 'message' && e.data?.body === text) : null;
check('Message reçu en temps réel par le destinataire', !!pushed);
const unread = (await call('GET', '/api/v1/chat/unread', { token: t })).json?.unread;
check('Compteur de messages non lus', unread >= 1, unread);
const msgs = (await call('GET', `/api/v1/chat/threads/${direct?.id}/messages`, { token: t })).json ?? [];
check('Historique de la conversation', msgs.some((m) => m.id === sent.json?.id));
await call('POST', `/api/v1/chat/threads/${direct?.id}/read`, { token: t });
const th = (await call('GET', `/api/v1/chat/threads/${direct?.id}`, { token: t })).json;
check('Conversation marquée lue', th?.unread === 0);

const fd = new FormData();
fd.append('file', new Blob(['Bon de commande ' + RUN], { type: 'text/plain' }), 'bon-' + RUN + '.txt');
const file = await call('POST', `/api/v1/chat/threads/${direct?.id}/files`, { token: c, form: fd });
check('Fichier joint envoyé', file.json?.kind === 'FILE' && !!file.json?.mediaId && file.json?.fileName === 'bon-' + RUN + '.txt', file.status);
check('Suppression du message d\'un autre : refusée', refused(await call('DELETE', `/api/v1/chat/messages/${sent.json?.id}`, { token: t })));
const del = await call('DELETE', `/api/v1/chat/messages/${file.json?.id}`, { token: c });
check('Suppression de son propre message', ok2xx(del));

const group = (await call('POST', '/api/v1/chat/groups', { token: t, body: { title: 'Équipe du matin ' + RUN, members: [me?.id, assistantC?.id] } })).json;
check('Groupe créé (3 membres)', group?.kind === 'GROUP' && group?.members?.length === 3);
const gm = await call('POST', `/api/v1/chat/threads/${group?.id}/messages`, { token: a, body: { kind: 'TEXT', body: 'Présent ' + RUN } });
check('Message d\'un membre du groupe', ok2xx(gm));
check('Non-membre : conversation inaccessible', refused(await call('GET', `/api/v1/chat/threads/${group?.id}/messages`, { token: compta })));
const leave = await call('POST', `/api/v1/chat/threads/${group?.id}/leave`, { token: a });
check('Quitter un groupe', ok2xx(leave));

// appel vidéo : sonnerie, acceptation, signalisation WebRTC relayée, raccroché
const callR = await call('POST', '/api/v1/chat/calls', { token: c, body: { threadId: direct?.id, video: true } });
check('Appel vidéo lancé', ok2xx(callR) && callR.json?.video === true, callR.status);
const ring = live ? await live.waitFor((e) => e.name === 'call' && (e.data?.call?.id === callR.json?.id || e.data?.callId === callR.json?.id)) : null;
check('Le destinataire reçoit la sonnerie', !!ring);
const acc = await call('POST', `/api/v1/chat/calls/${callR.json?.id}/signal`, { token: t, body: { type: 'accept' } });
check('Appel accepté', ok2xx(acc));
const offer = await call('POST', `/api/v1/chat/calls/${callR.json?.id}/signal`, { token: c, body: { type: 'offer', to: owner?.id, payload: { type: 'offer', sdp: 'v=0 smoke' } } });
check('Offre WebRTC transmise', ok2xx(offer));
const sig = live ? await live.waitFor((e) => e.name === 'signal' && e.data?.payload?.sdp === 'v=0 smoke') : null;
check('Signalisation relayée en temps réel', !!sig);
check('Signal vers un non-participant : refusé', refused(await call('POST', `/api/v1/chat/calls/${callR.json?.id}/signal`, { token: c, body: { type: 'offer', to: randomUUID(), payload: {} } })));
await call('POST', `/api/v1/chat/calls/${callR.json?.id}/signal`, { token: c, body: { type: 'hangup' } });
const ended = live ? await live.waitFor((e) => e.name === 'call' && e.data?.type === 'ended' && e.data?.callId === callR.json?.id) : null;
check('Fin d\'appel signalée', !!ended);
const calls = (await call('GET', '/api/v1/chat/calls', { token: c })).json;
check('Journal des appels', Array.isArray(calls?.content ?? calls));
live?.close();

// ================================================================== cartes de visite
const cards = (await call('GET', '/api/v1/cards', { token: c })).json ?? [];
check('Cartes de visite de l\'équipe', cards.some((x) => /Awa/.test(x.name)) && cards.some((x) => /Fatou/.test(x.name)));
const myCard = await call('PUT', '/api/v1/cards/me', { token: c, body: { theme: 'emeraude', title: 'Caissière ' + RUN, showPhone: true } });
check('Ma carte enregistrée (thème, titre)', myCard.json?.data?.theme === 'emeraude' && myCard.json?.data?.title === 'Caissière ' + RUN);
check('Carte d\'un autre : réservée à la gestion des utilisateurs / RH', (await call('PUT', `/api/v1/cards/${owner?.id}`, { token: c, body: { theme: 'x' } })).status === 403);

// ================================================================== Mon espace et bureau RH
const prof = await call('GET', '/api/v1/me/desk/profile', { token: stag });
check('Mon espace : profil du stagiaire', ok2xx(prof));
const req = await call('POST', '/api/v1/me/desk/requests', { token: stag, body: { type: 'ATTESTATION', body: 'Attestation de stage ' + RUN } });
check('Demande à la direction envoyée', ok2xx(req) && req.json?.status === 'OPEN');
const deskList = (await call('GET', '/api/v1/staff-desk/requests', { token: rh })).json ?? [];
check('La RH voit la demande', deskList.some((r) => r.id === req.json?.id));
check('Le caissier ne voit pas les demandes du personnel', (await call('GET', '/api/v1/staff-desk/requests', { token: c })).status === 403);
const replied = await call('PUT', `/api/v1/staff-desk/requests/${req.json?.id}`, { token: rh, body: { status: 'DONE', reply: 'Attestation prête à l\'accueil' } });
check('Réponse de la RH', replied.json?.status === 'DONE');
const mine = (await call('GET', '/api/v1/me/desk/requests', { token: stag })).json ?? [];
check('Le stagiaire voit la réponse', mine.some((r) => r.id === req.json?.id && r.reply === 'Attestation prête à l\'accueil'));
const note = await call('POST', '/api/v1/staff-desk/notes', { token: rh, body: { title: 'Note de service ' + RUN, body: 'Inventaire samedi à 8 h', level: 'warning', startsOn: today } });
check('Note de service publiée', ok2xx(note));
const notes = (await call('GET', '/api/v1/me/desk/notes', { token: stag })).json ?? [];
check('Note visible dans Mon espace', notes.some((n) => n.id === note.json?.id));
await call('DELETE', `/api/v1/staff-desk/notes/${note.json?.id}`, { token: rh });

// ================================================================== registre du courrier
const past = new Date(Date.now() - 3 * 86400000).toISOString().slice(0, 10);
const mail = await call('POST', '/api/v1/mail-register', {
  token: t, body: { direction: 'IN', correspondent: 'Direction de la Pharmacie ' + RUN, subject: 'Inspection', reference: 'DPM/' + RUN, dueDate: past, channel: 'Courrier' },
});
check('Courrier arrivé enregistré (numéro attribué)', ok2xx(mail) && !!mail.json?.number, mail.json?.number);
const mails = (await call('GET', '/api/v1/mail-register', { token: t })).json ?? [];
check('Courrier en retard signalé', mails.some((m) => m.id === mail.json?.id && m.late === true));
const done = await call('PUT', `/api/v1/mail-register/${mail.json?.id}`, { token: t, body: { direction: 'IN', correspondent: 'Direction de la Pharmacie ' + RUN, subject: 'Inspection', status: 'DONE' } });
check('Courrier traité', done.json?.status === 'DONE' && done.json?.late === false);
check('Courrier : refusé au caissier', (await call('GET', '/api/v1/mail-register', { token: c })).status === 403);
await call('DELETE', `/api/v1/mail-register/${mail.json?.id}`, { token: t });

// ================================================================== audit financier
const audit = await call('GET', `/api/v1/financial-audit?month=${month}`, { token: compta });
check('Audit financier du mois (note et contrôles)', ok2xx(audit) && Number.isFinite(audit.json?.score) && audit.json?.checks?.length > 0,
  `${audit.json?.score}/100, ${audit.json?.checks?.length} contrôles`);
const chk = audit.json?.checks?.[0];
if (chk) {
  await call('POST', '/api/v1/financial-audit/reviews', { token: compta, body: { month, checkId: chk.id, note: 'Vu ' + RUN } });
  const again2 = (await call('GET', `/api/v1/financial-audit?month=${month}`, { token: compta })).json;
  check('Contrôle marqué vérifié', again2?.checks?.find((x) => x.id === chk.id)?.review?.note === 'Vu ' + RUN);
  await call('POST', '/api/v1/financial-audit/reviews', { token: compta, body: { month, checkId: chk.id, undo: true } });
}
check('Audit financier : refusé au caissier', (await call('GET', '/api/v1/financial-audit', { token: c })).status === 403);

// ================================================================== WhatsApp Business (réglages, sans envoi réel)
const wst = await call('GET', '/api/v1/whatsapp/status', { token: c });
check('État WhatsApp Business lisible à la caisse', ok2xx(wst));
const wset = await call('GET', '/api/v1/whatsapp/settings', { token: t });
check('Réglages WhatsApp (alertes ouverture / clôture de caisse)', ok2xx(wset)
  && Object.keys(wset.json?.alertLabels ?? {}).includes('CASH_SESSION_OPENED') && Object.keys(wset.json?.alertLabels ?? {}).includes('CASH_SESSION_CLOSED'));
check('Jeton jamais renvoyé par l\'API', !JSON.stringify(wset.json ?? {}).includes('access_token'));
check('Réglages WhatsApp refusés au caissier', (await call('GET', '/api/v1/whatsapp/settings', { token: c })).status === 403);
const badId = await call('PUT', '/api/v1/whatsapp/settings', { token: t, body: { phoneNumberId: 'abc' } });
check('Identifiant de numéro invalide refusé', badId.status === 400);

// ================================================================== numéros de facture
const nums = await call('POST', '/api/v1/documents/numbers', { token: t, body: { type: 'FAC', count: 2 } });
check('Numéros de facture réservés', ok2xx(nums), nums.status);

// ================================================================== inventaire à plusieurs téléphones
const inv = await call('POST', '/api/v1/inventories', { token: t, body: { name: 'Inventaire téléphones ' + RUN, location: 'SALES_FLOOR', scope: 'PARTIAL' } });
check('Inventaire créé', inv.status === 201);
const invId = inv.json?.id;
check('QR refusé avant le démarrage du comptage', refused(await call('POST', `/api/v1/inventories/${invId}/phone-session`, { token: t })));
await call('POST', `/api/v1/inventories/${invId}/start`, { token: t });
const qr = await call('POST', `/api/v1/inventories/${invId}/phone-session`, { token: t });
check('QR code des téléphones compteurs (12 h)', ok2xx(qr) && !!qr.json?.token && Date.parse(qr.json?.expiresAt) > Date.now() + 11 * 3600000);
const P = '/api/v1/public/inventory-phone';
check('Nom du compteur obligatoire', (await call('POST', P + '/join', { body: { token: qr.json?.token, name: 'A' } })).status === 400);
check('QR inconnu refusé', (await call('POST', P + '/join', { body: { token: 'faux-' + RUN, name: 'Intrus' } })).status === 401);
const j1 = (await call('POST', P + '/join', { body: { token: qr.json?.token, name: 'Compteur 1 ' + RUN } })).json;
const j2 = (await call('POST', P + '/join', { body: { token: qr.json?.token, name: 'Compteur 2 ' + RUN } })).json;
check('Deux téléphones reliés sans compte', !!j1?.counterToken && !!j2?.counterToken && j1.counterToken !== j2.counterToken);
const H1 = { 'X-Counter-Token': j1?.counterToken };
const H2 = { 'X-Counter-Token': j2?.counterToken };
const cat = (await call('GET', P + '/catalog', { headers: H1 })).json;
check('Liste des lots à compter sur le téléphone', cat?.items?.length > 0, cat?.items?.length);
const item = cat?.items?.find((x) => x.lotNo) ?? cat?.items?.[0];
const e1 = await call('POST', P + '/entries', { headers: H1, body: { itemId: item?.itemId, qty: 2, zone: item?.zone, clientKey: 'k1' } });
await call('POST', P + '/entries', { headers: H1, body: { itemId: item?.itemId, qty: 2, zone: item?.zone, clientKey: 'k1' } });
const e2 = await call('POST', P + '/entries', { headers: H2, body: { itemId: item?.itemId, qty: 1, zone: item?.zone, clientKey: 'k1' } });
check('Comptages envoyés par les deux téléphones', ok2xx(e1) && ok2xx(e2));
const st1 = (await call('GET', P + '/state', { headers: H1 })).json;
check('Renvoi du même comptage ignoré (1 seul enregistré)', st1?.mine?.length === 1 && Number(st1.mine[0].Qty) === 2);
check('Le lot apparaît comme compté pour l\'équipe', st1?.counted?.includes(item?.itemId));
await call('POST', P + '/unknowns', { headers: H2, body: { name: 'Produit inconnu ' + RUN, barcode: '999' + RUN.replace(/\D/g, '0'), qty: 1 } });
await call('POST', P + '/current', { headers: H2, body: { label: item?.name } });
const phones = (await call('GET', `/api/v1/inventories/${invId}/phones`, { token: t })).json;
check('Responsable : 2 compteurs suivis en direct', phones?.qrActive === true && phones?.counters?.length === 2
  && phones.counters.every((x) => x.entries === 1));
check('Produit inconnu signalé au responsable', phones?.unknowns?.some((u) => u.Name === 'Produit inconnu ' + RUN));
const unkId = phones?.unknowns?.[0]?.UnkID;
const dis = await call('POST', `/api/v1/inventories/${invId}/unknowns/${unkId}`, { token: t, body: { action: 'dismiss' } });
check('Signalement écarté', ok2xx(dis));
const c2 = phones?.counters?.find((x) => x.Name === 'Compteur 2 ' + RUN);
await call('DELETE', `/api/v1/inventories/${invId}/counters/${c2?.CounterID}`, { token: t });
check('Téléphone déconnecté par le responsable', (await call('GET', P + '/state', { headers: H2 })).status === 401);
await call('DELETE', `/api/v1/inventories/${invId}/phone-session`, { token: t });
check('QR désactivé : nouveau téléphone refusé', (await call('POST', P + '/join', { body: { token: qr.json?.token, name: 'Compteur 3' } })).status === 401);
check('Téléphone déjà relié : continue après désactivation du QR', ok2xx(await call('GET', P + '/state', { headers: H1 })));
const cancel = await call('POST', `/api/v1/inventories/${invId}/cancel`, { token: t });
check('Inventaire de test annulé (stock inchangé)', ok2xx(cancel));
check('Comptage refusé après annulation', refused(await call('POST', P + '/entries', { headers: H1, body: { itemId: item?.itemId, qty: 1, clientKey: 'k2' } })));

console.log(failures === 0 ? '\nParité IGS (igsapi.com/v2) : tous les contrôles sont OK' : `\n${failures} contrôle(s) en échec`);
process.exit(failures === 0 ? 0 : 1);
