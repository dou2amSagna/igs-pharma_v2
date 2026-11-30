<template>
  <div class="cxPage">
    <template v-if="!th">
      <div class="cxTop"><h1 style="flex:0">Support</h1>
        <select v-model="status" class="stSel" @change="load"><option value="open">Demandes ouvertes</option><option value="todo">À traiter</option><option value="waiting">En attente de la pharmacie</option><option value="closed">Résolues</option><option value="all">Toutes les demandes</option></select></div>
      <div class="cxCard">
        <div class="cxFilters"><input v-model="q" type="search" placeholder="Rechercher : n°, sujet, pharmacie, auteur…" @input="debounced"><select v-model="cat" @change="load"><option value="">Toutes les catégories</option><option v-for="c in CATS" :key="c">{{ c }}</option></select></div>
        <div class="cxScroll"><table class="cxTable"><thead><tr><th>N°</th><th>Sujet</th><th>Pharmacie</th><th>Priorité</th><th>Dernier message</th><th>Pris en charge</th><th>Statut</th></tr></thead>
          <tbody><tr v-for="k in rows" :key="k.Tenant + k.TicketID" class="click" @click="open(k)">
            <td class="cxMono">{{ k.TicketID }}</td><td><b :style="{ color: k.Unread ? '#0f766e' : '' }">{{ k.Subject }}</b> <span v-if="k.Unread" class="cxPill bad">{{ k.Unread }} nouveau(x)</span><small>{{ k.Category }}</small></td>
            <td>{{ k.TenantName }}<small>{{ k.CreatedByName }}</small></td><td><span class="cxPill" :class="{ Bloquante: 'bad', Urgente: 'warn', Normale: 'info' }[k.Priority]">{{ k.Priority }}</span></td>
            <td>{{ fd(k.Last ? k.Last.CreatedAt : k.UpdatedAt) }}<small>{{ k.Last ? (k.Last.IsAgent === 'YES' ? 'Support' : k.Last.AuthorName) : '' }}</small></td><td>{{ k.AssignedTo || '—' }}</td>
            <td><span class="cxPill" :class="{ Open: 'bad', Answered: 'warn', Closed: 'ok' }[k.Status]">{{ k.State }}</span></td></tr>
            <tr v-if="!rows.length"><td colspan="7" class="cxEmpty">Aucune demande.</td></tr></tbody></table></div>
      </div>
    </template>
    <template v-else>
      <button class="cxBtn sm cxBack" @click="th = null; load()">← Toutes les demandes</button>
      <div class="cxTop"><h1>{{ th.ticket.Subject }}</h1><span class="cxPill" :class="{ Open: 'bad', Answered: 'warn', Closed: 'ok' }[th.ticket.Status]">{{ th.ticket.State }}</span></div>
      <p class="cxSub">{{ th.ticket.TicketID }} · {{ th.ticket.TenantName }} · {{ th.ticket.CreatedByName }} · {{ th.ticket.Category }} · priorité {{ th.ticket.Priority }}{{ th.ticket.Page ? ' · page ' + th.ticket.Page : '' }} · pris en charge : {{ th.ticket.AssignedTo || 'personne' }}</p>
      <div class="cxRowBtns" style="justify-content:flex-start;margin-bottom:12px">
        <button class="cxBtn" @click="act({ take: true })">Prendre en charge</button>
        <button class="cxBtn" @click="act({ status: th.ticket.Status === 'Closed' ? 'Open' : 'Closed' })">{{ th.ticket.Status === 'Closed' ? 'Rouvrir' : 'Marquer résolue' }}</button>
        <button class="cxBtn" @click="$emit('open', th.ticket.Tenant)">Fiche de la pharmacie</button></div>
      <details v-if="th.ticket.Diag" class="cxCard"><summary style="cursor:pointer;font-weight:700">Diagnostic du poste</summary><pre class="cxMono" style="white-space:pre-wrap">{{ th.ticket.Diag }}</pre></details>
      <div class="cxCard">
        <div ref="box" class="msgs">
          <div v-for="m in th.messages" :key="m.MsgID" class="msg" :class="{ me: m.IsAgent === 'YES', sys: m.Channel === 'system' }"><small>{{ m.AuthorName }} · {{ fd(m.CreatedAt) }}{{ m.Channel === 'whatsapp' ? ' · WhatsApp' : '' }}</small><div>{{ m.Body }}</div>
            <a v-if="m.AttachmentURL" :href="assetUrl(m.AttachmentURL)" target="_blank" rel="noopener">Pièce jointe</a></div>
        </div>
        <form class="reply" @submit.prevent="send"><textarea v-model="txt" rows="3" placeholder="Réponse signée « Support » (Ctrl + Entrée pour envoyer)" @keydown.ctrl.enter="send"></textarea><button class="cxBtn primary" :disabled="!txt.trim()">Envoyer</button></form>
      </div>
    </template>
  </div>
</template>
<script setup>
import { ref, nextTick, onMounted } from 'vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { assetUrl } from '../../utils/format.js';
import { fd } from './fmt.js';
const emit = defineEmits(['changed', 'open']);
const ui = useUi();
const CATS = ['Caisse et ventes', 'Stock et produits', 'Impression et matériel', 'Connexion et comptes', 'Hors ligne et synchronisation', 'Finances et comptabilité', 'RH et paie', 'Autre'];
const rows = ref([]), status = ref('open'), q = ref(''), cat = ref(''), th = ref(null), txt = ref(''), box = ref(null);
let t = null;
const debounced = () => { clearTimeout(t); t = setTimeout(load, 300); };
async function load() { try { rows.value = (await capi.get('/support', { status: status.value, q: q.value, category: cat.value })).rows; } catch (e) { ui.error(e); } }
const scroll = () => nextTick(() => { if (box.value) box.value.scrollTop = box.value.scrollHeight; });
async function open(k) { const r = await ui.run('…', () => capi.get(`/support/${k.Tenant}/${k.TicketID}`)); if (r) { th.value = r; scroll(); emit('changed'); } }
async function act(body) { const r = await ui.run('…', () => capi.post(`/support/${th.value.ticket.Tenant}/${th.value.ticket.TicketID}`, body)); if (r) { th.value = r; scroll(); } }
async function send() { if (!txt.value.trim()) return; await act({ body: txt.value.trim() }); txt.value = ''; }
onMounted(load);
</script>
<style scoped>
.stSel { width: auto; flex: 1; max-width: 100%; }
.msgs { max-height: 55vh; overflow: auto; display: flex; flex-direction: column; gap: 8px; padding: 4px; }
.msg { max-width: 75%; background: #f1f5f6; border-radius: 12px; padding: 8px 12px; white-space: pre-wrap; } .msg small { display: block; color: #7a8b90; font-size: 11px; }
.msg.me { align-self: flex-end; background: #def2ea; } .msg.sys { align-self: center; background: none; color: #7a8b90; font-style: italic; font-size: 12px; }
.reply { display: flex; gap: 8px; margin-top: 12px; } .reply textarea { flex: 1; }
</style>
