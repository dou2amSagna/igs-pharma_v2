<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Supervision</h1><span v-if="s" class="cxSub" style="margin:0">Version {{ s.server.version }} · Node {{ s.server.node }} · démarré il y a {{ dur(s.server.uptime) }} · mémoire {{ size(s.server.memRss) }} · base {{ s.server.dbMs }} ms, {{ size(s.server.dataSize) }}</span></div>
    <div v-if="!s" class="skel" style="height:300px"></div>
    <template v-else>
      <div v-if="s.kpi.newDevices" class="cxAlert bad"><AppIcon name="alert" :size="15" /><span><b>Nouveaux appareils :</b> {{ s.kpi.newDevices }} connexion(s) de propriétaires depuis un appareil jamais vu. À vérifier dans <a href="#" @click.prevent="tab = 'security'; loadTab()">Sécurité</a>.</span></div>
      <div class="cxKpis">
        <div class="cxKpi" :class="{ bad: s.kpi.errorsOpen }"><small><AppIcon name="alert" :size="13" />Erreurs ouvertes</small><b>{{ s.kpi.errorsOpen }}</b><span>{{ s.kpi.errorsNew24 ? s.kpi.errorsNew24 + ' nouvelle(s) depuis 24 h' : 'Rien de nouveau depuis 24 h' }}</span></div>
        <div class="cxKpi" :class="{ warn: s.kpi.inactive }"><small><AppIcon name="chart" :size="13" />Pharmacies inactives</small><b>{{ s.kpi.inactive }}</b><span>{{ s.kpi.inactive ? 'Sans activité récente' : 'Aucune activité anormale' }}</span></div>
        <div class="cxKpi" :class="{ bad: s.kpi.backup.state !== 'ok' }"><small><AppIcon name="download" :size="13" />Sauvegarde</small><b>{{ s.kpi.backup.label }}</b><span>{{ s.kpi.backup.last ? 'Dernière : ' + fd(s.kpi.backup.last.At) : 'À vérifier sur le serveur' }}</span></div>
        <div class="cxKpi" :class="{ bad: s.kpi.suspicious }"><small><AppIcon name="shield" :size="13" />Connexions suspectes</small><b>{{ s.kpi.suspicious }}</b><span>Dont {{ s.kpi.newDevices }} nouveau(x) appareil(s)</span></div>
      </div>
      <div class="cxTabs"><button v-for="t in TABS" :key="t.k" :class="{ on: tab === t.k }" @click="tab = t.k; loadTab()">{{ t.l }}</button></div>

      <div v-if="tab === 'errors'" class="cxCard"><div class="cxCardHead"><h2>Erreurs du serveur</h2><label class="cxChk"><input v-model="openOnly" type="checkbox" @change="loadTab"> Ouvertes seulement</label><button v-if="errs.some((e) => e.Resolved === 'NO')" class="cxBtn sm" @click="resolve('all')">Tout marquer résolu</button></div>
        <p v-if="!errs.length" class="cxEmpty">Aucune erreur enregistrée.</p>
        <div v-else class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Pharmacie</th><th>Requête</th><th>Message</th><th></th></tr></thead>
          <tbody><tr v-for="e in errs" :key="e.ErrID" :style="{ opacity: e.Resolved === 'YES' ? .55 : 1 }"><td>{{ fd(e.At) }}</td><td>{{ e.Tenant || '—' }}</td><td class="cxMono">{{ e.Method }} {{ e.Path }}</td><td>{{ e.Message }}</td>
            <td><div class="cxRowBtns"><button class="cxLink" @click="detail(e)">Détail</button><button v-if="e.Resolved === 'NO'" class="cxLink" @click="resolve([e.ErrID])">Résolue</button></div></td></tr></tbody></table></div>
      </div>

      <div v-if="tab === 'activity'" class="cxCard"><h2>Activité des pharmacies</h2>
        <p class="cxSub">« Inactive » : aucune connexion, page ouverte ni vente depuis le délai fixé dans Réglages. « En baisse » : deux fois moins de jours avec des ventes que la semaine précédente. Seule l'utilisation du logiciel est suivie, jamais les chiffres de ventes des pharmacies ; les ventes importées ne comptent pas.</p>
        <div class="cxFilters"><input v-model="aq" type="search" placeholder="Rechercher une pharmacie…"><select v-model="aState"><option value="">Tous les états</option><option value="active">Active</option><option value="down">En baisse</option><option value="inactive">Inactive</option><option value="never">Jamais utilisée</option></select></div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Pharmacie</th><th>État</th><th>Dernière activité</th><th>Dernière connexion</th><th>Utilisateurs actifs (7 j)</th><th>Jours avec ventes (14 j)</th><th>Dernière vente</th></tr></thead>
          <tbody><tr v-for="a in activity" :key="a.Code" class="click" @click="$emit('open', a.Code)"><td><b>{{ a.Name }}</b> <span v-if="a.IsDemo === 'YES'" class="cxPill demo">Démo</span><small>{{ a.Code }}</small></td>
            <td><span class="cxPill" :class="{ active: 'ok', down: 'warn', inactive: 'bad', never: '' }[a.Act.key]">{{ a.Act.label }}</span></td><td>{{ ago(a.Act.lastAct) }}</td><td>{{ a.lastLogin ? fd(a.lastLogin) : '—' }}</td>
            <td>{{ a.activeUsers7 ?? 0 }} / {{ a.users ?? 0 }}</td>
            <td><span class="cxSpark" :title="a.daysWithSales14 + ' jour(s) sur 14'"><i v-for="(v, i) in a.spark" :key="i" :class="{ on: v }" :style="{ height: v ? '100%' : '30%' }"></i></span><small>{{ a.daysWithSales14 }} jour(s) sur 14</small></td>
            <td>{{ a.lastSale ? fd(a.lastSale) : '—' }}</td></tr></tbody></table></div>
      </div>

      <div v-if="tab === 'ai' && ai" class="cxCard"><div class="cxCardHead"><h2>Consommation de l'assistant IA</h2><div class="seg2"><button v-for="p in PERIODS" :key="p.d" :class="{ on: days === p.d }" @click="days = p.d; loadTab()">{{ p.l }}</button></div></div>
        <div class="cxFilters"><div class="field" style="min-width:240px"><label>Pharmacie</label><select v-model="aiTenant" @change="loadTab"><option value="">Toutes les pharmacies</option><option v-for="t in ai.tenants" :key="t.Code" :value="t.Code">{{ t.Name }}</option></select></div>
          <div class="seg2" style="align-self:end"><button v-for="m in METRICS" :key="m.k" :class="{ on: metric === m.k }" @click="metric = m.k">{{ m.l }}</button></div></div>
        <div class="cxKpis">
          <div class="cxKpi"><small>Coût · {{ periodLabel }}</small><b>{{ ai.totals.cost === null ? '—' : money(ai.totals.cost) }}</b><span v-if="ai.totals.cost === null">Renseignez les prix (Finances → Coût de l'IA)</span></div>
          <div class="cxKpi"><small>Jetons consommés</small><b>{{ big(ai.totals.inTok + ai.totals.outTok) }}</b><span>{{ big(ai.totals.inTok) }} en entrée · {{ big(ai.totals.outTok) }} en sortie</span></div>
          <div class="cxKpi"><small>Questions</small><b>{{ num(ai.totals.questions) }}</b><span>{{ aiTenant ? 'Cette pharmacie' : 'Toutes les pharmacies' }}</span></div>
        </div>
        <p v-if="metric === 'cost' && ai.totals.cost === null" class="cxSub">Sans prix, le graphique montre les jetons. Renseignez le prix des modèles (Finances → Coût de l'IA) et le taux du dollar (Réglages) pour le coût en FCFA.</p>
        <CBars :labels="ai.series.map((x) => ai.byMonth ? monthShort(x.d) : dayShort(x.d))" :series="aiSeries" :stacked="aiSeries.length > 1" :format="metric === 'cost' ? money : big" title="Consommation de l'IA" />
        <table v-if="ai.byTenant.length" class="cxTable" style="margin-top:14px"><thead><tr><th>Pharmacie</th><th class="r">Jetons</th><th class="r">Questions</th><th class="r">Coût</th></tr></thead>
          <tbody><tr v-for="b in ai.byTenant" :key="b.Tenant"><td>{{ b.Name }}</td><td class="r">{{ big(b.tok) }}</td><td class="r">{{ num(b.questions) }}</td><td class="r">{{ b.cost === null ? '—' : money(b.cost) }}</td></tr></tbody></table>
      </div>

      <div v-if="tab === 'backups' && bk" class="cxCard"><div class="cxCardHead"><h2>Sauvegardes de la base</h2><span class="cxPill" :class="bk.state === 'ok' ? 'ok' : 'bad'">{{ bk.label }}</span><button class="cxBtn sm" @click="runBackup">Lancer maintenant</button></div>
        <div v-if="bk.state !== 'ok'" class="cxAlert bad">{{ bk.last ? `Aucune sauvegarde réussie depuis plus de 26 h (dernière : ${fd(bk.last.At)}).` : 'Aucune sauvegarde réussie pour l\'instant.' }} La tâche planifiée tourne-t-elle encore ?</div>
        <p class="cxSub">Le serveur sauvegarde chaque nuit toutes les bases (pharmacies et console) dans backend/data/backups et garde les 14 dernières. Une alerte apparaît si la dernière échoue ou date de plus de 26 h. La restauration complète se fait sur le serveur (voir le README) ; une pharmacie se restaure depuis sa fiche (Sauvegardes).</p>
        <div class="cxFilters"><input v-model="bq" type="search" placeholder="Rechercher un fichier, un serveur, une erreur…"><label class="cxChk"><input v-model="bFailed" type="checkbox" @change="loadTab"> Échecs seulement</label></div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Résultat</th><th>Fichier</th><th class="r">Taille</th><th class="r">Durée</th><th>Serveur</th></tr></thead>
          <tbody><tr v-for="b in bkRows" :key="b.RunID"><td>{{ fd(b.At) }}</td><td><span class="cxPill" :class="b.Result === 'OK' ? 'ok' : 'bad'">{{ b.Result === 'OK' ? 'Réussie' : 'Échec' }}</span><small v-if="b.Result !== 'OK'">{{ b.Error }}</small></td>
            <td class="cxMono">{{ b.File }}</td><td class="r">{{ size(b.Size) }}</td><td class="r">{{ (b.DurationMs / 1000).toFixed(1) }} s</td><td>{{ b.Server }}<small>{{ b.Result === 'OK' ? b.Error : '' }}</small></td></tr>
            <tr v-if="!bkRows.length"><td colspan="6" class="cxEmpty">Aucune exécution.</td></tr></tbody></table></div>
      </div>

      <div v-if="tab === 'security' && sec" class="cxCard"><div class="cxCardHead"><h2>Nouveaux appareils des propriétaires</h2><div class="seg2"><button :class="{ on: secFilter === 'verify' }" @click="secFilter = 'verify'; loadTab()">À vérifier</button><button :class="{ on: secFilter === 'all' }" @click="secFilter = 'all'; loadTab()">Toutes</button></div></div>
        <p class="cxSub">Un propriétaire s'est connecté depuis un appareil jamais vu (le premier appareil de chaque compte est enregistré sans alerte). Le propriétaire est aussi interrogé sur ses autres appareils : « C'était moi » ferme l'alerte, « Ce n'était pas moi » coupe l'appareil et remonte l'alerte en tête.</p>
        <div class="cxFilters"><input v-model="sq" type="search" placeholder="Rechercher une pharmacie, un propriétaire, un appareil, une adresse IP…" @input="debSec"></div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Pharmacie et propriétaire</th><th>Appareil</th><th>Réponse du propriétaire</th><th>État</th><th></th></tr></thead>
          <tbody><tr v-for="d in sec.devices" :key="d.DevKey"><td>{{ fd(d.FirstAt) }}</td><td><a href="#" @click.prevent="$emit('open', d.Tenant)">{{ d.TenantName }}</a><small>{{ d.Name }} · {{ d.Username }}</small></td>
            <td><b>{{ d.Device }}</b><small>{{ d.IP }} · {{ d.Count }} session(s) ouverte(s) · {{ d.Others }} autre(s) appareil(s)</small></td>
            <td>{{ d.Answer === 'mine' ? 'C\'était moi' : d.Answer === 'notme' ? 'Ce n\'était pas moi' : 'Pas encore de réponse' }}</td>
            <td><span class="cxPill" :class="d.Answer === 'notme' ? 'bad' : d.Status === 'to_verify' ? 'warn' : d.Status === 'blocked' ? 'bad' : 'ok'">{{ d.Status === 'to_verify' ? 'À vérifier' : d.Status === 'blocked' ? 'Coupé' : 'Normal' }}</span></td>
            <td><div class="acts"><button class="cxLink" @click="secAct(d, 'logout')">Déconnecter cet appareil</button><button class="cxLink bad" @click="secAct(d, 'block')">Bloquer le compte</button><button v-if="d.Status !== 'ok'" class="cxLink" @click="secAct(d, 'ok')">Marquer comme normal</button></div></td></tr>
            <tr v-if="!sec.devices.length"><td colspan="6" class="cxEmpty">Rien à vérifier.</td></tr></tbody></table></div>
        <h2 style="margin-top:18px">Essais de mot de passe répétés (24 h)</h2>
        <p v-if="!sec.failures.length" class="cxEmpty">Aucun essai suspect.</p>
        <table v-else class="cxTable"><thead><tr><th>Pharmacie</th><th>Adresse IP</th><th class="r">Échecs</th><th>Identifiants essayés</th><th>Dernier essai</th></tr></thead>
          <tbody><tr v-for="f in sec.failures" :key="f.Tenant + f.IP"><td>{{ f.TenantName }}</td><td class="cxMono">{{ f.IP }}</td><td class="r"><b>{{ f.n }}</b></td><td>{{ f.users }}</td><td>{{ fd(f.last) }}</td></tr></tbody></table>
      </div>
    </template>
    <div v-if="errView" class="cxModalBack" @mousedown.self="errView = null"><div class="cxModal"><h2>Erreur serveur</h2>
      <p><b>{{ errView.Method }} {{ errView.Path }}</b> · {{ errView.Tenant || '—' }} · {{ fd(errView.At) }}</p><p>{{ errView.Message }}</p><pre class="cxMono" style="white-space:pre-wrap;background:#f4f7f8;padding:10px;border-radius:8px;max-height:360px;overflow:auto">{{ errView.Stack }}</pre>
      <div class="cxModalFoot"><button class="cxBtn" @click="errView = null">Fermer</button></div></div></div>
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { money, num, big, fd, size, ago, dur, monthShort, dayShort } from './fmt.js';
import CBars from './CBars.vue';
const emit = defineEmits(['changed', 'open']);
const ui = useUi();
const TABS = [{ k: 'errors', l: 'Erreurs' }, { k: 'activity', l: 'Activité' }, { k: 'ai', l: 'Assistant IA' }, { k: 'backups', l: 'Sauvegardes' }, { k: 'security', l: 'Sécurité' }];
const PERIODS = [{ d: 7, l: '7 jours' }, { d: 30, l: '30 jours' }, { d: 90, l: '90 jours' }, { d: 365, l: '12 mois' }];
const METRICS = [{ k: 'cost', l: 'Coût estimé' }, { k: 'tokens', l: 'Jetons' }, { k: 'questions', l: 'Questions' }];
const s = ref(null), tab = ref('activity'), errs = ref([]), openOnly = ref(true), errView = ref(null);
const aq = ref(''), aState = ref('');
const ai = ref(null), days = ref(30), aiTenant = ref(''), metric = ref('tokens');
const bk = ref(null), bq = ref(''), bFailed = ref(false);
const sec = ref(null), secFilter = ref('verify'), sq = ref('');
const norm = (x) => String(x || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
const activity = computed(() => (s.value ? s.value.activity : []).filter((a) => (!aState.value || a.Act.key === aState.value) && (!aq.value || norm(a.Name + ' ' + a.Code).includes(norm(aq.value)))));
const bkRows = computed(() => (bk.value ? bk.value.runs : []).filter((b) => !bq.value || norm([b.File, b.Server, b.Error].join(' ')).includes(norm(bq.value))));
const periodLabel = computed(() => PERIODS.find((p) => p.d === days.value).l);
const aiSeries = computed(() => {
  if (!ai.value) return [];
  const sr = ai.value.series;
  if (metric.value === 'questions') return [{ name: 'Questions', values: sr.map((x) => x.questions) }];
  if (metric.value === 'cost' && ai.value.totals.cost !== null) return [{ name: 'Coût (FCFA)', values: sr.map((x) => x.cost) }];
  return [{ name: 'Jetons d\'entrée', values: sr.map((x) => x.inTok) }, { name: 'Jetons de sortie', values: sr.map((x) => x.outTok) }];
});
async function load() { try { s.value = await capi.get('/supervision'); if (s.value.kpi.newDevices) tab.value = tab.value || 'security'; loadTab(); } catch (e) { ui.error(e); } }
async function loadTab() {
  try {
    if (tab.value === 'errors') errs.value = (await capi.get('/supervision/errors', { open: openOnly.value ? '1' : '' })).rows;
    if (tab.value === 'ai') ai.value = await capi.get('/supervision/ai', { days: days.value, tenant: aiTenant.value });
    if (tab.value === 'backups') bk.value = await capi.get('/supervision/backups', { failed: bFailed.value ? '1' : '' });
    if (tab.value === 'security') sec.value = await capi.get('/supervision/security', { filter: secFilter.value, q: sq.value });
  } catch (e) { ui.error(e); }
}
let t = null; const debSec = () => { clearTimeout(t); t = setTimeout(loadTab, 300); };
async function detail(e) { const r = await ui.run('…', () => capi.get('/supervision/errors/' + e.ErrID)); if (r) errView.value = r.error; }
async function resolve(ids) { if (await ui.run('…', () => capi.post('/supervision/errors/resolve', { ids }))) { load(); emit('changed'); } }
async function runBackup() { if (await ui.run('Sauvegarde de toutes les bases…', () => capi.post('/supervision/backups/run'))) { ui.toast('Sauvegarde réussie.'); load(); emit('changed'); } }
async function secAct(d, action) {
  const msg = { logout: `Déconnecter ${d.Device} de ${d.Username} ? L'appareil ne pourra plus se connecter à ce compte.`, block: `Bloquer le compte ${d.Username} (${d.TenantName}) ? Plus personne ne pourra s'y connecter jusqu'à sa réactivation par le propriétaire ou depuis la fiche.`, ok: 'Marquer cet appareil comme normal ?' }[action];
  if (!(await ui.confirm('Sécurité', msg, 'Confirmer', action !== 'ok'))) return;
  if (await ui.run('…', () => capi.post('/supervision/security/action', { key: d.DevKey, action }))) { load(); emit('changed'); }
}
onMounted(load);
</script>
<style scoped>
.seg2 { display: flex; gap: 4px; flex-wrap: wrap; } .seg2 button { border: 1px solid #dfe7e9; background: #fff; border-radius: 7px; padding: 5px 11px; font-weight: 700; font-size: 12px; cursor: pointer; } .seg2 button.on { background: var(--cx-teal); color: #fff; border-color: var(--cx-teal); }
.acts { display: grid; gap: 2px; justify-items: start; }
</style>
