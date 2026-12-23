<template>
  <div class="cxPage">
    <div class="cxTop"><h1>IGS Dico</h1><button class="cxBtn" @click="loadOv(); if (tab === 'users' && uTenant) loadUsers()"><AppIcon name="refresh" :size="13" />Actualiser</button></div>
    <p class="cxSub">Médicaments, cours, dictionnaires et bibliothèque du menu « IGS Dico » des pharmacies. Sans réglage, une pharmacie a la formule
      <b>Pro</b>. Une formule échue passe en Gratuit ; un accès suspendu retire le menu IGS Dico (pharmacie entière ou un utilisateur).</p>
    <div v-if="!ov" class="skel" style="height:260px"></div>
    <template v-else>
      <div class="cxKpis">
        <div class="cxKpi"><small>Pharmacies en Pro</small><b>{{ num(ov.pharmaciesByPlan.PRO) }}</b><span>Premium {{ num(ov.pharmaciesByPlan.PREMIUM) }} · Gratuit {{ num(ov.pharmaciesByPlan.FREE) }}</span></div>
        <div class="cxKpi" :class="{ warn: ov.pharmaciesSuspended || ov.pharmaciesExpired }"><small>Pharmacies suspendues</small><b>{{ num(ov.pharmaciesSuspended) }}</b><span>{{ ov.pharmaciesExpired ? ov.pharmaciesExpired + ' formule(s) échue(s), en Gratuit' : 'Aucune formule échue' }}</span></div>
        <div class="cxKpi"><small>Utilisateurs avec accès</small><b>{{ num(usersWith) }}</b><span>Pro {{ num(ov.usersByPlan.PRO) }} · Premium {{ num(ov.usersByPlan.PREMIUM) }} · Gratuit {{ num(ov.usersByPlan.FREE) }}{{ ov.usersWithoutAccess ? ' · ' + ov.usersWithoutAccess + ' sans accès' : '' }}</span></div>
        <div class="cxKpi"><small>Contenus de la bibliothèque</small><b>{{ cat ? num(items.length) : '…' }}</b><span v-if="cat">Gratuit {{ num(byLevel.FREE) }} · Premium {{ num(byLevel.PREMIUM) }} · Pro {{ num(byLevel.PRO) }}</span><span v-else>{{ catErr ? 'Lecture impossible' : 'Lecture d\'IGS Dico…' }}</span></div>
      </div>
      <p class="cxSub" style="margin-top:-4px">Pharmacies réelles en activité et leurs comptes actifs (hors démonstration).</p>
      <div class="cxTabs"><button v-for="t in TABS" :key="t.k" :class="{ on: tab === t.k }" @click="tab = t.k">{{ t.l }}</button></div>

      <!-- ===================================================== pharmacies -->
      <div v-if="tab === 'ph'" class="cxCard">
        <div class="cxFilters">
          <input v-model="q" type="search" placeholder="Rechercher : nom ou identifiant de la pharmacie…">
          <select v-model="fPlan"><option value="">Toutes les formules</option><option v-for="p in PLANS" :key="p.k" :value="p.k">{{ p.l }}</option></select>
          <select v-model="fState"><option value="">Tous les accès</option><option value="open">Ouverts</option><option value="susp">Suspendus</option><option value="exp">Formule échue</option><option value="default">Formule d'office (jamais réglée)</option></select>
          <select v-model="fDemo"><option value="real">Pharmacies réelles</option><option value="">Réelles et démonstration</option></select>
        </div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Pharmacie</th><th>Formule IGS Dico</th><th>Échéance</th><th>Accès</th><th class="r">Utilisateurs</th><th>Dernier réglage</th><th></th></tr></thead>
          <tbody><tr v-for="t in phRows" :key="t.tenantId">
            <td><b>{{ t.name }}</b> <span v-if="t.demo" class="cxPill demo">Démo</span><small>{{ t.code }}{{ ['ACTIVE', 'TRIAL'].includes(t.status) ? '' : ' · pharmacie désactivée' }}</small></td>
            <td><span class="cxPill" :class="planCls(t.plan)">{{ planLbl(t.plan) }}</span><small v-if="!t.configured">d'office</small></td>
            <td>{{ t.expiresOn ? fdate(t.expiresOn) : '—' }}</td>
            <td><span class="cxPill" :class="t.suspended ? 'bad' : t.expired ? 'warn' : 'ok'">{{ t.suspended ? 'Suspendu' : t.expired ? 'Échue : Gratuit' : 'Ouvert' }}</span><small v-if="t.suspended && t.reason">{{ t.reason }}</small></td>
            <td class="r">{{ t.users }}<small v-if="t.usersSuspended || t.usersOwnPlan">{{ [t.usersSuspended ? t.usersSuspended + ' suspendu(s)' : '', t.usersOwnPlan ? t.usersOwnPlan + ' formule propre' : ''].filter(Boolean).join(' · ') }}</small></td>
            <td>{{ t.updatedAt ? fd(dt(t.updatedAt)) : '—' }}<small>{{ t.updatedBy || '' }}</small></td>
            <td><div class="cxRowBtns"><button class="cxBtn sm" :disabled="!canSub" :title="canSub ? '' : 'Réservé aux administrateurs, configurateurs et commerciaux'" @click="editPh(t)">Modifier</button><button class="cxBtn sm" @click="openUsers(t)">Utilisateurs</button></div></td></tr>
            <tr v-if="!phRows.length"><td colspan="7" class="cxEmpty">Aucune pharmacie ne correspond.</td></tr></tbody></table></div>
      </div>

      <!-- ===================================================== utilisateurs -->
      <div v-if="tab === 'users'" class="cxCard">
        <div class="cxFilters">
          <select v-model="uTenant" @change="loadUsers"><option value="">Choisir une pharmacie…</option><option v-for="t in tenantsSorted" :key="t.tenantId" :value="t.tenantId">{{ t.name }} ({{ t.code }})</option></select>
          <input v-model="uq" type="search" placeholder="Rechercher un utilisateur…">
        </div>
        <template v-if="uTen">
          <p class="cxSub">Formule de la pharmacie : <b>{{ planLbl(uTen.plan) }}</b>{{ uTen.suspended ? ' · accès suspendu pour toute la pharmacie' : uTen.expired ? ' · échue, en Gratuit' : '' }}.
            Une formule propre remplace celle de la pharmacie pour cet utilisateur ; « Suspendre » lui retire IGS Dico sans toucher à son compte IGS Pharma.</p>
          <div class="cxScroll"><table class="cxTable"><thead><tr><th>Utilisateur</th><th>Compte IGS Pharma</th><th>Formule IGS Dico</th><th>Accès effectif</th><th></th></tr></thead>
            <tbody><tr v-for="u in uRows" :key="u.userId">
              <td><b>{{ u.name || u.username }}</b><small>{{ u.username }}{{ u.roles.length ? ' · ' + u.roles.join(', ') : '' }}</small></td>
              <td><span class="cxPill" :class="u.status === 'ACTIVE' ? 'ok' : 'bad'">{{ u.status === 'ACTIVE' ? 'Actif' : 'Compte suspendu' }}</span><small>{{ u.lastLoginAt ? 'Connexion le ' + fd(dt(u.lastLoginAt)) : 'Jamais connecté' }}</small></td>
              <td><select :value="u.plan || ''" :disabled="!canSub || savingU === u.userId" @change="setUser(u, { plan: $event.target.value || null, suspended: u.suspended })">
                <option value="">Celle de la pharmacie ({{ planLbl(uTen.plan) }})</option><option v-for="p in PLANS" :key="p.k" :value="p.k">{{ p.l }}</option></select></td>
              <td><span class="cxPill" :class="u.enabled ? planCls(u.effectivePlan) : 'bad'">{{ effLbl(u) }}</span><small v-if="u.updatedBy">réglé par {{ u.updatedBy }}</small></td>
              <td><div class="cxRowBtns"><button class="cxBtn sm" :class="u.suspended ? '' : 'danger'" :disabled="!canSub || savingU === u.userId" @click="setUser(u, { plan: u.plan, suspended: !u.suspended })">{{ u.suspended ? 'Rouvrir' : 'Suspendre' }}</button></div></td></tr>
              <tr v-if="!uRows.length"><td colspan="5" class="cxEmpty">{{ users === null ? 'Chargement…' : 'Aucun utilisateur ne correspond.' }}</td></tr></tbody></table></div>
        </template>
        <p v-else class="cxEmpty">Choisissez une pharmacie pour régler l'accès de ses utilisateurs.</p>
      </div>

      <!-- ===================================================== contenus -->
      <div v-if="tab === 'content'" class="cxCard">
        <div v-if="catErr" class="cxAlert bad">{{ catErr }} <button class="cxLink" @click="loadCatalog">Réessayer</button></div>
        <p v-else-if="!cat" class="cxEmpty">Lecture des contenus d'IGS Dico…</p>
        <template v-else>
          <div class="cxFilters">
            <input v-model="cq" type="search" placeholder="Rechercher : titre, catégorie, identifiant…">
            <select v-model="cType"><option value="">Tous les types</option><option v-for="(l, k) in TYPE" :key="k" :value="k">{{ l }}</option></select>
            <select v-model="cLevel"><option value="">Tous les niveaux</option><option v-for="p in PLANS" :key="p.k" :value="p.k">{{ p.l }}</option></select>
            <label class="cxChk"><input v-model="cChanged" type="checkbox"> Niveau changé par IGS ({{ changedCount }})</label>
          </div>
          <p class="cxSub">Un contenu s'ouvre aux utilisateurs dont la formule atteint son niveau : Gratuit = {{ num(openTo('FREE')) }} utilisateur(s),
            Premium = {{ num(openTo('PREMIUM')) }}, Pro = {{ num(openTo('PRO')) }}. Les fiches médicaments et pathologies ont leurs propres parties réservées (onglet Formules).</p>
          <div class="cxScroll"><table class="cxTable"><thead><tr><th>Contenu</th><th>Type</th><th>Niveau d'accès</th><th class="r">Ouvert à</th></tr></thead>
            <tbody><tr v-for="c in cRows.slice(0, cShown)" :key="c.id">
              <td><b>{{ c.title }}</b><small>{{ [c.cat, c.id].filter(Boolean).join(' · ') }}</small></td>
              <td>{{ TYPE[c.type] || c.type || '—' }}</td>
              <td><select :value="c.level" :disabled="!canWrite || savingC === c.id" @change="setContent(c, $event.target.value)"><option v-for="p in PLANS" :key="p.k" :value="p.k">{{ p.l }}</option></select>
                <small v-if="c.level !== c.base">changé (IGS Dico : {{ planLbl(c.base) }}) · <button class="cxLink" :disabled="!canWrite" @click="setContent(c, c.base)">rétablir</button></small></td>
              <td class="r">{{ num(openTo(c.level)) }} util.</td></tr>
              <tr v-if="!cRows.length"><td colspan="4" class="cxEmpty">Aucun contenu ne correspond.</td></tr></tbody></table></div>
          <button v-if="cRows.length > cShown" class="cxBtn" style="margin-top:10px" @click="cShown += 100">Afficher plus ({{ cRows.length - cShown }} de plus)</button>
        </template>
      </div>

      <!-- ===================================================== formules -->
      <template v-if="tab === 'plans'">
        <div class="cxGrid3">
          <div v-for="p in plansView" :key="p.code" class="cxCard">
            <div class="cxCardHead"><h2>{{ p.name }}</h2><span class="cxPill" :class="planCls(p.code)">Niveau {{ p.level }}</span></div>
            <ul class="plInc"><li v-for="x in p.includes" :key="x">{{ x }}</li></ul>
            <p class="cxSub" style="margin:10px 0 0">{{ num(ov.pharmaciesByPlan[p.code]) }} pharmacie(s) · {{ num(ov.usersByPlan[p.code]) }} utilisateur(s){{ cat ? ' · ' + num(byLevel[p.code]) + ' contenu(s) de ce niveau' : '' }}</p>
          </div>
        </div>
        <p class="cxSub">Dans IGS Pharma, la formule IGS Dico est réglée ici (pas de paiement Wave / Orange Money dans IGS Dico) ; l'encaissement suit l'abonnement de la pharmacie (Pharmacies › Abonnement).</p>
      </template>
    </template>

    <!-- réglage d'une pharmacie -->
    <div v-if="ed" class="cxModalBack" @mousedown.self="ed = null"><div class="cxModal" style="width:min(540px, 100%)">
      <h2>IGS Dico · {{ ed.name }}</h2>
      <div class="cxForm">
        <div class="field"><label>Formule</label><select v-model="ed.plan"><option v-for="p in PLANS" :key="p.k" :value="p.k">{{ p.l }}</option></select></div>
        <div class="field"><label>Échéance (vide : sans échéance)</label><input v-model="ed.expiresOn" type="date"></div>
        <label class="cxChk full"><input v-model="ed.suspended" type="checkbox"> Suspendre IGS Dico pour toute la pharmacie</label>
        <div v-if="ed.suspended" class="field full"><label>Motif affiché aux utilisateurs</label><input v-model="ed.reason" maxlength="300" placeholder="ex. abonnement à renouveler"></div>
      </div>
      <p class="cxSub" style="margin-top:10px">Échéance passée : la pharmacie passe en Gratuit. Suspendu : le menu IGS Dico disparaît à la prochaine connexion et IGS Dico est refusé dès sa prochaine ouverture.</p>
      <div class="cxModalFoot"><button class="cxBtn" @click="ed = null">Annuler</button><button class="cxBtn primary" @click="savePh">Enregistrer</button></div>
    </div></div>
  </div>
</template>

<script setup>
// Administration d'IGS Dico dans la console : formule et suspension des pharmacies et des utilisateurs, niveau des
// contenus (Gratuit, Premium, Pro), formules. Les contenus sont lus dans IGS Dico lui-même (cadre caché
// /igs-dico/index.html?catalog=1, voir public/igs-dico/embed.js) ; le serveur garde les niveaux changés par IGS.
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { cj } from '../../utils/consoleApi.js';
import { dt } from '../../backend/mappers.js';
import { num, fd, fdate } from './fmt.js';

const props = defineProps({ me: { type: Object, default: null } });
const ui = useUi();
const PLANS = [{ k: 'FREE', l: 'Gratuit' }, { k: 'PREMIUM', l: 'Premium' }, { k: 'PRO', l: 'Pro' }];
const PLAN_NAME = { FREE: 'Gratuit', PREMIUM: 'Grand public Premium', PRO: 'Professionnel' };
const TYPE = { lecon: 'Leçon animée', cours: 'Support PDF', pdf: 'PDF', article: 'Article', video: 'Vidéo', anim: 'Animation' };
const TABS = [{ k: 'ph', l: 'Pharmacies' }, { k: 'users', l: 'Utilisateurs' }, { k: 'content', l: 'Contenus' }, { k: 'plans', l: 'Formules' }];
const LEVEL = { FREE: 0, PREMIUM: 1, PRO: 2 };
const role = computed(() => (props.me && props.me.roleCode) || '');
const canSub = computed(() => ['SUPER_ADMIN', 'CONFIGURATOR', 'SALES'].includes(role.value));
const canWrite = computed(() => ['SUPER_ADMIN', 'CONFIGURATOR'].includes(role.value));
const planLbl = (p) => (PLANS.find((x) => x.k === p) || { l: p || '—' }).l;
const planCls = (p) => ({ PRO: 'info', PREMIUM: 'ok', FREE: '' }[p] || '');
const fold = (s) => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();

const tab = ref('ph'), ov = ref(null);
async function loadOv() { try { ov.value = await cj.get('/dico'); } catch (e) { ui.error(e); } }
const usersWith = computed(() => (ov.value ? PLANS.reduce((a, p) => a + (ov.value.usersByPlan[p.k] || 0), 0) : 0));
const openTo = (level) => (ov.value ? PLANS.filter((p) => LEVEL[p.k] >= LEVEL[level]).reduce((a, p) => a + (ov.value.usersByPlan[p.k] || 0), 0) : 0);

// ------------------------------------------------------------------------------------------- pharmacies
const q = ref(''), fPlan = ref(''), fState = ref(''), fDemo = ref('real');
const phRows = computed(() => {
  const qq = fold(q.value).trim();
  return (ov.value ? ov.value.tenants : []).filter((t) => {
    if (fDemo.value === 'real' && t.demo) return false;
    if (qq && !fold(t.name + ' ' + t.code).includes(qq)) return false;
    if (fPlan.value && t.plan !== fPlan.value) return false;
    if (fState.value === 'open') return !t.suspended && !t.expired;
    if (fState.value === 'susp') return t.suspended;
    if (fState.value === 'exp') return t.expired && !t.suspended;
    if (fState.value === 'default') return !t.configured;
    return true;
  });
});
const ed = ref(null);
function editPh(t) { ed.value = { tenantId: t.tenantId, name: t.name, plan: t.plan, expiresOn: t.expiresOn || '', suspended: t.suspended, reason: t.reason || '' }; }
async function savePh() {
  const e = ed.value;
  if (e.suspended && !String(e.reason).trim() && !(await ui.confirm('Suspendre sans motif', 'Les utilisateurs verront seulement « IGS Dico est suspendu pour votre pharmacie ». Continuer ?', 'Suspendre'))) return;
  const r = await ui.run('Enregistrement…', () => cj.put('/dico/tenants/' + e.tenantId, { plan: e.plan, suspended: !!e.suspended, reason: e.reason || null, expiresOn: e.expiresOn || null }));
  if (r === undefined) return;
  ed.value = null;
  ui.toast(r.suspended ? `IGS Dico suspendu pour ${r.name}.` : `${r.name} : formule ${planLbl(r.plan)}${r.expired ? ' (échue : Gratuit)' : ''}.`);
  await loadOv();
  if (uTenant.value === r.tenantId) loadUsers();
}

// ------------------------------------------------------------------------------------------- utilisateurs
const uTenant = ref(''), users = ref(null), uq = ref(''), savingU = ref('');
const tenantsSorted = computed(() => (ov.value ? ov.value.tenants.filter((t) => !t.demo || fDemo.value !== 'real' || t.tenantId === uTenant.value) : []));
const uTen = computed(() => (ov.value && uTenant.value ? ov.value.tenants.find((t) => t.tenantId === uTenant.value) : null));
const uRows = computed(() => { const qq = fold(uq.value).trim(); return (users.value || []).filter((u) => !qq || fold(u.name + ' ' + u.username + ' ' + u.roles.join(' ')).includes(qq)); });
function openUsers(t) { tab.value = 'users'; uTenant.value = t.tenantId; loadUsers(); }
let uSeq = 0;
async function loadUsers() {
  const n = ++uSeq, id = uTenant.value;
  users.value = null;
  if (!id) { users.value = []; return; }
  try { const r = await cj.get('/dico/tenants/' + id + '/users'); if (n === uSeq) users.value = r; } catch (e) { if (n === uSeq) { users.value = []; ui.error(e); } }
}
function effLbl(u) {
  if (u.status !== 'ACTIVE') return 'Compte suspendu';
  if (u.reason === 'PHARMACY_SUSPENDED') return 'Pharmacie suspendue';
  if (u.reason === 'USER_SUSPENDED') return 'Suspendu';
  return planLbl(u.effectivePlan) + (u.reason === 'EXPIRED' ? ' (formule échue)' : '');
}
async function setUser(u, body) {
  savingU.value = u.userId;
  try {
    const r = await ui.run('…', () => cj.put('/dico/tenants/' + uTenant.value + '/users/' + u.userId, body));
    if (r === undefined) { users.value = [...users.value]; return; }
    users.value = users.value.map((x) => (x.userId === r.userId ? r : x));
    ui.toast(`${r.name || r.username} : ${effLbl(r)}.`);
    loadOv();
  } finally { savingU.value = ''; }
}

// ------------------------------------------------------------------------------------------- contenus
const cat = ref(null), catErr = ref(''), cq = ref(''), cType = ref(''), cLevel = ref(''), cChanged = ref(false), cShown = ref(100), savingC = ref('');
const overrides = computed(() => Object.fromEntries(((ov.value && ov.value.contents) || []).map((c) => [c.contentId, c.access])));
const items = computed(() => (cat.value ? cat.value.items.map((c) => ({ ...c, base: c.access, level: overrides.value[c.id] || c.access })) : []));
const byLevel = computed(() => { const m = { FREE: 0, PREMIUM: 0, PRO: 0 }; items.value.forEach((c) => { m[c.level] = (m[c.level] || 0) + 1; }); return m; });
const changedCount = computed(() => items.value.filter((c) => c.level !== c.base).length);
const cRows = computed(() => {
  const qq = fold(cq.value).trim();
  return items.value.filter((c) => (!cType.value || c.type === cType.value) && (!cLevel.value || c.level === cLevel.value)
    && (!cChanged.value || c.level !== c.base) && (!qq || fold(c.title + ' ' + c.cat + ' ' + c.id).includes(qq)));
});
let catFrame = null, catListener = null, catTimer = null;
function dropCatalogFrame() {
  clearTimeout(catTimer);
  if (catListener) window.removeEventListener('message', catListener);
  if (catFrame) catFrame.remove();
  catFrame = null; catListener = null;
}
function loadCatalog() {
  dropCatalogFrame();
  catErr.value = '';
  const f = document.createElement('iframe');
  f.style.display = 'none';
  f.title = 'Catalogue IGS Dico';
  f.src = '/igs-dico/index.html?catalog=1';
  catListener = (ev) => {
    if (!catFrame || ev.source !== catFrame.contentWindow || ev.origin !== location.origin) return;
    if (!ev.data || ev.data.type !== 'igs-dico:catalog') return;
    cat.value = { items: ev.data.items || [], plans: ev.data.plans || [] };
    dropCatalogFrame();
  };
  catTimer = setTimeout(() => { dropCatalogFrame(); catErr.value = 'IGS Dico ne répond pas : vérifiez que /igs-dico/ est bien servi.'; }, 45000);
  window.addEventListener('message', catListener);
  document.body.appendChild(f);
  catFrame = f;
}
async function setContent(c, level) {
  if (level === c.level) return;
  savingC.value = c.id;
  try {
    const url = '/dico/contents/' + encodeURIComponent(c.id);
    const r = await ui.run('…', () => (level === c.base ? cj.del(url) : cj.put(url, { access: level, title: String(c.title || '').slice(0, 300), kind: /^[a-z]{1,30}$/.test(c.type) ? c.type : null })));
    if (r === undefined) { cat.value = { ...cat.value }; return; }
    const rest = (ov.value.contents || []).filter((x) => x.contentId !== c.id);
    ov.value = { ...ov.value, contents: level === c.base ? rest : [...rest, r] };
    ui.toast(`« ${c.title} » : ${planLbl(level)}${level === c.base ? ' (niveau d\'IGS Dico)' : ''}.`);
  } finally { savingC.value = ''; }
}

// ------------------------------------------------------------------------------------------- formules
const plansView = computed(() => PLANS.map((p) => {
  const c = cat.value && cat.value.plans.find((x) => x.code === p.k);
  // nom fixe (IGS Dico parle de « Professionnel annuel » : pas d'abonnement annuel dans IGS Pharma), contenu lu dans IGS Dico
  return { code: p.k, name: PLAN_NAME[p.k], level: LEVEL[p.k], includes: (c && c.includes) || [] };
}));

onMounted(() => { loadOv(); loadCatalog(); });
onBeforeUnmount(dropCatalogFrame);
</script>

<style scoped>
.cxGrid3 { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; }
@media (max-width: 900px) { .cxGrid3 { grid-template-columns: 1fr; } }
.plInc { margin: 0; padding-left: 18px; display: grid; gap: 4px; font-size: 12.8px; }
</style>
