<template>
  <!-- ============ fiche d'une pharmacie ============ -->
  <div v-if="td" class="cxPage">
    <button class="cxBtn sm cxBack" @click="close">← Toutes les pharmacies</button>
    <div class="cxTop"><h1>{{ td.tenant.Name }}</h1>
      <span class="cxPill" :class="td.tenant.Status === 'Suspended' ? 'bad' : 'ok'">{{ td.tenant.Status === 'Suspended' ? 'Suspendue' : 'Active' }}</span>
      <span v-if="td.tenant.IsDemo === 'YES'" class="cxPill demo">Démo</span></div>
    <p class="cxSub">Identifiant <b>{{ td.tenant.Code }}</b> · créée le {{ fdate(td.tenant.CreatedAt) }}</p>
    <div v-if="td.tenant.Refusal" class="cxAlert bad">{{ td.tenant.Refusal }}</div>
    <div class="cxKpis">
      <div class="cxKpi"><small>Utilisateurs</small><b>{{ td.metrics.users ?? '—' }}</b><span v-if="td.metrics.owners.length">Titulaire : {{ td.metrics.owners.map((o) => o.Name).join(', ') }}</span></div>
      <div class="cxKpi"><small>Médicaments</small><b>{{ num(td.metrics.products) }}</b><span>{{ num(td.metrics.inStock) }} en stock</span></div>
      <div class="cxKpi"><small>Unités en stock</small><b>{{ num(td.metrics.units) }}</b></div>
      <div class="cxKpi"><small>Dernière vente</small><b>{{ td.metrics.lastSale ? fd(td.metrics.lastSale) : '—' }}</b></div>
    </div>
    <div class="cxTabs"><button v-for="t in TD_TABS" :key="t.k" :class="{ on: tdTab === t.k }" @click="tdTab = t.k">{{ t.l }}</button></div>

    <div v-if="tdTab === 'info'" class="cxCard"><h2>Informations</h2>
      <div class="cxForm">
        <div class="field"><label>Nom</label><input v-model="f.Name"></div>
        <div class="field"><label>Identifiant de connexion</label><input :value="td.tenant.Code" readonly><small class="fHint">Fixé à la création : il sert à la connexion, aux sauvegardes et aux migrations.</small></div>
        <div class="field"><label>Adresse</label><input v-model="f.Address"></div>
        <div class="field"><label>Téléphone</label><input v-model="f.Phone"></div>
        <div class="field"><label>Ville</label><input v-model="f.City"></div>
        <div class="field"><label>E-mail</label><input v-model="f.Email"></div>
        <div class="field"><label>NINEA</label><input v-model="f.Ninea"></div>
        <div class="field"><label>RC</label><input v-model="f.Rc"></div>
        <label class="cxChk full"><input v-model="f.IsDemo" type="checkbox"> Pharmacie de démonstration (exclue des statistiques et des finances)</label>
      </div>
      <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" @click="save(['Name', 'Address', 'Phone', 'City', 'Email', 'Ninea', 'Rc', 'IsDemo'])">Enregistrer</button>
        <button v-if="td.tenant.Code !== 'main'" class="cxBtn" :class="td.tenant.Status === 'Suspended' ? '' : 'danger'" @click="toggleSuspend">{{ td.tenant.Status === 'Suspended' ? 'Réactiver la pharmacie' : 'Suspendre l\'accès' }}</button>
        <a class="cxBtn" :href="'/login?pharmacie=' + td.tenant.Code" target="_blank" rel="noopener">Lien de connexion</a></div>
    </div>

    <CUsers v-if="tdTab === 'users'" :tenant-id="td.tenant.TenantID" :code="td.tenant.Code" :name="td.tenant.Name" />
    <CRoles v-if="tdTab === 'roles'" :tenant-id="td.tenant.TenantID" />
    <CData v-if="tdTab === 'data'" :tenant-id="td.tenant.TenantID" :code="td.tenant.Code" />

    <div v-if="tdTab === 'sub'" class="cxCard"><div class="cxCardHead"><h2>Abonnement</h2><span class="cxPill" :class="subCls(td.tenant.Sub)">{{ td.tenant.Sub.label }}{{ td.tenant.Sub.until ? ' · ' + fdate(td.tenant.Sub.until) : '' }}</span></div>
      <div class="cxForm">
        <div class="field"><label>Formule</label><select v-model="f.Plan"><option v-for="p in td.plans" :key="p">{{ p }}</option></select></div>
        <div class="field"><label>Prix mensuel (FCFA)</label><input v-model.number="f.MonthlyFee" type="number" min="0"></div>
        <div class="field"><label>Payé jusqu'au (vide : non suivi)</label><input v-model="f.ExpiresAt" type="date"></div>
        <div class="field full"><label>Notes internes (invisibles pour la pharmacie)</label><textarea v-model="f.Notes" rows="3"></textarea></div>
      </div>
      <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" @click="save(['Plan', 'MonthlyFee', 'ExpiresAt', 'Notes'])">Enregistrer</button></div>
      <h2 style="margin-top:18px;font-size:15px">Encaisser un paiement</h2>
      <div class="cxForm">
        <div class="field"><label>Montant reçu (FCFA)</label><input v-model.number="pay.Amount" type="number" min="0"></div>
        <div class="field"><label>Durée payée</label><select v-model.number="pay.Months"><option v-for="n in [1, 3, 6, 12, 24]" :key="n" :value="n">{{ n }} mois</option></select></div>
        <div class="field"><label>Moyen</label><select v-model="pay.Method"><option v-for="m in ['Wave', 'Orange Money', 'Free Money', 'Espèces', 'Virement', 'Chèque']" :key="m">{{ m }}</option></select></div>
        <div class="field"><label>Référence</label><input v-model="pay.Ref" placeholder="n° de transaction"></div>
        <div class="field"><label>Date</label><input v-model="pay.PaidAt" type="date"></div>
        <div class="field" style="align-self:end"><button class="cxBtn primary" @click="addPay">Enregistrer le paiement</button></div>
      </div>
      <p class="cxSub">La date « payé jusqu'au » avance d'autant de mois, depuis l'échéance actuelle si elle n'est pas passée. Le paiement est inscrit dans l'historique ci-dessous et donne une facture réglée, à retrouver dans Commercial › Factures et dans l'espace Administration de la pharmacie.</p>
      <table v-if="td.payments.length" class="cxTable"><thead><tr><th>Date</th><th>Facture</th><th class="r">Montant</th><th>Durée</th><th>Moyen</th><th>Payé jusqu'au</th></tr></thead>
        <tbody><tr v-for="p in td.payments" :key="p.PayID"><td>{{ fdate(p.PaidAt) }}</td><td class="cxMono">{{ p.InvoiceNo }}</td><td class="r">{{ money(p.Amount) }}</td><td>{{ p.Months }} mois</td><td>{{ p.Method }}</td><td>{{ fdate(p.NewExpiry) }}</td></tr></tbody></table>
    </div>

    <template v-if="tdTab === 'options'">
      <div class="cxCard"><h2>Assistant IA</h2>
        <label class="cxChk"><input type="checkbox" :checked="!f.Disabled.includes('ai')" @change="toggleOpt('ai', $event.target.checked)"> Assistant activé pour cette pharmacie</label>
        <div class="cxForm" style="margin-top:10px">
          <div class="field"><label>Fournisseur</label><select v-model="f.AiConfig.provider"><option value="default">Par défaut du serveur</option><option value="anthropic">Anthropic (Claude)</option><option value="openai">Compatible OpenAI (DeepSeek, Ollama…)</option></select></div>
          <div></div>
          <div class="field"><label>Modèle principal</label><input v-model="f.AiConfig.model" placeholder="modèle du serveur"></div>
          <div class="field"><label>Modèle de filtrage</label><input v-model="f.AiConfig.filterModel" placeholder="lecture des factures (modèle plus léger)"></div>
          <div class="field"><label>Questions par utilisateur et par jour</label><input v-model="f.AiConfig.dailyQuestions" type="number" min="0" placeholder="valeur du serveur"></div>
          <div class="field"><label>Quota mensuel de jetons (toute la pharmacie)</label><input v-model="f.AiConfig.monthlyTokens" type="number" min="0" placeholder="illimité"></div>
        </div>
      </div>
      <div class="cxCard"><h2>Options incluses dans l'abonnement</h2>
        <div class="optList"><label v-for="o in td.options.filter((x) => x.key !== 'ai')" :key="o.key" class="cxChk"><input type="checkbox" :checked="!f.Disabled.includes(o.key)" @change="toggleOpt(o.key, $event.target.checked)"> {{ o.label }}</label></div>
        <p class="cxSub" style="margin-top:8px">Une option décochée disparaît du logiciel de la pharmacie, même pour le propriétaire. Le serveur la refuse aussi.</p>
        <button class="cxBtn primary" @click="save(['Disabled', 'AiConfig'])">Enregistrer</button>
      </div>
    </template>

    <CPoints v-if="tdTab === 'points'" :code="td.tenant.Code" :support="td.support" @changed="reload" />
    <CMigration v-if="tdTab === 'migration'" :code="td.tenant.Code" :name="td.tenant.Name" @changed="reload" />
  </div>

  <!-- ============ liste ============ -->
  <div v-else class="cxPage">
    <div class="cxTop"><h1>Pharmacies</h1><button class="cxBtn primary" @click="openNew"><AppIcon name="plus" :size="15" />Nouvelle pharmacie</button></div>
    <div v-if="!page" class="skel" style="height:300px"></div>
    <template v-else>
      <div class="cxKpis">
        <div class="cxKpi"><small>Pharmacies</small><b>{{ page.totals.n }}</b><span>{{ page.totals.suspended ? page.totals.suspended + ' suspendue(s)' : 'Toutes actives' }}{{ page.totals.demo ? ' · + ' + page.totals.demo + ' de démonstration' : '' }}</span></div>
        <div class="cxKpi"><small>Utilisateurs</small><b>{{ page.totals.users }}</b><span>Comptes avec un accès</span></div>
        <div class="cxKpi"><small>Avec des ventes (30 jours)</small><b>{{ page.totals.withSales }}</b><span>Au moins une vente enregistrée</span></div>
      </div>
      <div class="cxCard">
        <div class="cxFilters">
          <input v-model="q" type="search" placeholder="Rechercher : nom, identifiant, propriétaire, e-mail…">
          <select v-model="fState"><option value="">Toutes les pharmacies</option><option value="active">Actives</option><option value="soon">À renouveler</option><option value="late">Paiement en retard</option><option value="susp">Suspendues</option><option value="never">Jamais utilisées</option></select>
          <select v-model="fPlan"><option value="">Toutes les formules</option><option v-for="p in page.plans" :key="p">{{ p }}</option></select>
          <select v-model="fDemo"><option value="">Réelles et démonstration</option><option value="real">Réelles</option><option value="demo">Démonstration</option></select>
        </div>
        <button class="cxBtn" style="margin-bottom:12px" @click="exportCsv"><AppIcon name="download" :size="14" />Exporter CSV</button>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Pharmacie</th><th>Propriétaire(s)</th><th class="r">Utilisateurs</th><th class="r">Médicaments</th><th>Dernière vente</th><th>Dernière activité</th><th>Abonnement</th><th>État</th></tr></thead>
          <tbody><tr v-for="t in rows" :key="t.Code" class="click" @click="open(t.Code)">
            <td><b>{{ t.Name }}</b> <span v-if="t.IsDemo === 'YES'" class="cxPill demo">Démo</span><small>Identifiant : {{ t.Code }}</small></td>
            <td>{{ (t.M.owners || []).map((o) => o.Name || o.Username).join(', ') || '—' }}</td>
            <td class="r">{{ t.M.users ?? '—' }}<small v-if="t.M.users && t.M.activeUsers !== t.M.users">{{ t.M.activeUsers }} actif(s)</small></td><td class="r">{{ t.M.products ?? '—' }}</td>
            <td>{{ t.M.lastSale ? fd(t.M.lastSale) : '—' }}</td><td>{{ t.Act.lastAct ? fd(t.Act.lastAct) : '—' }}</td>
            <td><span class="cxPill" :class="subCls(t.Sub)">{{ t.Sub.label }}</span><small v-if="t.Sub.until">jusqu'au {{ fdate(t.Sub.until) }}</small></td>
            <td><span class="cxPill" :class="t.Status === 'Suspended' ? 'bad' : 'ok'">{{ t.Status === 'Suspended' ? 'Suspendue' : 'Active' }}</span></td></tr>
            <tr v-if="!rows.length"><td colspan="8" class="cxEmpty">Aucune pharmacie ne correspond.</td></tr></tbody></table></div>
      </div>
      <p class="cxSub">Développeurs ayant accès à la console : {{ page.devs.join(', ') }}.</p>
    </template>
  </div>

  <!-- ============ création ============ -->
  <div v-if="nt" class="cxModalBack" @mousedown.self="nt = null"><div class="cxModal">
    <h2>Nouvelle pharmacie</h2>
    <div class="cxForm">
      <div class="field"><label>Nom de la pharmacie *</label><input v-model="nt.Name" placeholder="Pharmacie Serigne Saliou" @change="suggest"></div>
      <div class="field"><label>Identifiant de connexion</label><input v-model="nt.Code" placeholder="PH-SERIGNE-SALIOU" autocapitalize="characters" maxlength="30" @input="nt.Code = nt.Code.toUpperCase()"><small class="fHint">Saisi à la connexion : majuscules, chiffres, tirets (3 à 30). Vide : donné par le serveur. Ne se change plus ensuite.</small></div>
      <div class="field"><label>Adresse</label><input v-model="nt.Address"></div><div class="field"><label>Téléphone</label><input v-model="nt.Phone"></div>
      <div class="field"><label>Ville</label><input v-model="nt.City"></div><div class="field"><label>E-mail</label><input v-model="nt.Email"></div>
      <div class="field"><label>NINEA</label><input v-model="nt.Ninea"></div><div class="field"><label>RC</label><input v-model="nt.Rc"></div>
      <div class="field full"><label>Propriétaire(s) *</label>
        <div v-for="(o, i) in nt.Owners" :key="i" class="ownRow"><input v-model="o.name" placeholder="Nom complet"><input v-model="o.username" placeholder="identifiant" autocapitalize="none"><input v-model="o.email" placeholder="e-mail (facultatif)"><input v-model="o.phone" placeholder="WhatsApp (ex. 77 123 45 67)" inputmode="tel"><button v-if="nt.Owners.length > 1" class="cxLink bad" @click="nt.Owners.splice(i, 1)">✕</button></div>
        <button class="cxLink" @click="nt.Owners.push({ name: '', username: '', email: '', phone: '' })">+ Autre propriétaire</button></div>
      <div class="field"><label>Formule</label><select v-model="nt.Plan"><option v-for="p in (page ? page.plans : ['Standard'])" :key="p">{{ p }}</option></select></div>
      <div class="field"><label>Prix mensuel (FCFA)</label><input v-model.number="nt.MonthlyFee" type="number" min="0"></div>
      <div class="field"><label>Période d'essai</label><select v-model.number="nt.TrialMonths"><option :value="0">Aucune (abonnement non suivi)</option><option :value="1">1 mois</option><option :value="2">2 mois</option><option :value="3">3 mois</option></select></div>
      <label class="cxChk full"><input v-model="nt.IsDemo" type="checkbox"> Pharmacie de démonstration (badge « Démo », hors statistiques)</label>
    </div>
    <p class="cxSub" style="margin-top:10px">La pharmacie démarre avec les profils types, les fournisseurs du référentiel, la caisse et la trésorerie ; son catalogue est vide (migration ou saisie ensuite).
      Chaque propriétaire reçoit un mot de passe provisoire, à changer à la première connexion.</p>
    <div class="cxModalFoot"><button class="cxBtn" @click="nt = null">Annuler</button><button class="cxBtn primary" @click="create">Créer la pharmacie</button></div>
  </div></div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi, cj } from '../../utils/consoleApi.js';
import { roleLabel } from '../../utils/format.js';
import { money, num, fd, fdate, genPw, csv } from './fmt.js';
import CPoints from './CPoints.vue';
import CMigration from './CMigration.vue';
import CUsers from './CUsers.vue';
import CRoles from './CRoles.vue';
import CData from './CData.vue';

const props = defineProps({ open: { type: String, default: '' } });
const emit = defineEmits(['changed']);
const ui = useUi();
const TD_TABS = [{ k: 'info', l: 'Informations' }, { k: 'users', l: 'Utilisateurs' }, { k: 'roles', l: 'Rôles et profils' }, { k: 'data', l: 'Imports / exports' }, { k: 'sub', l: 'Abonnement' }, { k: 'migration', l: 'Migration IGS v1' }];
const page = ref(null), q = ref(''), fState = ref(''), fPlan = ref(''), fDemo = ref('');
const td = ref(null), tdTab = ref('info'), f = ref({}), pay = ref({}), nt = ref(null);
const subCls = (s) => ({ ok: 'ok', soon: 'warn', late: 'bad', none: '' }[s && s.key] || '');
const rows = computed(() => {
  const n = (x) => String(x || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
  const qq = n(q.value);
  return (page.value ? page.value.rows : []).filter((t) => {
    if (qq && !n([t.Name, t.Code, t.City, t.Email, ...(t.M.owners || []).flatMap((o) => [o.Name, o.Username, o.Email])].join(' ')).includes(qq)) return false;
    if (fPlan.value && t.Plan !== fPlan.value) return false;
    if (fDemo.value === 'real' && t.IsDemo === 'YES') return false;
    if (fDemo.value === 'demo' && t.IsDemo !== 'YES') return false;
    if (fState.value === 'active') return t.Status === 'Active';
    if (fState.value === 'susp') return t.Status === 'Suspended';
    if (fState.value === 'soon') return t.Sub.key === 'soon';
    if (fState.value === 'late') return t.Sub.key === 'late';
    if (fState.value === 'never') return t.Act.key === 'never';
    return true;
  });
});
async function load() { try { page.value = await capi.get('/tenants'); } catch (e) { ui.error(e); } }
function fill(r) {
  td.value = r;
  const t = r.tenant;
  f.value = { Name: t.Name, Address: t.Address, Phone: t.Phone, City: t.City, Email: t.Email, Ninea: t.Ninea, Rc: t.Rc, IsDemo: t.IsDemo === 'YES',
    Plan: t.Plan, MonthlyFee: t.MonthlyFee, ExpiresAt: t.ExpiresAt, AutoSuspend: t.AutoSuspend === 'YES', Notes: t.Notes, Disabled: [...t.Disabled],
    AiConfig: { provider: 'default', model: '', filterModel: '', dailyQuestions: '', monthlyTokens: '', ...t.AiConfig } };
  pay.value = { Amount: t.MonthlyFee || '', Months: 1, Method: 'Wave', Ref: '', PaidAt: new Date().toISOString().slice(0, 10) };
}
async function open(code) { const r = await ui.run('Chargement…', () => capi.get('/tenants/' + encodeURIComponent(code))); if (r) { fill(r); tdTab.value = 'info'; } }
async function reload() { const r = await capi.get('/tenants/' + encodeURIComponent(td.value.tenant.Code)).catch(() => null); if (r) { const tab = tdTab.value; fill(r); tdTab.value = tab; } }
function close() { td.value = null; load(); }
async function save(keys) {
  const body = {};
  keys.forEach((k) => { body[k] = f.value[k]; });
  if ('IsDemo' in body) body.IsDemo = body.IsDemo ? 'YES' : 'NO';
  if ('AutoSuspend' in body) body.AutoSuspend = body.AutoSuspend ? 'YES' : 'NO';
  const r = await ui.run('Enregistrement…', () => capi.put('/tenants/' + encodeURIComponent(td.value.tenant.Code), body));
  if (r) { const tab = tdTab.value; fill(r); tdTab.value = tab; ui.toast('Pharmacie enregistrée.'); emit('changed'); }
}
function toggleOpt(k, on) { f.value.Disabled = on ? f.value.Disabled.filter((x) => x !== k) : [...f.value.Disabled, k]; if (k === 'ai') f.value.AiConfig.enabled = on; }
async function toggleSuspend() {
  const t = td.value.tenant;
  if (t.Status === 'Suspended') { const r = await ui.run('…', () => capi.put('/tenants/' + t.Code, { Status: 'Active' })); if (r) { fill(r); ui.toast('Pharmacie réactivée.'); } return; }
  const reason = await ui.prompt('Suspendre l\'accès', 'Motif affiché à la connexion (ex. retard de paiement)', '');
  if (reason === null) return;
  const r = await ui.run('…', () => capi.put('/tenants/' + t.Code, { Status: 'Suspended', SuspendReason: reason }));
  if (r) { fill(r); ui.toast('Accès suspendu : les utilisateurs sont refusés dès leur prochaine action.'); }
}
async function resetPw(u) {
  const p = await ui.prompt('Nouveau mot de passe', `Mot de passe de ${u.Name} (${u.Username}), 6 caractères minimum`, genPw());
  if (!p) return;
  if (await ui.run('…', () => capi.post(`/tenants/${td.value.tenant.Code}/accounts`, { UserID: u.UserID, Password: p }))) ui.toast(`Mot de passe de ${u.Username} : ${p}`);
}
async function toggleUser(u) { if (await ui.run('…', () => capi.post(`/tenants/${td.value.tenant.Code}/accounts`, { UserID: u.UserID, Toggle: true }))) reload(); }
async function addOwner() {
  const r = await ui.form({ title: 'Ajouter un propriétaire', fields: [{ key: 'Name', label: 'Nom complet', required: true }, { key: 'Username', label: 'Identifiant', required: true }, { key: 'Email', label: 'E-mail (facultatif)' }, { key: 'Password', label: 'Mot de passe (6 caractères min.)', value: genPw() }], okLabel: 'Ajouter' });
  if (r && await ui.run('…', () => capi.post(`/tenants/${td.value.tenant.Code}/accounts`, r))) { ui.toast(`Propriétaire ajouté : ${r.Username} / ${r.Password}`); reload(); }
}
async function addPay() { const r = await ui.run('…', () => capi.post(`/tenants/${td.value.tenant.Code}/payments`, pay.value)); if (r) { ui.toast(`Paiement enregistré (${r.invoice}) : payé jusqu'au ${fdate(r.expiresAt)}.`); reload(); } }
function openNew() { nt.value = { Name: '', Code: '', Address: '', Phone: '', City: '', Email: '', Ninea: '', Rc: '', Owners: [{ name: '', username: '', email: '', phone: '' }], Plan: 'Standard', MonthlyFee: 25000, TrialMonths: 1, IsDemo: false }; }
async function suggest() { if (nt.value.Code || !nt.value.Name) return; try { nt.value.Code = (await capi.get('/tenants/suggest-code', { name: nt.value.Name })).code; } catch (e) { /* facultatif */ } }
async function create() {
  const body = { ...nt.value, Code: String(nt.value.Code || '').trim().toUpperCase() };
  if (!String(body.Name || '').trim()) { ui.toast('Le nom de la pharmacie est obligatoire.', true); return; }
  if (body.Code && !/^[A-Z0-9-]{3,30}$/.test(body.Code)) { ui.toast('Identifiant : majuscules, chiffres et tirets seulement, de 3 à 30 caractères (ex. PH-SERIGNE-SALIOU).', true); return; }
  if (!body.Owners.some((o) => String(o.username || '').trim())) { ui.toast('Indiquez au moins un propriétaire avec son identifiant.', true); return; }
  const r = await ui.run('Création de la pharmacie…', () => capi.post('/tenants', body));
  if (!r) return;
  const esc = (x) => String(x).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const owners = (r.accounts || []).map((o) => `${esc(o.username)} / <b>${esc(o.password)}</b> (provisoire, à changer à la première connexion)`).join('<br>');
  nt.value = null;
  const appUrl = ((await cj.get('/tenants-overview/app-url').catch(() => ({}))).url || location.origin).replace(/\/$/, '');
  const link = `${appUrl}/login?pharmacie=${encodeURIComponent(r.code)}`;
  const accounts = (r.accounts || []).filter((a) => a.password && !a.password.startsWith('('));
  for (;;) {
    const v = await ui.ask({ title: 'Pharmacie créée', icon: 'check',
      message: `Identifiant : <b>${esc(r.code)}</b><br>Lien de connexion : ${esc(link)}<br>Comptes :<br>${owners}<br><br>Prochaine étape : l'onglet <b>Migration IGS v1</b> de la pharmacie pour reprendre les données de l'ancien logiciel.`,
      buttons: [...accounts.map((a, i) => ({ label: 'WhatsApp ' + a.username, value: 'wa' + i, cls: 'secondary' })), { label: 'Ouvrir la fiche', value: 'open', cls: 'primary' }] });
    if (!String(v || '').startsWith('wa')) break;
    const a = accounts[Number(String(v).slice(2))];
    let d = String(a.phone || '').replace(/[^\d]/g, '').replace(/^00/, '');
    if (d.length === 9 && /^[37]/.test(d)) d = '221' + d;
    const text = [`Bonjour ${a.name || ''},`, `Votre pharmacie ${r.name || ''} est ouverte sur IGS Pharma.`, `Code pharmacie : ${r.code}`, `Identifiant : ${a.username}`,
      `Mot de passe provisoire : ${a.password}`, 'Il vous sera demandé de le changer à la première connexion.', `Connexion : ${link}`].join('\n');
    window.open('https://wa.me/' + d + '?text=' + encodeURIComponent(text), '_blank', 'noopener');
  }
  load(); await open(r.code); tdTab.value = 'migration'; emit('changed');
}
function exportCsv() {
  csv('pharmacies', ['Identifiant', 'Nom', 'Ville', 'Propriétaires', 'Utilisateurs', 'Médicaments', 'Dernière vente', 'Dernière activité', 'Formule', 'Prix mensuel', 'Abonnement', 'Payé jusqu\'au', 'État', 'Démo'],
    rows.value.map((t) => [t.Code, t.Name, t.City, (t.M.owners || []).map((o) => o.Name || o.Username).join(', '), t.M.users, t.M.products, t.M.lastSale, t.Act.lastAct, t.Plan, t.MonthlyFee, t.Sub.label, t.Sub.until || '', t.Status === 'Suspended' ? 'Suspendue' : 'Active', t.IsDemo === 'YES' ? 'oui' : 'non']));
}
onMounted(async () => { await load(); if (props.open) open(props.open); });
</script>

<style scoped>
.ownRow { display: grid; grid-template-columns: 1.2fr 1fr 1.2fr 1fr auto; gap: 6px; margin-bottom: 6px; }
@media (max-width: 700px) { .ownRow { grid-template-columns: 1fr 1fr; } }
.optList { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 6px 14px; }
</style>
