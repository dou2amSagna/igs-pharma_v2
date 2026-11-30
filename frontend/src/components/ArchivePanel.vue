<template>
  <div class="card">
    <div class="cardHead">
      <h3><AppIcon name="layers" :size="16" /> Archivage de la base de données</h3>
      <span v-if="info" class="pill" :class="info.lastArchiveAt ? '' : 'warn'">{{ info.lastArchiveAt ? 'Dernier archivage : ' + fmtDate(info.lastArchiveAt) : 'Jamais archivé' }}</span>
    </div>
    <div class="cardBody">
      <div v-if="!info" class="skel" style="height:120px"></div>
      <template v-else>
        <p class="fHint" style="margin-bottom:12px">L'archivage enregistre une <b>copie complète datée</b> de la base, puis retire de la base active les <b>transactions closes</b>
          (factures, paiements, tickets délivrés, mouvements de stock, achats, dépenses, sessions clôturées). Les <b>données de référence</b> (produits, clients, fournisseurs,
          comptoirs, utilisateurs, listes, paramètres) et les soldes de stock sont conservés. Les commandes en attente et sessions ouvertes restent actives.</p>
        <div class="sumChips">
          <div class="sumChip">Taille de la base<b>{{ info.dbSizeMb }} Mo</b></div>
          <div class="sumChip">Factures<b>{{ fmtNum(info.closedBills) }}</b></div>
          <div class="sumChip">Lignes archivables<b>{{ fmtNum(info.closedTxnRows) }}</b></div>
          <div class="sumChip">Commandes en attente<b>{{ fmtNum(info.openOrders) }}</b></div>
          <div class="sumChip">Sessions ouvertes<b>{{ fmtNum(info.openShifts) }}</b></div>
        </div>
        <button class="btn primary" @click="runArchive"><AppIcon name="layers" :size="15" />Archiver maintenant</button>
        <h4 style="margin:18px 0 8px">Archives ({{ info.archives.length }})</h4>
        <div v-if="!info.archives.length" class="empty" style="padding:20px">Aucune archive pour le moment.</div>
        <div v-else class="tScroll"><table class="dt">
          <thead><tr><th>Archive</th><th>Créée le</th><th>Période</th><th class="num">Factures</th><th class="num">Lignes retirées</th><th>Par</th><th>Actions</th></tr></thead>
          <tbody>
            <tr v-for="a in info.archives" :key="a.ArchiveID">
              <td><b>{{ a.ArchiveID }}</b><br><small style="color:var(--muted)">{{ a.FileName }}</small></td><td>{{ fmtDate(a.Timestamp) }}</td>
              <td>{{ fmtDate(a.PeriodFrom) || '-' }} au {{ fmtDate(a.PeriodTo) || '-' }}</td><td class="num">{{ a.RowsArchived }}</td><td class="num">{{ a.ClosedTxnRemoved }}</td><td>{{ a.ArchivedBy }}</td>
              <td><div class="rowBtns">
                <button class="rowBtn" title="Consulter" @click="browse(a)"><AppIcon name="eye" :size="14" /></button>
                <button class="rowBtn" title="Télécharger le fichier SQLite" @click="dl(a)"><AppIcon name="download" :size="14" /></button>
              </div></td>
            </tr>
          </tbody>
        </table></div>
      </template>
    </div>
  </div>

  <AppModal v-if="view" :title="'Archive : ' + view.name" icon="layers" size="xl" @close="view = null">
    <div style="display:flex;gap:8px;align-items:center;margin-bottom:12px;flex-wrap:wrap">
      <span class="tCount">Table :</span>
      <select v-model="view.sheet" style="width:auto" @change="loadSheet"><option v-for="n in view.data.sheetNames" :key="n">{{ n }}</option></select>
      <span class="tCount">{{ fmtNum(view.data.total) }} lignes{{ view.data.total > 1000 ? ' (1000 premières affichées)' : '' }}</span>
    </div>
    <div v-if="!view.data.headers.length" class="empty">Aucune donnée.</div>
    <div v-else class="tScroll" style="max-height:54vh"><table class="dt">
      <thead><tr><th v-for="hd in view.data.headers" :key="hd">{{ hd }}</th></tr></thead>
      <tbody>
        <tr v-if="!view.data.rows.length"><td :colspan="view.data.headers.length"><div class="empty">Table vide.</div></td></tr>
        <tr v-for="(row, i) in view.data.rows" :key="i"><td v-for="hd in view.data.headers" :key="hd">{{ row[hd] }}</td></tr>
      </tbody>
    </table></div>
  </AppModal>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from './AppIcon.vue';
import AppModal from './AppModal.vue';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { api, download } from '../api.js';
import { fmtNum, fmtDate } from '../utils/format.js';

const pos = usePos();
const ui = useUi();
const info = ref(null);
const view = ref(null);

async function load() { try { info.value = await api.get('/archive'); } catch (e) { ui.error(e); } }
async function runArchive() {
  const f = await ui.form({
    title: 'Archiver la base', icon: 'layers', okLabel: 'Créer l\'archive et nettoyer',
    message: `Une copie complète sera enregistrée, puis <b>${fmtNum(info.value.closedTxnRows)}</b> lignes de transactions closes seront retirées de la base active.`,
    fields: [{ key: 'notes', label: 'Note (optionnel)', placeholder: 'ex. Clôture exercice 2026' }, { key: 'audit', label: 'Vider aussi le journal d\'audit ?', type: 'select', value: 'Non', options: ['Non', 'Oui'] }]
  });
  if (!f) return;
  const r = await ui.run('Copie et nettoyage de la base...', () => api.post('/archive', { notes: f.notes, clearAuditLog: f.audit === 'Oui' }));
  if (r) { ui.toast(`Archive ${r.fileName} créée. ${fmtNum(r.removed)} lignes retirées.`); pos.invalidate(); load(); }
}
async function browse(a, sheet) {
  const data = await ui.run('Ouverture de l\'archive...', () => api.get('/archive/' + encodeURIComponent(a.ArchiveID) + '/browse', { sheet }));
  if (data) view.value = { id: a.ArchiveID, name: a.FileName, sheet: data.sheet, data, a };
}
function loadSheet() { browse(view.value.a, view.value.sheet); }
async function dl(a) { await ui.run('Téléchargement...', () => download('/archive/' + encodeURIComponent(a.ArchiveID) + '/download', a.FileName)); }
onMounted(load);
</script>
