<template>
  <!-- Espace RH › Demandes et notes : demandes écrites depuis « Mon espace » et notes de service affichées au personnel -->
  <div class="tabs" style="margin-bottom:12px">
    <button :class="{ on: sub === 'req' }" @click="sub = 'req'">Demandes du personnel<span v-if="openN" class="pill warn" style="margin-left:6px">{{ openN }}</span></button>
    <button :class="{ on: sub === 'notes' }" @click="sub = 'notes'; loadNotes()">Notes de service</button>
  </div>

  <template v-if="sub === 'req'">
    <div class="rowFlex" style="gap:8px;margin-bottom:10px;align-items:center">
      <select v-model="status" style="max-width:200px" @change="load"><option value="OPEN">À traiter</option><option value="DONE">Traitées</option><option value="REFUSED">Refusées</option><option value="">Toutes</option></select>
    </div>
    <div v-if="!rows" class="skel" style="height:240px"></div>
    <DataTable v-else :rows="rows" :columns="cols" row-key="id" :per="15" export-name="Demandes_personnel" empty-icon="check" :empty-text="status === 'OPEN' ? 'Aucune demande en attente.' : 'Aucune demande.'">
      <template #cell-body="{ row }"><span style="white-space:pre-line">{{ row.body }}</span></template>
      <template #cell-reply="{ row }"><template v-if="row.reply"><span style="white-space:pre-line">{{ row.reply }}</span><small style="display:block;color:var(--muted)">{{ row.repliedBy }} · {{ at(row.repliedAt) }}</small></template><span v-else style="color:var(--muted)">-</span></template>
      <template #cell-statusLabel="{ row }"><span class="pill" :class="{ warn: row.status === 'OPEN', ok: row.status === 'DONE', bad: row.status === 'REFUSED' }">{{ row.statusLabel }}</span></template>
      <template #actions="{ row }">
        <button class="btn primary sm" @click="answer(row)">{{ row.reply ? 'Modifier la réponse' : 'Répondre' }}</button>
        <button v-if="row.userId" class="rowBtn" title="Écrire dans la messagerie" @click="$router.push({ path: '/messages', query: { with: row.userId } })"><AppIcon name="mail" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <template v-else>
    <div class="rowFlex" style="gap:8px;margin-bottom:10px"><button class="btn primary" @click="editNote(null)"><AppIcon name="plus" :size="15" />Nouvelle note de service</button></div>
    <div v-if="!notes" class="skel" style="height:200px"></div>
    <DataTable v-else :rows="notes" :columns="nCols" row-key="id" :per="15" empty-icon="list" empty-text="Aucune note de service.">
      <template #cell-title="{ row }"><b>{{ row.title }}</b><small style="display:block;color:var(--muted);white-space:pre-line">{{ row.body.slice(0, 160) }}{{ row.body.length > 160 ? '...' : '' }}</small></template>
      <template #cell-levelLabel="{ row }"><span class="pill" :class="{ info: row.level === 'info', warn: row.level === 'warning', bad: row.level === 'danger' }">{{ row.levelLabel }}</span></template>
      <template #cell-activeLabel="{ row }"><span class="pill" :class="row.active ? 'ok' : ''">{{ row.activeLabel }}</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Modifier" @click="editNote(row)"><AppIcon name="edit" :size="14" /></button>
        <button class="rowBtn del" title="Supprimer" @click="delNote(row)"><AppIcon name="trash" :size="14" /></button>
      </template>
    </DataTable>
  </template>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';

const ui = useUi();
const ST = { OPEN: 'À traiter', DONE: 'Traitée', REFUSED: 'Refusée' };
const LV = { info: 'Information', warning: 'Important', danger: 'Urgent' };
const sub = ref('req');
const status = ref('OPEN');
const rows = ref(null);
const notes = ref(null);
const openN = ref(0);
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const fd = (v) => (v ? String(v).split('-').reverse().join('/') : '');
const cols = [
  { key: 'createdAt', label: 'Date', format: (v) => at(v) }, { key: 'authorName', label: 'Salarié' }, { key: 'type', label: 'Objet' },
  { key: 'body', label: 'Message' }, { key: 'reply', label: 'Réponse' }, { key: 'statusLabel', label: 'État' }
];
const nCols = [
  { key: 'title', label: 'Note' }, { key: 'levelLabel', label: 'Niveau' }, { key: 'startsOn', label: 'Du', format: (v) => fd(v) },
  { key: 'endsOn', label: 'Au', format: (v) => fd(v) || 'sans fin' }, { key: 'activeLabel', label: 'Affichage' }, { key: 'createdBy', label: 'Par' }
];
async function load() {
  const r = await ui.run('Chargement...', () => java.get('/staff-desk/requests', { status: status.value || undefined }));
  if (r) rows.value = r.map((x) => ({ ...x, statusLabel: ST[x.status] || x.status }));
  java.get('/staff-desk/requests', { status: 'OPEN' }).then((o) => { openN.value = o.length; }).catch(() => {});
}
async function answer(row) {
  const f = await ui.form({ title: 'Réponse à ' + row.authorName, icon: 'mail', message: '<b>' + row.type + '</b><br>' + String(row.body).replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c])), okLabel: 'Envoyer la réponse',
    fields: [
      { key: 'status', label: 'État', type: 'select', value: row.status === 'OPEN' ? 'DONE' : row.status, options: [{ value: 'DONE', label: 'Traitée' }, { value: 'REFUSED', label: 'Refusée' }, { value: 'OPEN', label: 'Toujours à traiter' }] },
      { key: 'reply', label: 'Réponse au salarié (il la voit dans Mon espace)', type: 'textarea', value: row.reply || '' }
    ] });
  if (!f) return;
  const r = await ui.run('Envoi...', () => java.put('/staff-desk/requests/' + row.id, { status: f.status, reply: f.reply || null }));
  if (r) { ui.toast('Réponse enregistrée : ' + row.authorName + ' est prévenu(e).'); load(); }
}
async function loadNotes() {
  const r = await ui.run('Chargement...', () => java.get('/staff-desk/notes'));
  if (r) notes.value = r.map((x) => ({ ...x, levelLabel: LV[x.level] || x.level, activeLabel: x.active ? 'En cours' : (x.startsOn > new Date().toISOString().slice(0, 10) ? 'À venir' : 'Terminée') }));
}
async function editNote(row) {
  const f = await ui.form({ title: row ? 'Modifier la note de service' : 'Nouvelle note de service', icon: 'list', okLabel: row ? 'Enregistrer' : 'Publier',
    message: row ? '' : 'Elle s\'affiche dans « Mon espace » de tout le personnel pendant la période choisie ; chacun reçoit une notification.',
    fields: [
      { key: 'title', label: 'Titre', value: row ? row.title : '', required: true },
      { key: 'body', label: 'Texte', type: 'textarea', value: row ? row.body : '', required: true },
      { key: 'level', label: 'Niveau', type: 'select', value: row ? row.level : 'info', options: Object.entries(LV).map(([value, label]) => ({ value, label })) },
      { key: 'startsOn', label: 'Afficher à partir du', type: 'date', value: row ? row.startsOn : new Date().toISOString().slice(0, 10) },
      { key: 'endsOn', label: 'Jusqu\'au (vide : sans fin)', type: 'date', value: row ? row.endsOn || '' : '' }
    ] });
  if (!f || !String(f.title || '').trim() || !String(f.body || '').trim()) return;
  const body = { title: f.title.trim(), body: f.body.trim(), level: f.level || 'info', startsOn: f.startsOn || null, endsOn: f.endsOn || null };
  const r = await ui.run('Enregistrement...', () => (row ? java.put('/staff-desk/notes/' + row.id, body) : java.post('/staff-desk/notes', body)));
  if (r) { ui.toast(row ? 'Note modifiée.' : 'Note de service publiée.'); loadNotes(); }
}
async function delNote(row) {
  if (!(await ui.confirm('Supprimer cette note de service ?', row.title, 'Supprimer', true))) return;
  const r = await ui.run('Suppression...', () => java.del('/staff-desk/notes/' + row.id));
  if (r) { ui.toast('Note supprimée.'); loadNotes(); }
}
onMounted(load);
</script>

<style scoped>
.tabs { display: flex; gap: 6px; flex-wrap: wrap; }
.tabs button { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 14px; font-weight: 700; }
.tabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
</style>
