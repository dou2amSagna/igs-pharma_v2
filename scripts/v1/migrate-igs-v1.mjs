#!/usr/bin/env node
// Reprise d'une pharmacie IGS v1 dans IGS v2 depuis son extraction MySQL (phpMyAdmin, .sql).
//
//   node scripts/v1/migrate-igs-v1.mjs <api> <code-pharmacie> <extraction.sql> [--apply] [--create "Nom"]
//
// Par défaut : contrôle à blanc (rien n'est enregistré) et rapport détaillé. --apply enregistre la reprise
// (rejouable sans doublon). --create crée la pharmacie si le code n'existe pas encore (titulaire « titulaire »).
// Identifiants de la console : variables CONSOLE_EMAIL / CONSOLE_PASSWORD (défaut : comptes de démonstration) et
// CONSOLE_TOTP si la double authentification est active (production).
// Export CSV des articles seulement (sans extraction phpMyAdmin) : le convertir d'abord avec csv-articles-to-dump.mjs.
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const apply = args.includes('--apply');
const createAt = args.indexOf('--create');
const createName = createAt >= 0 ? args[createAt + 1] : null;
const [base, code, file] = args.filter((a, i) => !a.startsWith('--') && (createAt < 0 || i !== createAt + 1));
if (!base || !code || !file) {
  console.error('Usage : node migrate-igs-v1.mjs <api> <code-pharmacie> <extraction.sql> [--apply] [--create "Nom"]');
  process.exit(1);
}
const email = process.env.CONSOLE_EMAIL ?? 'admin@igs-pharma.com';
const password = process.env.CONSOLE_PASSWORD ?? 'Admin@12345';

async function call(method, url, { token, body, form } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(base + url, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const type = res.headers.get('content-type') ?? '';
  return { status: res.status, json: type.includes('json') ? await res.json() : null };
}

const login = await call('POST', '/api/console/v1/auth/login', { body: { email, password, totpCode: process.env.CONSOLE_TOTP || undefined } });
const token = login.json?.accessToken;
if (!token) {
  console.error('Connexion à la console impossible', login.status, login.json?.detail ?? '');
  process.exit(1);
}
let tenant = (await call('GET', `/api/console/v1/tenants?q=${encodeURIComponent(code)}&size=50`, { token }))
  .json?.content?.find((t) => t.code.toUpperCase() === code.toUpperCase());
if (!tenant && createName) {
  const created = await call('POST', '/api/console/v1/tenants', { token, body: {
    code, info: { name: createName }, owner: { username: 'titulaire', firstName: 'Titulaire', lastName: createName },
  } });
  if (created.status !== 201) {
    console.error('Création de la pharmacie impossible', created.status, created.json?.detail ?? '');
    process.exit(1);
  }
  tenant = created.json.tenant;
  console.log(`Pharmacie ${code} créée (identifiants provisoires du titulaire : ${created.json.owner?.user?.username})`);
}
if (!tenant) {
  console.error(`Pharmacie ${code} introuvable (ajouter --create "Nom de la pharmacie")`);
  process.exit(1);
}

const form = new FormData();
form.append('file', new Blob([fs.readFileSync(file)], { type: 'application/sql' }), path.basename(file));
console.log(`${apply ? 'Reprise' : 'Contrôle à blanc'} de ${path.basename(file)} dans ${tenant.code} (${tenant.name})…`);
const started = Date.now();
const r = await call('POST', `/api/console/v1/tenants/${tenant.id}/migrations/igs-v1?apply=${apply}`, { token, form });
if (r.status !== 202) {
  console.error('Échec', r.status, r.json?.detail ?? r.json);
  process.exit(1);
}
// Tâche de fond : suivi toutes les 3 s
let job = r.json;
while (job.status === 'RUNNING') {
  await new Promise((ok) => setTimeout(ok, 3000));
  process.stdout.write('.');
  job = (await call('GET', `/api/console/v1/tenants/${tenant.id}/migrations/${job.id}`, { token })).json;
}
if (job.status !== 'DONE') {
  console.error('\nÉchec de la reprise :', job.error);
  process.exit(1);
}
const rep = job.report;
console.log(`\n${rep.applied ? 'REPRISE ENREGISTRÉE' : 'CONTRÔLE À BLANC (rien n\'est enregistré)'} en ${Math.round((Date.now() - started) / 1000)} s`);
console.log('\nPharmacie v1 :', Object.entries(rep.pharmacy).map(([k, v]) => `${k}=${v}`).join(' · '));
console.log('\nSource :', Object.entries(rep.source).map(([k, v]) => `${k} ${v}`).join(' · '));
console.log('\nRésultat :');
for (const [k, v] of Object.entries(rep.result)) console.log(`  ${k.padEnd(32)} ${v}`);
console.log(`\nComptes à recréer (mots de passe v1 non repris) : ${rep.usersToCreate.length}`);
for (const u of rep.usersToCreate) console.log(`  ${u.login} (${u.profile ?? '-'}, ${u.function ?? '-'}) ${u.name ?? ''}`);
console.log(`\nAnomalies : ${rep.anomalyCount}${rep.anomalyCount > rep.anomalies.length ? ` (${rep.anomalies.length} affichées)` : ''}`);
const report = path.join(path.dirname(file), `rapport-reprise-${tenant.code}${rep.applied ? '' : '-blanc'}.txt`);
fs.writeFileSync(report, rep.anomalies.join('\n') + '\n', 'utf8');
console.log(`Détail des anomalies : ${report}`);
