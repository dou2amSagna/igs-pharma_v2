<template>
  <PageHead title="Aide et support" :sub="agent ? 'Demandes d\'assistance de l\'équipe : répondez dans le chat ou passez sur WhatsApp.' : 'Assistance technique par chat ou WhatsApp, et réponses immédiates aux questions fréquentes.'">
    <button class="btn primary" @click="startNew()"><AppIcon name="plus" :size="15" />Nouvelle demande</button>
    <button v-if="session.isAdmin" class="btn secondary" @click="$router.push('/migration')"><AppIcon name="upload" :size="15" />Migration des données</button>
    <button class="btn secondary" @click="load"><AppIcon name="refresh" :size="15" />Actualiser</button>
  </PageHead>

  <!-- canaux de contact -->
  <div class="chanGrid mb14">
    <button class="chan wa" @click="openWhatsApp()"><AppIcon name="whatsapp" :size="22" /><span><b>WhatsApp</b><small>{{ info.whatsapp ? 'Écrire à ' + info.name : 'Numéro à régler dans Paramètres' }}</small></span></button>
    <button class="chan chat" @click="startNew()"><AppIcon name="mail" :size="22" /><span><b>Chat d'assistance</b><small>Réponse dans l'application, suivi de la demande</small></span></button>
    <a v-if="info.phone" class="chan tel" :href="'tel:' + info.phone"><AppIcon name="help" :size="22" /><span><b>Téléphone</b><small>{{ info.phone }}</small></span></a>
    <a v-if="info.email" class="chan mail" :href="'mailto:' + info.email + '?subject=' + encodeURIComponent('Assistance ' + (session.settings.BusinessName || ''))"><AppIcon name="mail" :size="22" /><span><b>E-mail</b><small>{{ info.email }}</small></span></a>
    <router-link class="chan doc" to="/help"><AppIcon name="list" :size="22" /><span><b>Mode d'emploi</b><small>Guides pas à pas</small></span></router-link>
  </div>
  <p v-if="info.hours" class="fHint" style="margin-top:-6px">{{ info.name }} · {{ info.hours }}</p>

  <div class="supGrid">
    <!-- liste des demandes -->
    <div class="card supList">
      <div class="cardHead"><h3>{{ agent ? 'Demandes de l\'équipe' : 'Mes demandes' }}</h3>
        <select v-model="filter" style="width:auto"><option value="">Toutes</option><option value="Open">À traiter</option><option value="Answered">Répondues</option><option value="Closed">Résolues</option></select></div>
      <div v-if="!rows" class="skel" style="height:200px;margin:10px"></div>
      <p v-else-if="!shown.length" class="fHint" style="padding:14px">Aucune demande. Commencez par les questions fréquentes ci-dessous ou ouvrez une demande.</p>
      <button v-for="t in shown" :key="t.TicketID" class="tk" :class="{ on: cur && cur.ticket.TicketID === t.TicketID }" @click="open(t.TicketID)">
        <span class="tkTop"><b>{{ t.Subject }}</b><span v-if="t.Unread" class="badgeN">{{ t.Unread }}</span></span>
        <small>{{ t.TicketID }} · {{ t.Category }}<template v-if="agent"> · {{ t.CreatedByName }}</template></small>
        <small class="tkLast" v-if="t.Last">{{ t.Last.IsAgent === 'YES' ? 'Assistance : ' : '' }}{{ t.Last.Body }}</small>
        <span class="tkMeta"><span class="pill" :class="STATUS_CLS[t.Status]">{{ STATUS[t.Status] }}</span><span v-if="t.Priority !== 'Normale'" class="pill warn">{{ t.Priority }}</span><small>{{ ago(t.UpdatedAt) }}</small></span>
      </button>
    </div>

    <!-- conversation -->
    <div class="card supChat">
      <template v-if="cur">
        <div class="cardHead"><div><h3>{{ cur.ticket.Subject }}</h3><small style="color:var(--muted)">{{ cur.ticket.TicketID }} · {{ cur.ticket.Category }} · ouverte par {{ cur.ticket.CreatedByName }} le {{ fmtDate(cur.ticket.CreatedAt) }}</small></div>
          <div class="rowFlex" style="gap:6px;flex-wrap:wrap">
            <button class="btn secondary sm wabtn" @click="openWhatsApp(cur)"><AppIcon name="whatsapp" :size="14" />Continuer sur WhatsApp</button>
            <button v-if="cur.ticket.Status !== 'Closed'" class="btn secondary sm" @click="setStatus('Closed')"><AppIcon name="check" :size="14" />Résolu</button>
            <button v-else class="btn ghost sm" @click="setStatus('Open')">Rouvrir</button>
          </div></div>
        <div ref="thread" class="thread">
          <div v-for="msg in cur.messages" :key="msg.MsgID" class="msg" :class="[msg.Channel === 'system' ? 'sys' : msg.IsAgent === 'YES' ? 'them' : 'me', { mine: msg.Author === session.user.username }]">
            <template v-if="msg.Channel === 'system'">{{ msg.Body }} · {{ hm(msg.CreatedAt) }}</template>
            <template v-else>
              <small class="who">{{ msg.IsAgent === 'YES' ? (msg.AuthorName + ' · assistance') : msg.AuthorName }}</small>
              <div class="bubble"><span style="white-space:pre-wrap">{{ msg.Body }}</span>
                <a v-if="msg.AttachmentURL" :href="assetUrl(msg.AttachmentURL)" target="_blank" rel="noopener" class="att"><img v-if="/\.(png|jpe?g|webp|gif)$/i.test(msg.AttachmentURL)" :src="assetUrl(msg.AttachmentURL)" alt="capture"><span v-else>Pièce jointe</span></a>
                <small class="time">{{ hm(msg.CreatedAt) }}</small></div>
            </template>
          </div>
          <details v-if="agent && cur.ticket.Diag" class="diag"><summary>Informations techniques du poste</summary><pre>{{ cur.ticket.Diag }}</pre></details>
        </div>
        <div class="composer">
          <div v-if="replyHints.length && !agent" class="hints"><small>Réponses possibles :</small><button v-for="h in replyHints" :key="h.q" class="hint" @click="faqOpen = h">{{ h.q }}</button></div>
          <div class="rowFlex" style="gap:6px;align-items:flex-end">
            <button class="rowBtn" title="Joindre une capture d'écran" @click="fileEl.click()"><AppIcon :name="pending ? 'check' : 'upload'" :size="15" /></button>
            <input ref="fileEl" type="file" accept="image/*,.pdf" style="display:none" @change="pick">
            <textarea v-model="draft" rows="2" placeholder="Votre message… (Entrée pour envoyer, Maj + Entrée pour aller à la ligne)" @keydown.enter.exact.prevent="send"></textarea>
            <button class="btn primary" :disabled="!draft.trim() && !pending" @click="send"><AppIcon name="chevr" :size="15" />Envoyer</button>
          </div>
          <small v-if="pending" class="fHint">{{ pending.name }} sera joint au message.</small>
        </div>
      </template>
      <div v-else class="empty">
        <AppIcon name="help" :size="34" />
        <b>Comment pouvons-nous vous aider ?</b>
        <input v-model="search" type="search" placeholder="Décrivez votre problème en quelques mots…" style="max-width:420px">
        <div class="faqList"><button v-for="f in (search ? suggest(search, 6) : FAQ.slice(0, 6))" :key="f.q" class="hint" @click="faqOpen = f">{{ f.q }}</button></div>
        <small v-if="search && !suggest(search).length" class="fHint">Pas de réponse toute prête : <a href="#" @click.prevent="startNew(search)">ouvrez une demande</a>.</small>
      </div>
    </div>
  </div>

  <!-- nouvelle demande : réponses immédiates pendant la saisie -->
  <AppModal v-if="form" title="Nouvelle demande d'assistance" icon="help" size="lg" @close="form = null">
    <div class="fGrid">
      <div class="field full"><label>Titre *</label><input v-model="form.subject" type="text" placeholder="Ex. : l'imprimante ne sort plus les tickets"></div>
      <div class="field"><label>Sujet</label><select v-model="form.category"><option v-for="c in info.categories" :key="c">{{ c }}</option></select></div>
      <div class="field"><label>Urgence</label><select v-model="form.priority"><option v-for="c in info.priorities" :key="c">{{ c }}</option></select></div>
      <div class="field full"><label>Décrivez le problème *</label><textarea v-model="form.message" rows="4" placeholder="Que faisiez-vous ? Quel message s'affiche ?"></textarea></div>
    </div>
    <div v-if="formHints.length" class="instant"><b><AppIcon name="info" :size="14" /> Réponse immédiate possible</b>
      <details v-for="f in formHints" :key="f.q"><summary>{{ f.q }}</summary><p>{{ f.a }}</p></details></div>
    <div class="rowFlex" style="gap:8px;margin-top:10px;flex-wrap:wrap">
      <button class="btn secondary sm" @click="fileEl2.click()"><AppIcon :name="form.file ? 'check' : 'upload'" :size="14" />{{ form.file ? form.file.name : 'Joindre une capture d\'écran' }}</button>
      <input ref="fileEl2" type="file" accept="image/*,.pdf" style="display:none" @change="pickForm">
      <label class="rowFlex" style="gap:6px;font-size:13px"><input v-model="form.withDiag" type="checkbox" style="width:auto">Joindre les informations techniques du poste</label>
    </div>
    <template #footer>
      <button class="btn secondary wabtn" @click="openWhatsApp(null, form)"><AppIcon name="whatsapp" :size="15" />Envoyer par WhatsApp</button>
      <button class="btn primary" @click="create"><AppIcon name="mail" :size="15" />Envoyer dans le chat</button>
    </template>
  </AppModal>

  <AppModal v-if="faqOpen" :title="faqOpen.q" icon="info" @close="faqOpen = null">
    <p style="line-height:1.6">{{ faqOpen.a }}</p>
    <template #footer><button class="btn secondary" @click="startNew(faqOpen.q); faqOpen = null">Ça ne règle pas mon problème</button><button class="btn primary" @click="faqOpen = null">Merci, c'est réglé</button></template>
  </AppModal>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue';
import { useRoute } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { useOffline } from '../stores/offline.js';
import { api } from '../api.js';
import { fmtDate, assetUrl, fileToBase64 } from '../utils/format.js';
import { FAQ, suggest } from '../utils/faq.js';
import { diagnostics, whatsappLink } from '../utils/support.js';

const STATUS = { Open: 'À traiter', Answered: 'Répondue', Closed: 'Résolue' };
const STATUS_CLS = { Open: 'warn', Answered: 'ok', Closed: '' };
const session = useSession();
const ui = useUi();
const off = useOffline();
const route = useRoute();
const rows = ref(null);
const agent = ref(false);
const info = ref({ categories: [], priorities: [], name: 'Assistance IGS Pharma' });
const filter = ref('');
const cur = ref(null);
const draft = ref('');
const pending = ref(null);
const fileEl = ref(null);
const fileEl2 = ref(null);
const thread = ref(null);
const form = ref(null);
const faqOpen = ref(null);
const search = ref('');
let timer = null;

const shown = computed(() => (rows.value || []).filter((t) => !filter.value || t.Status === filter.value));
const formHints = computed(() => (form.value ? suggest(form.value.subject + ' ' + form.value.message, 3) : []));
const replyHints = computed(() => (cur.value && cur.value.messages.length === 1 ? suggest(cur.value.ticket.Subject + ' ' + cur.value.messages[0].Body, 2) : []));
const diag = () => diagnostics(session, { page: route.query.from || '', pending: off.pending });
const hm = (d) => String(d || '').slice(11, 16);
function ago(d) {
  const t = Date.parse(String(d).replace(' ', 'T'));
  if (!t) return '';
  const min = Math.round((Date.now() - t) / 60000);
  return min < 1 ? 'à l\'instant' : min < 60 ? 'il y a ' + min + ' min' : min < 1440 ? 'il y a ' + Math.round(min / 60) + ' h' : fmtDate(d);
}

async function load(silent) {
  const r = silent ? await api.get('/support/tickets').catch(() => null) : await ui.run('Chargement...', () => api.get('/support/tickets'));
  if (!r) return;
  rows.value = r.rows; agent.value = r.agent; info.value = r.info;
  if (cur.value) { const t = r.rows.find((x) => x.TicketID === cur.value.ticket.TicketID); if (t && t.Unread) open(t.TicketID, true); }
}
async function open(id, silent) {
  const r = silent ? await api.get('/support/tickets/' + encodeURIComponent(id)).catch(() => null) : await ui.run('Chargement...', () => api.get('/support/tickets/' + encodeURIComponent(id)));
  if (!r) return;
  cur.value = r;
  const t = (rows.value || []).find((x) => x.TicketID === id); if (t) t.Unread = 0;
  window.dispatchEvent(new Event('support-read'));
  await nextTick(); if (thread.value) thread.value.scrollTop = thread.value.scrollHeight;
}
function startNew(text = '') {
  form.value = { subject: text.slice(0, 120), category: (info.value.categories || [])[0] || 'Autre', priority: 'Normale', message: '', withDiag: true, file: null };
}
async function pickFile(e) {
  const f = e.target.files[0]; e.target.value = '';
  if (!f) return null;
  if (f.size > 8 * 1024 * 1024) { ui.toast('Le fichier doit faire moins de 8 Mo.', true); return null; }
  return fileToBase64(f);
}
async function pick(e) { pending.value = await pickFile(e); }
async function pickForm(e) { form.value.file = await pickFile(e); }
const upload = async (f) => (f ? (await api.post('/support/upload', { name: f.name, type: f.type, base64: f.base64 })).url : '');
async function create() {
  const f = form.value;
  if (!f.subject.trim() || !f.message.trim()) { ui.toast('Le titre et la description sont obligatoires.', true); return; }
  const r = await ui.run('Envoi...', async () => api.post('/support/tickets', { subject: f.subject, category: f.category, priority: f.priority, message: f.message, attachmentUrl: await upload(f.file), page: route.query.from || '', diag: f.withDiag ? diag() : '' }));
  if (r) { form.value = null; ui.toast('Demande ' + r.ticketId + ' envoyée : vous serez prévenu de la réponse.'); await load(true); open(r.ticketId); }
}
async function send() {
  if (!draft.value.trim() && !pending.value) return;
  const id = cur.value.ticket.TicketID;
  const ok = await ui.run('Envoi...', async () => { await api.post('/support/tickets/' + encodeURIComponent(id) + '/messages', { body: draft.value, attachmentUrl: await upload(pending.value) }); return true; });
  if (ok) { draft.value = ''; pending.value = null; await open(id, true); load(true); }
}
async function setStatus(status) {
  let rating = 0;
  if (status === 'Closed' && !agent.value) {
    const v = await ui.ask({ title: 'Demande résolue', icon: 'check', message: 'Êtes-vous satisfait de l\'aide reçue ?', buttons: [{ label: 'Pas vraiment', value: 2, cls: 'secondary' }, { label: 'Oui', value: 5, cls: 'primary' }] });
    if (v === null || v === undefined) return;
    rating = v;
  }
  const id = cur.value.ticket.TicketID;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/support/tickets/' + encodeURIComponent(id) + '/status', { status, rating }); return true; });
  if (ok) { await open(id, true); load(true); }
}
/** WhatsApp : message prérempli avec la demande et les informations du poste ; la conversation est tracée. */
async function openWhatsApp(c, f) {
  const lines = [`Bonjour ${info.value.name}, j'ai besoin d'aide.`];
  if (c) {
    lines.push('', `Demande ${c.ticket.TicketID} : ${c.ticket.Subject} (${c.ticket.Category}, ${c.ticket.Priority})`);
    c.messages.filter((x) => x.Channel !== 'system').slice(-6).forEach((x) => lines.push(`- ${x.AuthorName} : ${x.Body}`));
  } else if (f) {
    lines.push('', `Sujet : ${f.subject || '-'} (${f.category}, ${f.priority})`, f.message || '');
  }
  lines.push('', '— Informations du poste —', c && c.ticket.Diag ? c.ticket.Diag : diag());
  if (!info.value.whatsapp && !(await ui.confirm('WhatsApp', 'Aucun numéro d\'assistance n\'est réglé (Paramètres → Aide et support). WhatsApp s\'ouvrira pour choisir le destinataire.', 'Continuer'))) return;
  window.open(whatsappLink(info.value.whatsapp, lines.join('\n')), '_blank', 'noopener');
  if (c) { await api.post('/support/tickets/' + encodeURIComponent(c.ticket.TicketID) + '/whatsapp', {}).catch(() => null); open(c.ticket.TicketID, true); }
}

onMounted(async () => {
  await load();
  if (route.query.ticket) open(String(route.query.ticket));
  else if (route.query.new !== undefined) startNew(String(route.query.new || ''));
  timer = setInterval(() => load(true), 15000);
});
onBeforeUnmount(() => clearInterval(timer));
</script>

<style scoped>
.chanGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 10px; }
.chan { display: flex; align-items: center; gap: 12px; padding: 13px 14px; border-radius: 14px; border: 1px solid var(--line); background: var(--card); color: var(--ink); text-decoration: none; text-align: left; cursor: pointer; font: inherit; transition: transform .15s, box-shadow .15s; }
.chan:hover { transform: translateY(-2px); box-shadow: var(--shadow); }
.chan span { display: grid; gap: 2px; }
.chan small { color: var(--muted); font-size: 12px; }
.chan.wa { border-color: #25D366; }
.chan.wa :deep(.ic) { color: #25D366; }
.chan.chat :deep(.ic) { color: var(--brand); }
.wabtn :deep(.ic) { color: #25D366; }
.supGrid { display: grid; grid-template-columns: 330px 1fr; gap: 12px; align-items: start; }
@media (max-width: 900px) { .supGrid { grid-template-columns: 1fr; } }
.supList { max-height: 640px; overflow-y: auto; }
.tk { display: grid; gap: 3px; width: 100%; text-align: left; padding: 11px 14px; border: none; border-top: 1px solid var(--line); background: transparent; color: var(--ink); cursor: pointer; font: inherit; }
.tk:hover, .tk.on { background: var(--softer); }
.tk.on { box-shadow: inset 3px 0 0 var(--brand); }
.tkTop { display: flex; justify-content: space-between; gap: 8px; }
.tk small { color: var(--muted); font-size: 11.5px; }
.tkLast { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.tkMeta { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.badgeN { background: #25D366; color: #fff; border-radius: 99px; font-size: 11px; font-weight: 800; padding: 1px 7px; height: fit-content; }
.supChat { display: flex; flex-direction: column; min-height: 520px; }
.thread { flex: 1; overflow-y: auto; padding: 14px; display: flex; flex-direction: column; gap: 10px; max-height: 470px; background: var(--softer); }
.msg { display: flex; flex-direction: column; max-width: 78%; }
.msg.me { align-self: flex-end; align-items: flex-end; }
.msg.them { align-self: flex-start; }
.msg.sys { align-self: center; max-width: 90%; font-size: 11.5px; color: var(--muted); background: var(--card); border-radius: 99px; padding: 3px 12px; }
.who { font-size: 11px; color: var(--muted); margin: 0 4px 2px; }
.bubble { padding: 9px 12px; border-radius: 14px; background: var(--card); border: 1px solid var(--line); position: relative; line-height: 1.45; }
.msg.me .bubble { background: #DCF8C6; border-color: #C5EBAE; color: #12261A; border-bottom-right-radius: 4px; }
.msg.them .bubble { border-bottom-left-radius: 4px; }
.time { display: block; text-align: right; font-size: 10.5px; opacity: .6; margin-top: 3px; }
.att img { display: block; max-width: 220px; border-radius: 8px; margin-top: 6px; }
.diag pre { font-size: 11px; white-space: pre-wrap; background: var(--card); padding: 8px; border-radius: 8px; }
.composer { border-top: 1px solid var(--line); padding: 10px; display: grid; gap: 6px; }
.composer textarea { flex: 1; resize: vertical; min-height: 42px; }
.hints, .faqList { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
.faqList { justify-content: center; max-width: 620px; }
.hint { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 99px; padding: 6px 12px; font-size: 12.5px; cursor: pointer; font: inherit; font-size: 12.5px; }
.hint:hover { border-color: var(--brand); }
.empty { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 12px; padding: 30px; text-align: center; color: var(--ink); }
.empty > :deep(.ic) { color: var(--brand); }
.instant { margin-top: 12px; padding: 10px 12px; border-radius: 12px; background: var(--softer); border: 1px dashed var(--brand); display: grid; gap: 6px; }
.instant summary { cursor: pointer; font-weight: 600; }
.instant p { margin: 6px 0 0; line-height: 1.5; }
</style>
