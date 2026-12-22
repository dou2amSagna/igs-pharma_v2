<template>
  <PageHead :compact="embedded" title="Équipe et droits" sub="Créez les comptes de votre équipe, affectez chaque personne à un profil, accordez-lui des droits en plus, suspendez un compte.">
    <button class="btn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouveau compte</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Equipe" empty-icon="shield">
    <template #cell-Name="{ row }">
      <div style="display:flex;align-items:center;gap:8px"><span class="avatar" style="background:var(--soft);color:var(--price)">
        <AuthImage v-if="row.AvatarURL" :url="row.AvatarURL" /><template v-else>{{ String(row.Name || 'U').charAt(0).toUpperCase() }}</template></span>
        <span><b>{{ row.Name }}</b><small class="uSub">{{ row.Username }}{{ row.UserUUID === session.user.id ? ' · vous' : '' }}</small></span></div>
    </template>
    <template #cell-Role="{ row }">
      <select class="roleSel" :value="row.RoleID" :disabled="!canEditRole(row)" :title="roleLock(row)" :aria-label="'Profil de ' + row.Name" @change="changeRole(row, $event)">
        <option v-if="!row.RoleID" value="">-</option>
        <option v-for="r in roleChoices(row)" :key="r.id" :value="r.id">{{ r.name }}</option>
      </select>
    </template>
    <template #cell-Overrides="{ row }">
      <button class="btn secondary sm" :disabled="row.Owner" :title="row.Owner ? 'Le titulaire a toujours tous les droits de son profil' : 'Accorder ou retirer des droits'" @click="openRights(row)">
        <AppIcon name="shield" :size="13" />Droits<span v-if="(row.Overrides || []).length" class="pfBadge">{{ row.Overrides.length }}</span></button>
    </template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Modifier les coordonnées" @click="edit = { ...row }"><AppIcon name="edit" :size="14" /></button>
      <button v-if="canTouch(row)" class="rowBtn" title="Réinitialiser le mot de passe" @click="resetPw(row)"><AppIcon name="lock" :size="14" /></button>
      <button v-if="row.UserUUID !== session.user.id && canTouch(row)" class="rowBtn del" :title="row.Status === 'Active' ? 'Suspendre le compte' : 'Réactiver le compte'" @click="toggle(row)"><AppIcon :name="row.Status === 'Active' ? 'x' : 'check'" :size="14" /></button>
    </template>
  </DataTable>
  <p class="fHint" style="margin-top:8px">Un changement de profil ou de droits s'applique à la prochaine connexion de la personne (ou au plus tard dans quelques minutes). Le titulaire a toujours tous les droits.</p>

  <!-- droits individuels, groupés par module -->
  <AppModal v-if="rt" :title="'Droits de ' + rt.user.Name" icon="shield" size="lg" @close="rt = null">
    <p class="fHint" style="margin-top:0">Profil <b>{{ rt.user.Role || '-' }}</b> : les interrupteurs montrent ses droits. Changez-en un pour faire une exception à son profil
      (<span class="exTag ok">autorisé</span> en plus, <span class="exTag no">refusé</span> en moins).</p>
    <div v-if="!rt.catalog" class="skel" style="height:300px"></div>
    <template v-else>
      <div class="rtTools"><input v-model="rt.q" type="search" placeholder="Rechercher un droit..." aria-label="Rechercher un droit"><label class="chk"><input v-model="rt.onlyEx" type="checkbox"> Exceptions seulement</label></div>
      <div v-for="g in groups" :key="g.module" class="rtGroup">
        <h4>{{ g.label }} <small>{{ g.on }}/{{ g.items.length }}</small></h4>
        <div v-for="p in g.items" :key="p.code" class="rtRow" :class="{ ex: p.ov }">
          <label class="switch" :class="{ dis: busy === p.code || !canGrant(p) }">
            <input type="checkbox" :checked="p.on" :disabled="busy === p.code || !canGrant(p)" @change="setRight(p, $event.target.checked)"><span class="tr"></span>
            <span class="rtLbl">{{ p.description }}<small>{{ p.code }}{{ p.mobileAllowed ? '' : ' · ordinateur seulement' }}</small></span>
          </label>
          <span v-if="p.ov" class="exTag" :class="p.ov.granted ? 'ok' : 'no'">{{ p.ov.granted ? 'autorisé' : 'refusé' }}</span>
          <button v-if="p.ov" class="rowBtn" title="Revenir au droit du profil" :disabled="busy === p.code" @click="resetRight(p)"><AppIcon name="refresh" :size="13" /></button>
        </div>
      </div>
      <p v-if="!groups.length" class="fHint">Aucun droit ne correspond.</p>
    </template>
    <template #footer>
      <button class="btn secondary" :disabled="!rt.overrides.length || !!busy" @click="resetAll"><AppIcon name="refresh" :size="15" />Revenir aux droits du profil</button>
      <button class="btn primary" @click="rt = null">Fermer</button>
    </template>
  </AppModal>

  <!-- coordonnées (l'identifiant, le profil et le mot de passe se gèrent ailleurs) -->
  <AppModal v-if="edit" :title="'Modifier ' + edit.Name" icon="edit" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Prénom *</label><input v-model="edit.FirstName" type="text"></div>
      <div class="field"><label>Nom *</label><input v-model="edit.LastName" type="text"></div>
      <div class="field"><label>E-mail</label><input v-model="edit.Email" type="email"></div>
      <div class="field"><label>Téléphone</label><input v-model="edit.Phone" type="tel"></div>
      <div class="field"><label>WhatsApp</label><input v-model="edit.WhatsApp" type="tel"></div>
      <div class="field"><label>Fonction</label><input v-model="edit.JobTitle" type="text"></div>
      <div class="field"><label>Équipe</label><input v-model="edit.Team" type="text" placeholder="MATIN, SOIR..."></div>
      <div class="field"><label>Matricule</label><input v-model="edit.Matricule" type="text"></div>
    </div>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <!-- nouveau compte : mot de passe provisoire montré à la création (et envoyé par e-mail s'il y en a un) -->
  <AppModal v-if="nw" title="Nouveau compte" icon="plus" @close="nw = null">
    <div class="fGrid">
      <div class="field"><label>Prénom *</label><input v-model="nw.FirstName" type="text" @input="suggestLogin"></div>
      <div class="field"><label>Nom *</label><input v-model="nw.LastName" type="text" @input="suggestLogin"></div>
      <div class="field"><label>Identifiant de connexion *</label><input v-model="nw.Username" type="text" autocomplete="off" placeholder="ex. awa.diop" @input="nw.loginTouched = true"></div>
      <div class="field"><label>Profil *</label><select v-model="nw.NewRoleID"><option v-for="r in roleChoices({})" :key="r.id" :value="r.id">{{ r.name }}</option></select></div>
      <div class="field"><label>E-mail</label><input v-model="nw.Email" type="email" placeholder="reçoit le mot de passe provisoire"></div>
      <div class="field"><label>Téléphone</label><input v-model="nw.Phone" type="tel"></div>
      <div class="field"><label>WhatsApp</label><input v-model="nw.WhatsApp" type="tel"></div>
      <div class="field"><label>Fonction</label><input v-model="nw.JobTitle" type="text" placeholder="Caissière, préparateur..."></div>
      <div class="field"><label>Équipe</label><input v-model="nw.Team" type="text" placeholder="MATIN, SOIR..."></div>
    </div>
    <p class="fHint">Un mot de passe provisoire est créé : il s'affiche une seule fois (envoi possible par WhatsApp) et part par e-mail si l'adresse est renseignée. La personne le change à sa première connexion.</p>
    <template #footer><button class="btn primary" @click="create"><AppIcon name="check" :size="15" />Créer le compte</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AuthImage from '../components/AuthImage.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { fmtDate } from '../utils/format.js';

const session = useSession();
// embedded : affiché dans l'onglet « Équipe et droits » d'Administration (en-tête réduit aux boutons)
defineProps({ embedded: Boolean });
const ui = useUi();
const rows = ref(null);
const roleList = ref([]);
const edit = ref(null);
const nw = ref(null);
const rt = ref(null);
const busy = ref('');
const cols = [
  { key: 'Name', label: 'Nom', wrap: true }, { key: 'Username', label: 'Identifiant', hidden: true }, { key: 'Email', label: 'E-mail', hidden: true },
  { key: 'Role', label: 'Profil', filter: false }, { key: 'Overrides', label: 'Droits', filter: false, format: (v) => (v || []).length },
  { key: 'LastLogin', label: 'Dernière connexion', format: fmtDate }, { key: 'Status', label: 'Statut' }
];
const MODULES = { CAISSE: 'Caisse', CATALOGUE: 'Catalogue', STOCK: 'Stock', ACHATS: 'Achats', INVENTAIRE: 'Inventaire', CONFORMITE: 'Conformité',
  CLIENTS: 'Clients', FINANCE: 'Finances', RH: 'Personnel (RH)', ADMIN: 'Administration', DEPOTS: 'Dépôts', BOUTIQUE: 'Boutique en ligne' };

// moi : titulaire (tous les droits) ou responsable délégué (n'accorde que ce qu'il a)
const iAmOwner = computed(() => !!session.permissions.admin);
const myPerms = computed(() => new Set(session.permissions.javaPermissions || []));
const canTouch = (row) => iAmOwner.value || !row.Owner;
function roleChoices(row) {
  if (iAmOwner.value) return roleList.value;
  // un délégué n'attribue ni le profil titulaire ni un profil plus large que ses propres droits
  return roleList.value.filter((r) => r.id === row.RoleID || (r.code !== 'TITULAIRE' && r.permissions.every((p) => myPerms.value.has(p))));
}
function roleLock(row) {
  if (row.UserUUID === session.user.id) return 'Votre propre profil se change par l\'équipe IGS';
  if (row.Owner && !iAmOwner.value) return 'Seul le titulaire peut changer ce profil';
  return 'Changer le profil';
}
const canEditRole = (row) => row.UserUUID !== session.user.id && canTouch(row);

async function load() {
  const r = await ui.run('Chargement...', () => api.get('/users'));
  if (r) { rows.value = r.rows; roleList.value = r.roleList || []; }
}
async function changeRole(row, ev) {
  const role = roleList.value.find((r) => r.id === ev.target.value);
  if (!role || role.id === row.RoleID) return;
  const ok = await ui.ask({ title: 'Changer de profil', icon: 'shield', message: row.Name + ' passe au profil « ' + role.name + ' » : ses droits deviennent ceux de ce profil'
    + ((row.Overrides || []).length ? ', plus ses ' + row.Overrides.length + ' exception(s)' : '') + '. Effet à sa prochaine connexion.',
    buttons: [{ label: 'Annuler', value: false, cls: 'secondary' }, { label: 'Changer', value: true, cls: 'primary' }] });
  if (!ok) { ev.target.value = row.RoleID; return; }
  const r = await ui.run('Changement de profil...', () => api.put('/users/' + encodeURIComponent(row.UserUUID) + '/role', { RoleID: role.id }));
  if (r) { ui.toast(row.Name + ' : profil ' + role.name + '.'); Object.assign(row, { Role: role.name, RoleID: role.id, RoleIDs: [role.id], Profile: role.code, Owner: role.code === 'TITULAIRE' }); }
  else ev.target.value = row.RoleID;
}

// ---------------------------------------------------------------- droits individuels
async function openRights(row) {
  rt.value = { user: row, catalog: null, overrides: [...(row.Overrides || [])], q: '', onlyEx: false };
  const [c, o] = await Promise.all([api.get('/users/rights/catalog'), api.get('/users/' + encodeURIComponent(row.UserUUID) + '/rights')]).catch((e) => { ui.error(e); return [null, null]; });
  if (!c || !rt.value) { rt.value = null; return; }
  rt.value.catalog = c.rows;
  rt.value.overrides = o.rows || [];
}
const roleDefaults = computed(() => {
  if (!rt.value) return new Set();
  const ids = rt.value.user.RoleIDs || [rt.value.user.RoleID];
  return new Set(roleList.value.filter((r) => ids.includes(r.id)).flatMap((r) => r.permissions));
});
const groups = computed(() => {
  const x = rt.value;
  if (!x || !x.catalog) return [];
  const q = x.q.trim().toLowerCase();
  const ov = new Map(x.overrides.map((o) => [o.permissionCode, o]));
  const out = new Map();
  for (const p of x.catalog) {
    const o = ov.get(p.code);
    if (x.onlyEx && !o) continue;
    if (q && !(p.description + ' ' + p.code).toLowerCase().includes(q)) continue;
    const on = o ? o.granted : roleDefaults.value.has(p.code);
    if (!out.has(p.module)) out.set(p.module, { module: p.module, label: MODULES[p.module] || p.module, items: [], on: 0 });
    const g = out.get(p.module);
    g.items.push({ ...p, on, ov: o || null, base: roleDefaults.value.has(p.code) });
    if (on) g.on++;
  }
  return [...out.values()];
});
// un délégué ne peut accorder qu'un droit qu'il a ; le retirer reste possible
const canGrant = (p) => iAmOwner.value || p.on || myPerms.value.has(p.code);
function syncRow() { const x = rt.value; if (x) x.user.Overrides = [...x.overrides]; }
async function setRight(p, value) {
  const x = rt.value;
  busy.value = p.code;
  try {
    if (value === p.base) {
      // retour au droit du profil : l'exception disparaît
      if (p.ov) { await api.del('/users/' + encodeURIComponent(x.user.UserUUID) + '/rights/' + p.ov.id); x.overrides = x.overrides.filter((o) => o.id !== p.ov.id); }
    } else {
      const o = await api.post('/users/' + encodeURIComponent(x.user.UserUUID) + '/rights', { code: p.code, granted: value });
      x.overrides = [...x.overrides.filter((y) => y.permissionCode !== p.code), o];
    }
    syncRow();
  } catch (e) { ui.error(e); } finally { busy.value = ''; }
}
async function resetRight(p) {
  const x = rt.value;
  busy.value = p.code;
  try { await api.del('/users/' + encodeURIComponent(x.user.UserUUID) + '/rights/' + p.ov.id); x.overrides = x.overrides.filter((o) => o.id !== p.ov.id); syncRow(); }
  catch (e) { ui.error(e); } finally { busy.value = ''; }
}
async function resetAll() {
  const x = rt.value;
  const ok = await ui.ask({ title: 'Revenir aux droits du profil', icon: 'refresh', message: 'Retirer les ' + x.overrides.length + ' exception(s) de ' + x.user.Name + ' ? Ses droits redeviennent ceux du profil « ' + (x.user.Role || '-') + ' ».',
    buttons: [{ label: 'Annuler', value: false, cls: 'secondary' }, { label: 'Revenir au profil', value: true, cls: 'primary' }] });
  if (!ok) return;
  busy.value = '*';
  try {
    for (const o of [...x.overrides]) { await api.del('/users/' + encodeURIComponent(x.user.UserUUID) + '/rights/' + o.id); x.overrides = x.overrides.filter((y) => y.id !== o.id); }
    ui.toast('Droits du profil rétablis pour ' + x.user.Name + '.');
  } catch (e) { ui.error(e); } finally { busy.value = ''; syncRow(); }
}

// ---------------------------------------------------------------- coordonnées, mot de passe, statut
async function save() {
  const u = edit.value;
  if (!String(u.FirstName || '').trim() || !String(u.LastName || '').trim()) { ui.toast('Le prénom et le nom sont obligatoires.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/users', { ...u, Role: u.RoleID ? u.Role : '' }));
  if (ok) { ui.toast('Coordonnées enregistrées.'); edit.value = null; load(); }
}
async function resetPw(u) {
  const ok = await ui.ask({ title: 'Réinitialiser le mot de passe', icon: 'lock', message: 'Un mot de passe provisoire est créé pour ' + u.Username + ' : il devra le changer à sa prochaine connexion.',
    buttons: [{ label: 'Annuler', value: false, cls: 'secondary' }, { label: 'Réinitialiser', value: true, cls: 'primary' }] });
  if (!ok) return;
  const r = await ui.run('Réinitialisation...', () => api.post('/users/' + encodeURIComponent(u.UserUUID) + '/password', {}));
  if (r) ui.toast('Mot de passe réinitialisé.');
}
async function toggle(u) {
  const r = await ui.run('Mise à jour...', () => api.post('/users/' + encodeURIComponent(u.UserUUID) + '/toggle'));
  if (r) { ui.toast(r.status === 'Active' ? 'Compte réactivé.' : 'Compte suspendu : la personne ne peut plus se connecter.'); load(); }
}

// ---------------------------------------------------------------- nouveau compte
const ascii = (s) => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '');
function openNew() {
  const def = roleChoices({}).find((r) => r.code === 'CAISSIER') || roleChoices({})[0] || {};
  nw.value = { FirstName: '', LastName: '', Username: '', NewRoleID: def.id || '', Email: '', Phone: '', WhatsApp: '', JobTitle: '', Team: '', loginTouched: false };
}
// identifiant proposé « prenom.nom », tant qu'il n'a pas été tapé à la main
function suggestLogin() {
  const n = nw.value;
  if (n && !n.loginTouched) n.Username = [ascii(n.FirstName.split(/\s+/)[0]), ascii(n.LastName)].filter(Boolean).join('.');
}
async function create() {
  const n = nw.value;
  if (!n.FirstName.trim() || !n.LastName.trim()) { ui.toast('Le prénom et le nom sont obligatoires.', true); return; }
  if (!n.Username.trim()) { ui.toast('Indiquez l\'identifiant de connexion.', true); return; }
  if (!n.NewRoleID) { ui.toast('Choisissez le profil.', true); return; }
  const r = await ui.run('Création du compte...', () => api.post('/users', { ...n, FirstName: n.FirstName.trim(), LastName: n.LastName.trim() }));
  if (r) { ui.toast('Compte ' + n.Username.trim().toLowerCase() + ' créé.'); nw.value = null; load(); }
}

onMounted(load);
</script>

<style scoped>
.uSub { display: block; color: var(--muted); font-size: 11.5px; font-weight: 500; }
.roleSel { padding: 5px 8px; border: 1px solid var(--line2); border-radius: var(--r-sm); background: var(--input); color: var(--ink); font: inherit; font-size: 12.5px; max-width: 190px; }
.roleSel:disabled { opacity: .65; cursor: not-allowed; }
.rtTools { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 8px; }
.rtTools input[type=search] { flex: 1; min-width: 180px; border: 1px solid var(--line2); border-radius: var(--r-sm); padding: 8px 11px; font: inherit; background: var(--input); color: var(--ink); }
.rtGroup { margin-top: 10px; }
.rtGroup h4 { margin: 0 0 4px; font-size: 13px; color: var(--price); display: flex; gap: 6px; align-items: baseline; }
.rtGroup h4 small { color: var(--muted); font-weight: 600; }
.rtRow { display: flex; align-items: center; gap: 8px; padding: 6px 8px; border-radius: var(--r-sm); }
.rtRow:nth-child(even) { background: var(--soft); }
.rtRow.ex { box-shadow: inset 3px 0 0 var(--brand); }
.rtRow .switch { flex: 1; min-width: 0; font-weight: 500; }
.rtRow .switch.dis { opacity: .55; cursor: not-allowed; }
.rtLbl { display: flex; flex-direction: column; min-width: 0; }
.rtLbl small { color: var(--muted); font-size: 11px; }
.exTag { font-size: 11px; font-weight: 800; padding: 2px 7px; border-radius: 99px; white-space: nowrap; }
.exTag.ok { background: color-mix(in srgb, var(--ok, #16a34a) 15%, transparent); color: var(--ok, #16a34a); }
.exTag.no { background: color-mix(in srgb, var(--danger) 14%, transparent); color: var(--danger); }
</style>
