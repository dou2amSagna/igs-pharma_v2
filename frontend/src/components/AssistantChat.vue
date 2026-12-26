<template>
  <div class="aiChat" :class="{ compact }">
    <div ref="thread" class="aiThread" @click="onLink">
      <div v-if="!chat.length" class="aiHello">
        <span class="aiLogo"><AppIcon name="sparkle" :size="26" /></span>
        <b>Bonjour {{ firstName }}, je suis l'assistant IA d'IGS Pharma.</b>
        <small>{{ info.ai ? 'Posez votre question : chiffres de la pharmacie (ventes, stock, péremptions, caisses, fournisseurs), commande à préparer, où trouver une fonction, contenus d\'IGS Dico. Je ne vois que les données autorisées pour votre rôle et je ne modifie rien.' : 'Je vous guide dans le logiciel (où trouver une fonction, comment faire une action) à partir de l\'aide intégrée.' }}</small>
        <div class="aiSugg"><button v-for="s in info.suggestions" :key="s" @click="send(s)">{{ s }}</button></div>
      </div>
      <div v-for="(msg, i) in chat" :key="i" class="aiMsg" :class="msg.role">
        <span v-if="msg.role === 'assistant'" class="aiAv"><AppIcon name="sparkle" :size="14" /></span>
        <div class="aiBubble"><div v-if="msg.role === 'assistant'" v-html="renderMd(msg.content)"></div><span v-else style="white-space:pre-wrap">{{ msg.content }}</span>
          <div v-if="msg.ai && msg.sources && msg.sources.length" class="aiSrc">Voir : <a v-for="s in msg.sources" :key="s.path" href="#" class="aiLink" :data-to="s.path">{{ s.title }}</a></div>
          <small v-if="msg.notice" class="aiNotice">{{ msg.notice }}</small>
          <div v-if="msg.role === 'assistant'" class="aiTools"><small>{{ msg.ai ? 'Assistant IA' : 'Aide intégrée' }}</small><button title="Copier" @click.stop="copy(msg.content)"><AppIcon name="list" :size="12" /></button></div></div>
      </div>
      <div v-if="busy" class="aiMsg assistant"><span class="aiAv"><AppIcon name="sparkle" :size="14" /></span><div class="aiBubble dots"><i></i><i></i><i></i></div></div>
    </div>
    <div class="aiInput">
      <textarea ref="inp" v-model="draft" rows="1" :placeholder="info.ai ? 'Ex. : quel est mon chiffre d\'affaires de la semaine ?' : 'Ex. : où se trouve la clôture de caisse ?'" @keydown.enter.exact.prevent="send()" @input="grow"></textarea>
      <button class="aiSend" :disabled="busy || !draft.trim()" title="Envoyer" @click="send()"><AppIcon name="chevr" :size="18" /></button>
    </div>
    <div class="aiFoot"><small>{{ info.ai ? 'Réponses générées par l\'IA à partir des données de la pharmacie : vérifiez les informations importantes.' : 'Assistant IA non activé pour la pharmacie : réponses tirées de l\'aide intégrée.' }}</small><button v-if="chat.length" class="linkBtn" @click="reset">Nouvelle conversation</button></div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, nextTick } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from './AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { chat, renderMd, assistantOpen } from '../utils/assistant.js';

defineProps({ compact: Boolean });
defineExpose({ send: (q) => send(q) });
const session = useSession();
const ui = useUi();
const router = useRouter();
const info = ref({ ai: false, suggestions: [] });
const draft = ref('');
const busy = ref(false);
const thread = ref(null);
const inp = ref(null);
const firstName = computed(() => String(session.user.name || session.user.username || '').split(' ')[0]);

const scroll = async () => { await nextTick(); if (thread.value) thread.value.scrollTop = thread.value.scrollHeight; };
function grow() { const t = inp.value; if (!t) return; t.style.height = 'auto'; t.style.height = Math.min(140, t.scrollHeight) + 'px'; }
async function send(text) {
  const q = String(text ?? draft.value).trim();
  if (!q || busy.value) return;
  chat.value.push({ role: 'user', content: q });
  draft.value = ''; grow(); busy.value = true; scroll();
  try {
    const r = await api.post('/assistant/ask', { messages: chat.value.map((m) => ({ role: m.role, content: m.content })) });
    chat.value.push({ role: 'assistant', content: r.answer, ai: r.ai, notice: r.notice || '', sources: r.sources || [] });
  } catch (e) {
    chat.value.push({ role: 'assistant', content: 'Désolé, je n\'ai pas pu répondre : ' + e.message, ai: false });
  }
  busy.value = false; scroll();
}
function reset() { chat.value = []; }
function onLink(e) {
  const a = e.target.closest('a.aiLink');
  if (!a) return;
  e.preventDefault();
  assistantOpen.value = false;
  router.push(a.dataset.to);
}
async function copy(t) { try { await navigator.clipboard.writeText(t); ui.toast('Réponse copiée.'); } catch (e) { ui.toast('Copie impossible.', true); } }
onMounted(async () => { info.value = await api.get('/assistant/info').catch(() => info.value); scroll(); if (inp.value) inp.value.focus(); });
</script>

<style scoped>
.aiChat { display: flex; flex-direction: column; height: 100%; min-height: 0; background: var(--card); }
.aiThread { flex: 1; overflow-y: auto; padding: 16px; display: flex; flex-direction: column; gap: 12px; }
.aiHello { margin: auto; text-align: center; display: grid; gap: 8px; justify-items: center; max-width: 520px; }
.aiHello small { color: var(--muted); line-height: 1.5; }
.aiLogo, .aiAv { background: linear-gradient(135deg, #8EBD9D, #FAD564); color: #14262E; display: flex; align-items: center; justify-content: center; }
.aiLogo { width: 52px; height: 52px; border-radius: 16px; animation: aiPulse 2.4s ease-in-out infinite; }
@keyframes aiPulse { 50% { transform: scale(1.06) rotate(-3deg); } }
.aiSugg { display: flex; flex-wrap: wrap; gap: 6px; justify-content: center; margin-top: 6px; }
.aiSugg button { border: 1px solid var(--line2); background: var(--softer); color: var(--ink); border-radius: 99px; padding: 7px 12px; font: inherit; font-size: 12.5px; cursor: pointer; }
.aiSugg button:hover { border-color: var(--brand); }
.aiMsg { display: flex; gap: 8px; align-items: flex-start; max-width: 88%; }
.aiMsg.user { align-self: flex-end; }
.aiAv { width: 26px; height: 26px; border-radius: 9px; flex: none; margin-top: 2px; }
.aiBubble { padding: 9px 13px; border-radius: 14px; background: var(--softer); border: 1px solid var(--line); line-height: 1.5; font-size: 13.5px; }
.aiMsg.user .aiBubble { background: var(--brand); color: var(--brand-ink); border-color: var(--brand); border-bottom-right-radius: 4px; }
.aiMsg.assistant .aiBubble { border-top-left-radius: 4px; }
.aiBubble :deep(p) { margin: 0 0 6px; }
.aiBubble :deep(p:last-child) { margin-bottom: 0; }
.aiBubble :deep(ul) { margin: 4px 0 6px; padding-left: 18px; }
.aiBubble :deep(a) { color: var(--price); font-weight: 700; }
.aiBubble :deep(.aiTableWrap) { overflow-x: auto; margin: 4px 0 6px; }
.aiBubble :deep(table) { border-collapse: collapse; font-size: 12.5px; }
.aiBubble :deep(th), .aiBubble :deep(td) { border: 1px solid var(--line2); padding: 3px 7px; text-align: left; white-space: nowrap; }
.aiBubble :deep(th) { background: var(--card); }
.aiSrc { margin-top: 6px; font-size: 12px; display: flex; flex-wrap: wrap; gap: 4px 10px; }
.aiSrc a { color: var(--price); font-weight: 700; }
.aiNotice { display: block; margin-top: 6px; color: var(--warn-ink); font-size: 11.5px; }
.aiTools { display: flex; align-items: center; gap: 6px; margin-top: 4px; opacity: .55; }
.aiTools button { border: none; background: none; cursor: pointer; color: inherit; padding: 0; display: flex; }
.dots { display: flex; gap: 4px; padding: 13px; }
.dots i { width: 7px; height: 7px; border-radius: 50%; background: var(--muted); animation: aiDot 1.2s infinite; }
.dots i:nth-child(2) { animation-delay: .15s; } .dots i:nth-child(3) { animation-delay: .3s; }
@keyframes aiDot { 0%, 80%, 100% { opacity: .25; transform: translateY(0); } 40% { opacity: 1; transform: translateY(-3px); } }
.aiInput { display: flex; gap: 8px; align-items: flex-end; padding: 10px 12px; border-top: 1px solid var(--line); }
.aiInput textarea { flex: 1; resize: none; border-radius: 14px; min-height: 42px; max-height: 140px; padding: 10px 12px; }
.aiSend { width: 42px; height: 42px; border-radius: 50%; border: none; background: linear-gradient(135deg, #8EBD9D, #FAD564); color: #14262E; cursor: pointer; display: flex; align-items: center; justify-content: center; flex: none; }
.aiSend:disabled { opacity: .45; cursor: default; }
.aiFoot { display: flex; justify-content: space-between; gap: 8px; padding: 0 14px 10px; color: var(--muted); font-size: 11.5px; }
.linkBtn { border: none; background: none; color: var(--brand); cursor: pointer; font-size: 12px; text-decoration: underline; padding: 0; }
.compact .aiThread { padding: 12px; }
</style>
