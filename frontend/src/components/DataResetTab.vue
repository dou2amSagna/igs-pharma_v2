<template>
  <div class="card mb14"><div class="cardHead"><h3><AppIcon name="trashrestore" :size="16" /> Réinitialiser les données</h3></div><div class="cardBody">
    <p class="fHint" style="margin-top:0">Pour démarrer officiellement après la période d'essai : les ventes, caisses, BL, commandes et le stock saisis pour s'entraîner sont retirés ; le stock et le chiffre d'affaires repartent à zéro. Faites ensuite l'inventaire de démarrage. <b>Restent toujours</b> : les comptes utilisateurs et leurs droits, les paramètres (factures, cachet, formats des documents, caisse, WhatsApp…), le catalogue (fiches, prix, rayons), les fournisseurs, les dépôts, le personnel et le journal d'activité.</p>
    <p class="fHint">Rien n'est effacé tout de suite : ce qui est retiré est archivé <b>{{ days }} jours</b>. Pendant ce délai, vous pouvez tout restaurer ou seulement une partie (plus bas). Ensuite, l'archive est effacée définitivement.</p>
    <div v-if="!loaded" class="skel" style="height:240px"></div>
    <template v-else>
      <div class="rzList">
        <label v-for="c in cats" :key="c.code" class="rzRow" :class="{ on: !!picked[c.code], off: !!blockedBy(c) }">
          <input type="checkbox" :checked="!!picked[c.code]" :disabled="!!blockedBy(c) || busy" @change="toggle(c, $event.target.checked)">
          <span class="rzTxt">
            <b>{{ c.label }}</b>
            <small>{{ c.description }}</small>
            <span v-if="shownH(c.headlines).length" class="rzNums"><span v-for="h in shownH(c.headlines)" :key="h.label" class="pill">{{ h.label }} : {{ val(h) }}</span></span>
            <small v-if="c.requires.length" class="rzDep">Se retire avec « {{ c.requires.map(label).join(' », « ') }} ».</small>
            <span v-if="blockedBy(c)" class="pill warn rzBlock"><AppIcon name="alert" :size="13" />{{ blockedBy(c) }}</span>
          </span>
          <span class="rzCount">{{ c.rows ? nf(c.rows) + ' ligne' + (c.rows > 1 ? 's' : '') : 'vide' }}</span>
        </label>
      </div>
      <div class="rzOpts">
        <label class="chk"><input v-model="restart" type="checkbox" :disabled="busy"> Recommencer à 1 la numérotation des documents retirés (ventes V-{{ year }}-000001, caisses, BL, commandes…)</label>
        <p class="fHint" style="margin:4px 0 0 24px">Décochez pour garder la suite des numéros de l'essai. Si la numérotation repart à 1, une partie restaurée plus tard ne peut pas revenir quand un nouveau document porte déjà le même numéro.</p>
        <div class="field" style="margin:12px 0 0"><label>Motif (facultatif)</label><input v-model="reason" maxlength="300" placeholder="Fin de la période d'essai, démarrage officiel" :disabled="busy"></div>
      </div>
      <div class="rzActs">
        <button class="btn danger" :disabled="!chosenRows || busy" @click="reset"><AppIcon name="trashrestore" :size="15" />Réinitialiser les données cochées</button>
        <span class="fHint">{{ chosen.length && !chosenRows ? 'Rien à retirer dans les groupes cochés.' : chosen.length ? chosen.length + ' groupe' + (chosen.length > 1 ? 's' : '') + ' coché' + (chosen.length > 1 ? 's' : '') + ' · ' + nf(chosenRows) + ' ligne' + (chosenRows > 1 ? 's' : '') : 'Cochez ce qu\'il faut retirer.' }}</span>
      </div>
    </template>
  </div></div>

  <div class="card"><div class="cardHead"><h3><AppIcon name="refresh" :size="16" /> Restaurer des données archivées</h3><span class="pill">{{ archives.length }}</span></div><div class="cardBody">
    <p class="fHint" style="margin-top:0">Choisissez ce qui doit revenir. Le stock ne revient que s'il n'a pas bougé depuis la réinitialisation (inventaire, BL, vente, ajustement) ; les ventes reviennent avec leurs caisses et leurs clients.</p>
    <div v-if="!loaded" class="skel" style="height:90px"></div>
    <p v-else-if="!archives.length" class="empty" style="padding:20px">Aucune réinitialisation pour le moment.</p>
    <div v-for="a in archives" :key="a.id" class="rzArch">
      <div class="rzArchHead">
        <b>Réinitialisation du {{ dt(a.createdAt) }}</b>
        <span class="fHint">par {{ a.createdBy || '—' }}{{ a.restartNumbering ? ' · numérotation repartie à 1' : '' }}</span>
        <span class="pill" :class="STATUS[a.status]?.cls">{{ STATUS[a.status]?.label || a.status }}</span>
        <span v-if="restorable(a)" class="fHint rzUntil">Restaurable jusqu'au {{ dt(a.expiresAt) }}</span>
        <span v-else-if="a.purgedAt" class="fHint rzUntil">Archive effacée le {{ dt(a.purgedAt) }}</span>
      </div>
      <p v-if="a.reason" class="fHint" style="margin:4px 0 0">Motif : {{ a.reason }}</p>
      <div class="rzList">
        <label v-for="c in a.categories" :key="c.code" class="rzRow sm" :class="{ on: !!sel(a)[c.code], off: !canPick(a, c) }">
          <input type="checkbox" :checked="!!sel(a)[c.code]" :disabled="!canPick(a, c) || busy" @change="toggleR(a, c, $event.target.checked)">
          <span class="rzTxt">
            <b>{{ c.label }}</b>
            <span v-if="shownH(c.headlines).length" class="rzNums"><span v-for="h in shownH(c.headlines)" :key="h.label" class="pill">{{ h.label }} : {{ val(h) }}</span></span>
            <small v-if="c.restoreWith && c.restoreWith.length" class="rzDep">Se restaure avec « {{ c.restoreWith.map(label).join(' », « ') }} ».</small>
          </span>
          <span class="pill" :class="STATE[c.state]?.cls">{{ STATE[c.state]?.label || c.state }}</span>
        </label>
      </div>
      <div v-if="restorable(a)" class="rzActs">
        <button class="btn secondary" :disabled="!picks(a).length || busy" @click="restore(a, picks(a))"><AppIcon name="refresh" :size="15" />Restaurer la sélection</button>
        <button class="btn primary" :disabled="busy" @click="restore(a, waiting(a).map((c) => c.code))"><AppIcon name="check" :size="15" />Tout restaurer</button>
      </div>
    </div>
  </div></div>
</template>

<script setup>
// Administration › Réinitialiser les données (titulaire seulement) : retire les données de l'essai par groupes cochés
// (archivées N jours côté serveur), puis restauration de tout ou partie tant que l'archive est conservée.
import { ref, reactive, computed, onMounted } from 'vue';
import AppIcon from './AppIcon.vue';
import { java } from '../api.js';
import { invalidateCatalog } from '../backend/routes/catalog.js';
import { usePos } from '../stores/pos.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { money } from '../utils/format.js';

// ordre d'affichage (le serveur les donne dans l'ordre où il les retire)
const ORDER = ['SALES', 'SESSIONS', 'CUSTOMERS', 'APPRO', 'ORDERS', 'STOCK', 'INVENTORIES', 'FINANCE', 'DEPOTS', 'ALERTS'];
const STATUS = {
  ARCHIVED: { label: 'Archivée', cls: 'info' }, PARTIAL: { label: 'Restaurée en partie', cls: 'warn' },
  RESTORED: { label: 'Tout restauré', cls: 'ok' }, EXPIRED: { label: 'Effacée', cls: '' }
};
const STATE = {
  ARCHIVED: { label: 'Archivé', cls: 'info' }, RESTORED: { label: 'Restauré', cls: 'ok' }, EXPIRED: { label: 'Effacé', cls: '' }
};

const pos = usePos();
const session = useSession();
const ui = useUi();
const loaded = ref(false);
const busy = ref(false);
const days = ref(30);
const cats = ref([]);
const archives = ref([]);
const picked = reactive({});
const restart = ref(true);
const reason = ref('');
const restoreSel = reactive({});
const year = new Date().getFullYear();

const nf = (v) => Number(v || 0).toLocaleString('fr-FR');
const m = (v) => money(v, session.settings);
const dt = (v) => (v ? new Date(v).toLocaleString('fr-FR', { dateStyle: 'short', timeStyle: 'short' }) : '—');
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const byCode = computed(() => Object.fromEntries(cats.value.map((c) => [c.code, c])));
const label = (code) => byCode.value[code]?.label || code;
const rank = (code) => { const i = ORDER.indexOf(code); return i < 0 ? 99 : i; };

function val(h) {
  if (h.kind === 'money') return m(h.value);
  if (h.kind === 'date') return h.value ? new Date(h.value).toLocaleDateString('fr-FR') : '—';
  return nf(h.value);
}
const shownH = (hs) => (Array.isArray(hs) ? hs : []).filter((h) => h && h.value !== null && h.value !== undefined && h.value !== 0);

// une case bloquée (caisse ouverte, inventaire en cours…) bloque aussi ce qui se retire avec elle
function blockedBy(c) {
  if (c.blocker) return c.blocker;
  const dep = (c.requires || []).map((r) => byCode.value[r]).find((r) => r && r.blocker);
  return dep ? dep.blocker : '';
}
function toggle(c, on) {
  picked[c.code] = on;
  if (on) (c.requires || []).forEach((r) => { picked[r] = true; });
  else cats.value.filter((d) => (d.requires || []).includes(c.code)).forEach((d) => { picked[d.code] = false; });
}
const chosen = computed(() => cats.value.filter((c) => picked[c.code] && !blockedBy(c)));
const chosenRows = computed(() => chosen.value.reduce((n, c) => n + Number(c.rows || 0), 0));

const restorable = (a) => (a.status === 'ARCHIVED' || a.status === 'PARTIAL') && !a.purgedAt
  && new Date(a.expiresAt) > new Date() && a.categories.some((c) => c.state === 'ARCHIVED');
const canPick = (a, c) => restorable(a) && c.state === 'ARCHIVED';
const waiting = (a) => a.categories.filter((c) => c.state === 'ARCHIVED');
function sel(a) { if (!restoreSel[a.id]) restoreSel[a.id] = {}; return restoreSel[a.id]; }
const picks = (a) => waiting(a).filter((c) => sel(a)[c.code]).map((c) => c.code);
// les ventes reviennent avec leurs caisses et leurs clients encore archivés (et inversement en décochant)
function toggleR(a, c, on) {
  const s = sel(a);
  s[c.code] = on;
  if (on) (c.restoreWith || []).forEach((w) => { s[w] = true; });
  else a.categories.filter((d) => (d.restoreWith || []).includes(c.code)).forEach((d) => { s[d.code] = false; });
}

// cases par défaut : groupes proposés qui ont quelque chose à retirer (avec ce qui doit partir avec eux)
function defaults() {
  cats.value.forEach((c) => { picked[c.code] = c.defaultOn && Number(c.rows) > 0; });
  cats.value.filter((c) => picked[c.code]).forEach((c) => (c.requires || []).forEach((r) => { picked[r] = true; }));
}

async function load(fresh = true) {
  try {
    const r = await java.get('/data-reset');
    days.value = r.retentionDays || 30;
    cats.value = [...(r.categories || [])].sort((x, y) => rank(x.code) - rank(y.code));
    archives.value = (r.archives || []).map((a) => ({ ...a, categories: [...(a.categories || [])].sort((x, y) => rank(x.code) - rank(y.code)) }));
    if (fresh) defaults();
    Object.keys(restoreSel).forEach((k) => delete restoreSel[k]);
  } catch (e) { ui.error(e); }
  loaded.value = true;
}

// le stock, les ventes et les BL ont changé : catalogue et caisse rechargés au prochain affichage
function refreshCaches() {
  invalidateCatalog();
  pos.invalidate();
}

async function reset() {
  const list = chosen.value.map((c) => `<li><b>${esc(c.label)}</b>${c.rows ? ' · ' + nf(c.rows) + ' ligne' + (c.rows > 1 ? 's' : '') : ''}</li>`).join('');
  const kept = cats.value.filter((c) => !chosen.value.includes(c)).map((c) => esc(c.label));
  const r = await ui.form({
    title: 'Réinitialiser les données',
    icon: 'alert',
    okLabel: 'Réinitialiser',
    message: `Seront retirés (archivés ${days.value} jours, restaurables pendant ce délai) :<ul style="margin:8px 0 8px 18px">${list}</ul>`
      + (kept.length ? `Gardés : ${kept.join(', ')}.<br>` : '')
      + (restart.value ? 'La numérotation des documents retirés repartira à 1.<br>' : '')
      + 'Les comptes, les droits, les paramètres et le catalogue restent.<br><br>Saisissez votre mot de passe pour confirmer.',
    fields: [{ key: 'password', label: 'Votre mot de passe', type: 'password', required: true }]
  });
  if (!r) return;
  busy.value = true;
  const res = await ui.run('Réinitialisation en cours…', () => java.post('/data-reset', {
    categories: chosen.value.map((c) => c.code), restartNumbering: restart.value, reason: reason.value.trim() || null, password: r.password
  }));
  busy.value = false;
  if (!res) return;
  refreshCaches();
  reason.value = '';
  ui.toast('Données réinitialisées : elles restent restaurables ' + days.value + ' jours.');
  await load();
}

async function restore(a, codes) {
  if (!codes.length) return;
  const names = codes.map((c) => '<li><b>' + esc(a.categories.find((x) => x.code === c)?.label || c) + '</b></li>').join('');
  const r = await ui.form({
    title: 'Restaurer des données',
    icon: 'refresh',
    okLabel: 'Restaurer',
    message: `Reviendront, comme au moment de la réinitialisation du ${esc(dt(a.createdAt))} :<ul style="margin:8px 0 8px 18px">${names}</ul>Saisissez votre mot de passe pour confirmer.`,
    fields: [{ key: 'password', label: 'Votre mot de passe', type: 'password', required: true }]
  });
  if (!r) return;
  busy.value = true;
  const res = await ui.run('Restauration en cours…', () => java.post('/data-reset/' + a.id + '/restore', { categories: codes, password: r.password }));
  busy.value = false;
  if (!res) return;
  refreshCaches();
  ui.toast(res.status === 'RESTORED' ? 'Tout est restauré.' : 'Données restaurées.');
  await load();
}

onMounted(load);
</script>

<style scoped>
.rzList { display: grid; gap: 8px; margin-top: 12px; }
.rzRow { display: flex; align-items: flex-start; gap: 12px; padding: 12px 14px; border: 1px solid var(--line); border-radius: 12px; background: var(--card); cursor: pointer; transition: border-color .15s, background .15s; }
.rzRow.sm { padding: 9px 12px; }
.rzRow.on { border-color: var(--brand); background: var(--softer); }
.rzRow.off { cursor: default; opacity: .75; }
.rzRow input { width: auto; margin: 3px 0 0; flex: none; }
.rzTxt { display: grid; gap: 4px; flex: 1; min-width: 0; }
.rzTxt small { color: var(--muted); font-size: 12px; line-height: 1.4; }
.rzNums { display: flex; flex-wrap: wrap; gap: 5px; }
.rzDep { font-style: italic; }
.rzBlock { justify-self: start; white-space: normal; }
.rzCount { font-size: 12px; font-weight: 700; color: var(--muted); white-space: nowrap; }
.rzOpts { margin-top: 14px; }
.rzActs { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 14px; }
.rzArch { border-top: 1px solid var(--line); padding-top: 14px; margin-top: 14px; }
.rzArch:first-of-type { border-top: 0; padding-top: 0; }
.rzArchHead { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.rzUntil { margin-left: auto; }
</style>
