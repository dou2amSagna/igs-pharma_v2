#!/usr/bin/env node
// Classement du catalogue d'une pharmacie selon le référentiel IGS : catégories (rayons de base R1 à R22), rubrique,
// famille de produit et, avec --rayons, rayons physiques R1 à R22 pour les articles qui n'en ont pas.
//
//   node scripts/catalog/classify-catalog.mjs <api> <code-pharmacie> <dossier-rapport> [--apply] [--rayons]
//
//   --apply    enregistre (sinon : contrôle à blanc, rien n'est enregistré)
//   --rayons   crée aussi les rayons R1 à R22 et y range les articles sans rayon
//
// Seuls les champs vides sont remplis ; stock, prix, codes et ventes ne changent pas. Rejouable.
// Identifiants de la console : CONSOLE_EMAIL, CONSOLE_PASSWORD et, si la double authentification est active
// (production), CONSOLE_TOTP. Rapport écrit dans le dossier indiqué : classement-<code>[-blanc].json et .csv
// (une ligne par article : méthode, catégorie, fiche du référentiel, champs remplis) : à garder, il permet de relire
// les articles « à vérifier » et sert de trace pour revenir en arrière.
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const flag = (name) => args.includes('--' + name);
const [base, code, dir] = args.filter((a) => !a.startsWith('--'));
if (!base || !code || !dir) {
  console.error('Usage : node classify-catalog.mjs <api> <code-pharmacie> <dossier-rapport> [--apply] [--rayons]');
  process.exit(1);
}
const email = process.env.CONSOLE_EMAIL ?? 'admin@igs-pharma.com';
const password = process.env.CONSOLE_PASSWORD ?? 'Admin@12345';
const totpCode = process.env.CONSOLE_TOTP || undefined;

async function call(method, url, { token, body } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(base + url, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: r.status, json };
}

const login = await call('POST', '/api/console/v1/auth/login', { body: { email, password, totpCode } });
if (login.status !== 200 || !login.json?.accessToken) {
  console.error('Connexion à la console refusée', login.status, login.json?.detail ?? '');
  process.exit(1);
}
const token = login.json.accessToken;
const list = (await call('GET', `/api/console/v1/tenants?q=${encodeURIComponent(code)}&size=50`, { token })).json;
const tenant = (list?.content ?? list?.items ?? list ?? []).find((t) => t.code?.toUpperCase() === code.toUpperCase());
if (!tenant) {
  console.error(`Pharmacie ${code} introuvable`);
  process.exit(1);
}
const apply = flag('apply'), shelves = flag('rayons');
console.log(`CLASSEMENT du catalogue de ${tenant.code} (${tenant.name ?? ''}) : ${apply ? 'ENREGISTREMENT' : 'contrôle à blanc'}${shelves ? ', avec les rayons R1 à R22' : ''}`);
const r = await call('POST', `/api/console/v1/tenants/${tenant.id}/catalog/classify?apply=${apply}&shelves=${shelves}`, { token });
if (r.status !== 200) {
  console.error('Échec', r.status, JSON.stringify(r.json).slice(0, 400));
  process.exit(1);
}
const rep = r.json;
const LABEL = { CATEGORIE: 'catégorie déjà choisie', RUBRIQUE: 'rubrique déjà saisie', LIEE: 'fiche liée au référentiel', CODE: 'code-barres',
  NOM: 'nom identique', CH_IB: 'article CH / IB (R7)', APPROCHE: 'nom approché', FORME: 'forme lue dans le nom', MARQUE: 'nom commercial',
  NON_CLASSE: 'sans indice (à classer à la main)' };
const REVIEW = new Set(['APPROCHE', 'FORME', 'MARQUE', 'CH_IB']);
console.log(`\nArticles : ${rep.products} · déjà classés : ${rep.alreadyClassified} · examinés : ${rep.examined}`);
console.log(`Champs ${apply ? 'remplis' : 'à remplir'} : catégorie ${rep.categorySet}, rubrique ${rep.rubricSet}, famille ${rep.familySet}, rayon ${rep.shelfSet}`);
console.log(`Catégories ${apply ? 'créées' : 'à créer'} : ${rep.categoriesCreated} · rayons ${apply ? 'créés' : 'à créer'} : ${rep.shelvesCreated}`);
console.log('\nMéthodes :');
for (const [m, n] of Object.entries(rep.byMethod)) console.log(`  ${(LABEL[m] ?? m).padEnd(36)} ${String(n).padStart(6)}${REVIEW.has(m) ? '   à vérifier' : ''}`);
console.log('\nPar catégorie :');
for (const [c, n] of Object.entries(rep.byCategory)) {
  const any = rep.lines.find((l) => l.code === c);
  console.log(`  ${c.padEnd(4)} ${(any?.category ?? '').padEnd(48)} ${String(n).padStart(6)}`);
}
fs.mkdirSync(dir, { recursive: true });
const out = path.join(dir, `classement-${tenant.code}${apply ? '' : '-blanc'}`);
fs.writeFileSync(out + '.json', JSON.stringify(rep, null, 2), 'utf8');
const q = (v) => '"' + String(v ?? '').replace(/"/g, '""') + '"';
const csv = ['Article;Méthode;À vérifier;Code;Catégorie;Famille;Fiche du référentiel;Indice;Champs remplis;Identifiant']
  .concat(rep.lines.map((l) => [l.product, LABEL[l.method] ?? l.method, REVIEW.has(l.method) || l.method === 'NON_CLASSE' ? 'oui' : '',
    l.code, l.category, l.family, l.reference, l.detail, l.fields, l.productId].map(q).join(';')));
fs.writeFileSync(out + '.csv', '\uFEFF' + csv.join('\r\n') + '\r\n', 'utf8');
console.log(`\nRapport : ${out}.json et .csv`);
