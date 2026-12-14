#!/usr/bin/env node
// Création d'une pharmacie depuis sa fiche (JSON) : identité et coordonnées, compte titulaire, autres comptes
// (profil au choix), logo et couleurs. Rejouable : ce qui existe déjà est mis à jour ou laissé tel quel.
//
//   node scripts/onboarding/create-pharmacy.mjs <api> <fiche.json> [--apply]
//
// Sans --apply : contrôle à blanc (rien n'est créé). Identifiants de la console : CONSOLE_EMAIL, CONSOLE_PASSWORD et,
// si la double authentification est active (production), CONSOLE_TOTP.
//
// Fiche (données réelles : la garder hors de Git, à côté des fichiers de la pharmacie) :
//   { "code": "PH-XXX", "info": { "name": "...", "ninea": "...", "address": "...", "city": "...", "phone": "...", ... },
//     "owner": { "username": "...", "firstName": "...", "lastName": "...", "phone": "..." },
//     "roles": [ { "code": "AUXILIAIRE", "name": "Auxiliaire", "permissions": ["pos:sell", "stock:read"] } ],   (profils propres, facultatif)
//     "users": [ { "username": "caisse", "firstName": "...", "lastName": "...", "role": "CAISSIER" } ],
//     "logo": "logo.jpg", "branding": { "primaryColor": "#2E3A8C", "secondaryColor": "#3BB54A", "legalMentions": "..." } }
// Aucun email n'est donné aux comptes : les mots de passe provisoires ne partent pas chez le pharmacien avant la
// remise des accès. Ils sont écrits dans acces-<code>-<serveur>.txt à côté de la fiche, jamais à l'écran.
import fs from 'node:fs';
import path from 'node:path';

const args = process.argv.slice(2);
const apply = args.includes('--apply');
const [base, fichePath] = args.filter((a) => !a.startsWith('--'));
if (!base || !fichePath) {
  console.error('Usage : node create-pharmacy.mjs <api> <fiche.json> [--apply]');
  process.exit(1);
}
const fiche = JSON.parse(fs.readFileSync(fichePath, 'utf8'));
const dir = path.dirname(path.resolve(fichePath));
const email = process.env.CONSOLE_EMAIL ?? 'admin@igs-pharma.com';
const password = process.env.CONSOLE_PASSWORD ?? 'Admin@12345';

async function call(method, url, { token, body, form } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body) headers['Content-Type'] = 'application/json';
  const r = await fetch(base + url, { method, headers, body: form ?? (body ? JSON.stringify(body) : undefined) });
  const text = await r.text();
  let json = null;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: r.status, json };
}
const fail = (what, r) => {
  console.error(`${what} : échec ${r.status}`, typeof r.json === 'object' ? (r.json?.detail ?? JSON.stringify(r.json).slice(0, 300)) : r.json);
  process.exit(1);
};
const list = (j) => j?.content ?? j?.items ?? (Array.isArray(j) ? j : []);

const login = await call('POST', '/api/console/v1/auth/login', { body: { email, password, totpCode: process.env.CONSOLE_TOTP || undefined } });
if (login.status !== 200 || !login.json?.accessToken) fail('Connexion à la console', login);
const token = login.json.accessToken;
const host = new URL(base).hostname.replace(/[^a-z0-9.-]/gi, '_');
const accessFile = path.join(dir, `acces-${fiche.code}-${host}.txt`);
const secrets = [];
const keep = (u, role) => {
  if (!u?.temporaryPassword) return;
  secrets.push(`${new Date().toISOString()}  ${base}  pharmacie ${fiche.code}  identifiant ${u.user.username} (${role})  `
    + `mot de passe provisoire ${u.temporaryPassword}  valable jusqu'au ${u.temporaryPasswordExpiresAt}`);
};

console.log(`${apply ? 'CRÉATION / MISE À JOUR' : 'CONTRÔLE À BLANC'} de la pharmacie ${fiche.code} (${fiche.info?.name}) sur ${base}`);
let tenant = list((await call('GET', `/api/console/v1/tenants?q=${encodeURIComponent(fiche.code)}&size=50`, { token })).json)
  .find((t) => t.code?.toUpperCase() === fiche.code.toUpperCase());
if (!tenant) {
  console.log(`- pharmacie absente : ${apply ? 'création' : 'à créer'} avec le titulaire « ${fiche.owner.username} »`);
  if (apply) {
    const r = await call('POST', '/api/console/v1/tenants', { token, body: {
      code: fiche.code, info: fiche.info, defaultLanguage: 'fr', currencyCode: 'XOF', timezone: 'Africa/Dakar',
      owner: { ...fiche.owner, email: undefined },
    } });
    if (r.status !== 201) fail('Création de la pharmacie', r);
    tenant = r.json.tenant;
    keep(r.json.owner, 'TITULAIRE');
  }
} else {
  console.log(`- pharmacie déjà créée (statut ${tenant.status}) : coordonnées ${apply ? 'mises à jour' : 'à mettre à jour'}`);
  if (apply) {
    const r = await call('PUT', `/api/console/v1/tenants/${tenant.id}/info`, { token, body: fiche.info });
    if (r.status !== 200) fail('Mise à jour des coordonnées', r);
  }
}

if (tenant) {
  const roles = (await call('GET', `/api/console/v1/tenants/${tenant.id}/roles`, { token })).json;
  for (const r of fiche.roles ?? []) {
    if (roles.some((x) => x.code === r.code)) {
      console.log(`- profil « ${r.name} » déjà présent`);
      continue;
    }
    console.log(`- profil « ${r.name} » (${r.permissions.length} droits) : ${apply ? 'créé' : 'à créer'}`);
    if (apply) {
      const res = await call('POST', `/api/console/v1/tenants/${tenant.id}/roles`, { token, body: {
        code: r.code, name: r.name, templateCode: r.templateCode ?? null, permissions: r.permissions,
      } });
      if (res.status !== 201 && res.status !== 200) fail(`Création du profil ${r.code}`, res);
      roles.push(res.json);
    } else {
      roles.push({ code: r.code, name: r.name, id: null });
    }
  }
  const users = list((await call('GET', `/api/console/v1/tenants/${tenant.id}/users?size=200`, { token })).json);
  for (const u of fiche.users ?? []) {
    const role = roles.find((r) => r.code === u.role || r.templateCode === u.role);
    if (!role) fail(`Profil ${u.role} introuvable`, { status: 404, json: roles.map((r) => r.code).join(', ') });
    if (users.some((x) => x.username?.toLowerCase() === u.username.toLowerCase())) {
      console.log(`- compte « ${u.username} » déjà présent`);
      continue;
    }
    console.log(`- compte « ${u.username} » (${role.name}) : ${apply ? 'créé' : 'à créer'}`);
    if (apply) {
      const r = await call('POST', `/api/console/v1/tenants/${tenant.id}/users`, { token, body: {
        username: u.username, firstName: u.firstName, lastName: u.lastName, phone: u.phone, jobTitle: u.jobTitle,
        roleIds: [role.id],
      } });
      if (r.status !== 201) fail(`Création du compte ${u.username}`, r);
      keep(r.json, u.role);
    }
  }
  const branding = (await call('GET', `/api/console/v1/tenants/${tenant.id}/branding`, { token })).json;
  if (fiche.branding) {
    console.log(`- couleurs et mentions : ${apply ? 'enregistrées' : 'à enregistrer'}`);
    if (apply) {
      const r = await call('PUT', `/api/console/v1/tenants/${tenant.id}/branding`, { token, body: fiche.branding });
      if (r.status !== 200) fail('Couleurs et mentions', r);
    }
  }
  if (fiche.logo && !branding?.logoMediaId) {
    const file = path.resolve(dir, fiche.logo);
    console.log(`- logo ${path.basename(file)} : ${apply ? 'téléversé' : 'à téléverser'}`);
    if (apply) {
      const ext = path.extname(file).toLowerCase();
      const type = ext === '.png' ? 'image/png' : ext === '.webp' ? 'image/webp' : 'image/jpeg';
      const form = new FormData();
      form.append('file', new Blob([fs.readFileSync(file)], { type }), 'logo' + ext);
      const r = await call('POST', `/api/console/v1/tenants/${tenant.id}/branding/logo`, { token, form });
      if (r.status !== 200) fail('Téléversement du logo', r);
    }
  } else if (fiche.logo) {
    console.log('- logo déjà en place');
  }
}

if (secrets.length) {
  fs.appendFileSync(accessFile, secrets.join('\n') + '\n', { encoding: 'utf8', mode: 0o600 });
  console.log(`\n${secrets.length} mot(s) de passe provisoire(s) écrit(s) dans ${accessFile} (à changer à la première connexion)`);
}
console.log(tenant ? `\nPharmacie ${tenant.code} : ${tenant.id}` : '');
