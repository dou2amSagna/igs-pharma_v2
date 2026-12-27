<template>
  <!-- Utilisateurs d'une pharmacie : création, rôles, suspension, mot de passe provisoire, droits individuels -->
  <div class="cxCard">
    <div class="cxCardHead"><h2>Utilisateurs</h2>
      <div class="cxRowBtns"><input v-model="q" type="search" placeholder="Rechercher…" style="max-width:200px">
        <button class="cxBtn primary" @click="openNew"><AppIcon name="plus" :size="14" />Nouvel utilisateur</button></div></div>
    <div v-if="!rows" class="skel" style="height:160px"></div>
    <div v-else class="cxScroll"><table class="cxTable">
      <thead><tr><th>Nom</th><th>Identifiant</th><th>Rôles</th><th>Équipe</th><th>Dernière connexion</th><th>État</th><th></th></tr></thead>
      <tbody>
        <tr v-for="u in shown" :key="u.id">
          <td><b>{{ u.firstName }} {{ u.lastName }}</b><small>{{ u.email || u.phone || '' }}</small></td>
          <td class="cxMono">{{ u.username }}</td>
          <td>{{ u.roles.map((r) => r.name).join(', ') || '—' }}</td>
          <td>{{ u.team || '—' }}</td>
          <td>{{ u.lastLoginAt ? fd(u.lastLoginAt) : 'jamais' }}</td>
          <td><span class="cxPill" :class="u.status === 'ACTIVE' ? 'ok' : 'bad'">{{ u.status === 'ACTIVE' ? 'Actif' : 'Suspendu' }}</span>
            <small v-if="u.mustChangePassword">mot de passe provisoire</small></td>
          <td><div class="cxRowBtns">
            <button class="cxLink" @click="openEdit(u)">Modifier</button>
            <button class="cxLink" @click="openOverrides(u)">Droits</button>
            <button class="cxLink" @click="resetPw(u)">Mot de passe</button>
            <button class="cxLink" :class="u.status === 'ACTIVE' ? 'bad' : ''" @click="toggle(u)">{{ u.status === 'ACTIVE' ? 'Suspendre' : 'Réactiver' }}</button>
          </div></td>
        </tr>
        <tr v-if="!shown.length"><td colspan="7" class="cxEmpty">Aucun utilisateur.</td></tr>
      </tbody></table></div>
  </div>

  <!-- création / modification -->
  <div v-if="ed" class="cxModalBack" @mousedown.self="ed = null"><div class="cxModal">
    <h2>{{ ed.id ? 'Modifier ' + ed.firstName + ' ' + ed.lastName : 'Nouvel utilisateur' }}</h2>
    <div class="cxForm">
      <div class="field"><label>Prénom *</label><input v-model="ed.firstName"></div>
      <div class="field"><label>Nom *</label><input v-model="ed.lastName"></div>
      <div v-if="!ed.id" class="field"><label>Identifiant de connexion *</label><input v-model="ed.username" placeholder="ex. awa.diop" autocomplete="off"></div>
      <div class="field"><label>E-mail (mot de passe provisoire envoyé)</label><input v-model="ed.email" type="email"></div>
      <div class="field"><label>Téléphone</label><input v-model="ed.phone"></div>
      <div class="field"><label>WhatsApp</label><input v-model="ed.whatsapp"></div>
      <div class="field"><label>Fonction</label><input v-model="ed.jobTitle" placeholder="Pharmacien assistant, caissière…"></div>
      <div class="field"><label>Équipe</label><select v-model="ed.team"><option value="">—</option><option>MATIN</option><option>SOIR</option><option>NUIT</option></select></div>
      <div class="field"><label>Matricule</label><input v-model="ed.matricule"></div>
      <div class="field full"><label>Rôles *</label>
        <div class="roleChips"><label v-for="r in roles" :key="r.id" class="cxChk"><input v-model="ed.roleIds" type="checkbox" :value="r.id"> {{ r.name }}</label></div></div>
    </div>
    <div class="cxModalFoot"><button class="cxBtn" @click="ed = null">Annuler</button><button class="cxBtn primary" @click="save">{{ ed.id ? 'Enregistrer' : 'Créer le compte' }}</button></div>
  </div></div>

  <!-- droits individuels -->
  <div v-if="ov" class="cxModalBack" @mousedown.self="ov = null"><div class="cxModal">
    <h2>Droits de {{ ov.user.firstName }} {{ ov.user.lastName }}</h2>
    <p class="cxSub">Les rôles donnent les droits ; ici, un droit est <b>ajouté</b> ou <b>retiré</b> pour cette personne seulement (avec une date de fin si besoin).</p>
    <table v-if="ov.list.length" class="cxTable"><thead><tr><th>Droit</th><th>Effet</th><th>Jusqu'au</th><th></th></tr></thead>
      <tbody><tr v-for="o in ov.list" :key="o.id"><td>{{ permLabel(o.permissionCode) }} <small class="cxMono">{{ o.permissionCode }}</small></td>
        <td><span class="cxPill" :class="o.granted ? 'ok' : 'bad'">{{ o.granted ? 'Ajouté' : 'Retiré' }}</span></td><td>{{ o.expiresAt ? fd(o.expiresAt) : 'sans limite' }}</td>
        <td><button class="cxLink bad" @click="removeOverride(o)">Supprimer</button></td></tr></tbody></table>
    <p v-else class="cxSub">Aucun droit individuel : la personne a exactement les droits de ses rôles.</p>
    <div class="cxForm" style="margin-top:12px">
      <div class="field full"><label>Droit</label><select v-model="ov.code"><option value="">Choisir…</option>
        <optgroup v-for="(list, mod) in permGroups" :key="mod" :label="mod"><option v-for="p in list" :key="p.code" :value="p.code">{{ p.description }}</option></optgroup></select></div>
      <div class="field"><label>Effet</label><select v-model="ov.granted"><option :value="true">Ajouter ce droit</option><option :value="false">Retirer ce droit</option></select></div>
      <div class="field"><label>Jusqu'au (facultatif)</label><input v-model="ov.until" type="date"></div>
    </div>
    <div class="cxModalFoot"><button class="cxBtn" @click="ov = null">Fermer</button><button class="cxBtn primary" :disabled="!ov.code" @click="addOverride">Appliquer</button></div>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';

const props = defineProps({ tenantId: { type: String, required: true }, code: { type: String, default: '' }, name: { type: String, default: '' } });
const ui = useUi();
const base = computed(() => '/tenants/' + props.tenantId);
const rows = ref(null), roles = ref([]), perms = ref([]), q = ref(''), ed = ref(null), ov = ref(null);
const shown = computed(() => {
  const s = q.value.toLowerCase().trim();
  return (rows.value || []).filter((u) => !s || [u.firstName, u.lastName, u.username, u.email, u.phone].join(' ').toLowerCase().includes(s));
});
const permGroups = computed(() => perms.value.reduce((a, p) => { (a[p.module] = a[p.module] || []).push(p); return a; }, {}));
const permLabel = (c) => (perms.value.find((p) => p.code === c) || {}).description || c;

async function load() {
  try {
    const [u, r, p] = await Promise.all([cj.get(base.value + '/users', { size: 200 }), cj.get(base.value + '/roles'), perms.value.length ? perms.value : cj.get('/permissions')]);
    rows.value = u.content || u; roles.value = r; perms.value = p;
  } catch (e) { ui.error(e); }
}
function openNew() { ed.value = { firstName: '', lastName: '', username: '', email: '', phone: '', whatsapp: '', jobTitle: '', team: '', matricule: '', roleIds: [] }; }
function openEdit(u) { ed.value = { ...u, email: u.email || '', phone: u.phone || '', whatsapp: u.whatsapp || '', jobTitle: u.jobTitle || '', team: u.team || '', matricule: u.matricule || '', roleIds: u.roles.map((r) => r.id) }; }
const blank = (v) => (v === '' || v === undefined ? null : v);
async function save() {
  const e = ed.value;
  if (!e.firstName || !e.lastName || (!e.id && !e.username) || !e.roleIds.length) { ui.toast('Prénom, nom, identifiant et au moins un rôle sont obligatoires.', true); return; }
  const info = { firstName: e.firstName, lastName: e.lastName, email: blank(e.email), phone: blank(e.phone), whatsapp: blank(e.whatsapp), matricule: blank(e.matricule), jobTitle: blank(e.jobTitle), team: blank(e.team), language: 'fr' };
  const r = await ui.run('Enregistrement…', async () => {
    if (e.id) {
      await cj.put(base.value + '/users/' + e.id, info);
      return cj.put(base.value + '/users/' + e.id + '/roles', { roleIds: e.roleIds });
    }
    return cj.post(base.value + '/users', { ...info, username: e.username.trim(), roleIds: e.roleIds });
  });
  if (!r) return;
  ed.value = null;
  if (r.temporaryPassword) await credentials('Compte créé', { ...r.user, whatsapp: info.whatsapp, phone: info.phone }, r);
  else ui.toast('Utilisateur enregistré.');
  load();
}

// ------------------------------------------------ transmission des identifiants (e-mail, WhatsApp, copie)
let appUrl = '';
const escH = (x) => String(x ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
/** Numéro international pour wa.me : un numéro sénégalais à 9 chiffres reçoit le préfixe 221. */
function waNumber(n) {
  let d = String(n || '').replace(/[^\d]/g, '').replace(/^00/, '');
  if (d.length === 9 && /^[37]/.test(d)) d = '221' + d;
  return d;
}
async function credentials(title, user, r) {
  if (!appUrl) appUrl = (await cj.get('/tenants-overview/app-url').catch(() => ({}))).url || location.origin;
  const link = appUrl.replace(/\/$/, '') + '/login' + (props.code ? '?pharmacie=' + encodeURIComponent(props.code) : '');
  const text = [`Bonjour ${user.firstName || ''},`, `Votre compte IGS Pharma${props.name ? ' (' + props.name + ')' : ''} :`,
    props.code ? `Code pharmacie : ${props.code}` : '', `Identifiant : ${user.username}`, `Mot de passe provisoire : ${r.temporaryPassword}`,
    'Il vous sera demandé de le changer à la première connexion.', `Connexion : ${link}`].filter(Boolean).join('\n');
  const phone = waNumber(user.whatsapp || user.phone);
  const mail = (r.whatsappSent ? 'Les identifiants partent automatiquement sur son WhatsApp (message IGS Pharma). ' : '') + (r.emailSent
    ? `Un e-mail a été mis en file d'envoi vers ${escH(user.email)}.` + (r.whatsappSent ? '' : ' S\'il n\'arrive pas, envoyez les identifiants par WhatsApp.')
    : (r.whatsappSent ? '' : 'Aucun e-mail renseigné : transmettez les identifiants par WhatsApp ou de vive voix.'));
  for (;;) {
    const choice = await ui.ask({ title, icon: 'lock',
      message: `Identifiant : <b>${escH(user.username)}</b><br>Mot de passe provisoire : <b style="font-size:17px;letter-spacing:1px">${escH(r.temporaryPassword)}</b><br>${mail}`
        + (phone ? `<br><small>WhatsApp : +${escH(phone)}</small>` : '<br><small>Aucun numéro sur la fiche : WhatsApp vous demandera le destinataire.</small>'),
      buttons: [{ label: 'Copier le message', value: 'copy', cls: 'secondary' }, { label: 'Envoyer par WhatsApp', value: 'wa', cls: 'primary' }, { label: 'Fermer', value: 'close', cls: 'secondary' }] });
    if (choice === 'wa') { window.open('https://wa.me/' + phone + '?text=' + encodeURIComponent(text), '_blank', 'noopener'); return; }
    if (choice !== 'copy') return;
    try { await navigator.clipboard.writeText(text); ui.toast('Message copié.'); } catch (e) { ui.toast('Copie impossible dans ce navigateur.', true); }
  }
}
async function resetPw(u) {
  if (!(await ui.confirm('Nouveau mot de passe', `Générer un mot de passe provisoire pour ${u.firstName} ${u.lastName} ? L'ancien ne fonctionnera plus.`, 'Générer'))) return;
  const r = await ui.run('…', () => cj.post(base.value + '/users/' + u.id + '/reset-password', {}));
  if (r) await credentials('Mot de passe provisoire', u, r);
  load();
}
async function toggle(u) {
  const on = u.status === 'ACTIVE';
  if (on && !(await ui.confirm('Suspendre', `Suspendre le compte de ${u.firstName} ${u.lastName} ? Ses sessions sont fermées.`, 'Suspendre', true))) return;
  if (await ui.run('…', () => cj.post(base.value + '/users/' + u.id + (on ? '/suspend' : '/activate'), {}))) load();
}
async function openOverrides(u) {
  const list = await ui.run('…', () => cj.get(base.value + '/users/' + u.id + '/permission-overrides'));
  if (list) ov.value = { user: u, list, code: '', granted: true, until: '' };
}
async function addOverride() {
  const o = ov.value;
  const r = await ui.run('…', () => cj.post(base.value + '/users/' + o.user.id + '/permission-overrides', { permissionCode: o.code, granted: o.granted, expiresAt: o.until ? o.until + 'T23:59:59Z' : null }));
  if (r) openOverrides(o.user);
}
async function removeOverride(x) {
  const o = ov.value;
  if (await ui.run('…', async () => { await cj.del(base.value + '/users/' + o.user.id + '/permission-overrides/' + x.id); return true; })) openOverrides(o.user);
}
onMounted(load);
</script>

<style scoped>
.roleChips { display: flex; flex-wrap: wrap; gap: 8px 16px; padding: 6px 0; }
</style>
