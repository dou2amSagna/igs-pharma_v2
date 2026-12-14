#!/usr/bin/env node
// Reprise d'une pharmacie PillTrack dans IGS Pharma v2 depuis son archive d'export (ZIP de CSV).
//
//   node scripts/pilltrack/migrate-pilltrack.mjs <api> <code-pharmacie> <export.zip> [options]
//
//   --apply                 enregistre la reprise (sinon : contrôle à blanc, rien n'est enregistré)
//   --refresh-stock         bascule : aligne le stock sur cet export (à utiliser avec l'export du soir de la bascule)
//   --all-products          reprend aussi les fiches « Jamais reçu » sans aucun mouvement
//   --mobile-money=WAVE     moyen d'IGS pour « Mobile Money » (WAVE ou ORANGE_MONEY)
//   --unit-fixes=CODE:N     boîte de N unités vendue à l'unité au prix public PillTrack (ex. PARACE9:100), séparées par des virgules
//   --source=meditect       archive Meditect convertie au format PillTrack (numéros MD- au lieu de PT-)
//   --create "Nom"          crée la pharmacie si le code n'existe pas (titulaire « titulaire »)
//
// Rejouable sans doublon. Identifiants de la console : CONSOLE_EMAIL, CONSOLE_PASSWORD et, si la double
// authentification est active (production), CONSOLE_TOTP (code à 6 chiffres de l'application d'authentification).
// Le rapport complet est écrit à côté de l'archive : rapport-reprise-<code>[-blanc].json et .txt.
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const flag = (name) => args.includes('--' + name);
const opt = (name, def) => {
  const a = args.find((x) => x.startsWith('--' + name + '='));
  return a ? a.slice(name.length + 3) : def;
};
const createAt = args.indexOf('--create');
const createName = createAt >= 0 ? args[createAt + 1] : null;
const [base, code, file] = args.filter((a, i) => !a.startsWith('--') && (createAt < 0 || i !== createAt + 1));
if (!base || !code || !file) {
  console.error('Usage : node migrate-pilltrack.mjs <api> <code-pharmacie> <export.zip> [--apply] [--refresh-stock] [--all-products] '
    + '[--mobile-money=WAVE] [--unit-fixes=CODE:N] [--create "Nom"]');
  process.exit(1);
}
const email = process.env.CONSOLE_EMAIL ?? 'admin@igs-pharma.com';
const password = process.env.CONSOLE_PASSWORD ?? 'Admin@12345';
const totpCode = process.env.CONSOLE_TOTP || undefined;

async function call(method, url, { token, body, form } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const res = await fetch(base + url, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const type = res.headers.get('content-type') ?? '';
  return { status: res.status, json: type.includes('json') ? await res.json() : null };
}

const login = await call('POST', '/api/console/v1/auth/login', { body: { email, password, totpCode } });
const token = login.json?.accessToken;
if (!token) {
  console.error('Connexion à la console impossible', login.status, login.json?.detail ?? '',
    login.status === 401 && !totpCode ? '(double authentification active ? définir CONSOLE_TOTP)' : '');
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
  console.log(`Pharmacie ${code} créée (titulaire : ${created.json.owner?.user?.username}, mot de passe provisoire envoyé par la console)`);
}
if (!tenant) {
  console.error(`Pharmacie ${code} introuvable (la créer dans la console, ou ajouter --create "Nom de la pharmacie")`);
  process.exit(1);
}

const apply = flag('apply');
const params = new URLSearchParams({
  apply: String(apply), refreshStock: String(flag('refresh-stock')), allProducts: String(flag('all-products')),
  mobileMoney: opt('mobile-money', 'WAVE'), source: opt('source', 'pilltrack').toUpperCase(),
});
const srcLabel = params.get('source') === 'MEDITECT' ? 'Meditect' : 'PillTrack';
if (opt('unit-fixes')) params.set('unitFixes', opt('unit-fixes'));
const form = new FormData();
form.append('file', new Blob([fs.readFileSync(file)], { type: 'application/zip' }), path.basename(file));
console.log(`${apply ? 'REPRISE' : 'Contrôle à blanc'} de ${path.basename(file)} dans ${tenant.code} (${tenant.name}) : ${params}`);
const started = Date.now();
const r = await call('POST', `/api/console/v1/tenants/${tenant.id}/migrations/pilltrack?${params}`, { token, form });
if (r.status !== 202) {
  console.error('Échec', r.status, r.json?.detail ?? r.json);
  process.exit(1);
}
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
console.log(`\n${rep.applied ? 'REPRISE ENREGISTRÉE' : 'CONTRÔLE À BLANC (rien n\'est enregistré)'} en ${Math.round((Date.now() - started) / 1000)} s`
  + ` · export ${srcLabel} du ${rep.exportedAt ?? '?'}`);
console.log('\nRésultat :');
for (const [k, v] of Object.entries(rep.result)) console.log(`  ${k.padEnd(34)} ${v}`);
console.log(`\nContrôles (export ${srcLabel} → IGS) :`);
let gaps = 0;
for (const c of rep.checks) {
  const ok = c.expected === c.imported;
  if (!ok) gaps++;
  console.log(`  ${ok ? 'OK    ' : 'ÉCART '} ${c.label.padEnd(44)} ${String(c.expected).padStart(10)} → ${String(c.imported).padStart(10)}`);
}
console.log(`\nPersonnel de l’archive (${rep.usersToCreate.length}) : comptes à créer dans IGS s’ils n’existent pas encore`);
for (const u of rep.usersToCreate) console.log(`  ${u.nom} <${u.email ?? '-'}> : ${u.rolePillTrack} → profil ${u.profilIgs}`);
console.log(`\nAnomalies : ${rep.anomalyCount}`);
for (const a of rep.anomalies) console.log('  - ' + a);
const out = path.join(path.dirname(path.resolve(file)), `rapport-reprise-${tenant.code}${rep.applied ? '' : '-blanc'}`);
fs.writeFileSync(out + '.json', JSON.stringify(rep, null, 2), 'utf8');
fs.writeFileSync(out + '.txt', rep.anomalies.join('\n') + '\n', 'utf8');
console.log(`\nRapport : ${out}.json`);
process.exit(gaps ? 2 : 0);
