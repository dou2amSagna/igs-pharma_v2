<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Conditions d'utilisation</h1></div>
    <p class="cxSub">Le texte que chaque personne lit et signe à sa première connexion au logiciel des pharmacies (jamais à la console). Tant qu'aucune version n'est publiée, personne n'a rien à signer. Une nouvelle version, ou un changement de profil (caissier devenu pharmacien, pharmacien autorisé à encaisser), demande une nouvelle signature.</p>
    <div v-if="!p" class="skel" style="height:200px"></div>
    <template v-else>
      <div class="cxCard"><h2>Version en vigueur</h2>
        <template v-if="p.current"><p class="cxSub">Version {{ p.current.Version }} · publiée le {{ fd(p.current.PublishedAt) }} par {{ p.current.PublishedBy }}</p><pre class="txt">{{ p.current.Text }}</pre></template>
        <p v-else class="cxEmpty">Aucune version publiée : le logiciel ne demande aucune signature.</p>
        <template v-if="!draft">
          <button class="cxBtn primary" @click="draft = p.current ? p.current.Text : p.proposed">{{ p.current ? 'Préparer une nouvelle version' : 'Commencer avec le texte proposé' }}</button>
          <p v-if="!p.current" class="cxSub" style="margin-top:6px">Le texte proposé est un point de départ : à faire relire par un juriste avant de le publier.</p>
        </template>
      </div>
      <div v-if="draft !== null" class="cxCard"><div class="cxCardHead"><h2>Brouillon</h2><span v-if="p.draft" class="cxPill warn">enregistré</span></div>
        <textarea v-model="draft" rows="22" class="ed"></textarea>
        <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn" @click="saveDraft">Enregistrer le brouillon</button>
          <button class="cxBtn primary" :disabled="!p.draft" @click="publish">Publier (signature demandée à tous)</button>
          <button class="cxBtn danger" @click="dropDraft">Abandonner</button></div>
        <p class="cxSub">Enregistrez le brouillon avant de le publier.</p>
      </div>
      <div v-if="p.signatures.length" class="cxCard"><h2>Signatures par pharmacie (version {{ p.current.Version }})</h2>
        <table class="cxTable"><thead><tr><th>Pharmacie</th><th class="r">Signées</th><th>Restent à signer</th></tr></thead>
          <tbody><tr v-for="s in p.signatures" :key="s.Code"><td>{{ s.Name }}</td><td class="r"><span class="cxPill" :class="s.signed === s.total ? 'ok' : 'warn'">{{ s.signed }} / {{ s.total }}</span></td><td>{{ s.missing.join(', ') || '—' }}</td></tr></tbody></table></div>
      <div v-if="p.published.length" class="cxCard"><h2>Versions publiées</h2>
        <table class="cxTable"><thead><tr><th>Version</th><th>Publiée le</th><th>Par</th><th></th></tr></thead>
          <tbody><tr v-for="v in p.published" :key="v.Version"><td>{{ v.Version }}</td><td>{{ fd(v.PublishedAt) }}</td><td>{{ v.PublishedBy }}</td><td><button class="cxLink" @click="view(v)">Lire</button></td></tr></tbody></table></div>
    </template>
    <div v-if="reading" class="cxModalBack" @mousedown.self="reading = null"><div class="cxModal"><h2>Version {{ reading.Version }}</h2><pre class="txt">{{ reading.Text }}</pre><div class="cxModalFoot"><button class="cxBtn" @click="reading = null">Fermer</button></div></div></div>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';
const ui = useUi();
const p = ref(null), draft = ref(null), reading = ref(null);
async function load() { try { p.value = await capi.get('/terms'); if (p.value.draft) draft.value = p.value.draft.Text; } catch (e) { ui.error(e); } }
async function saveDraft() { const r = await ui.run('…', () => capi.post('/terms/draft', { text: draft.value })); if (r) { p.value = r; ui.toast('Brouillon enregistré.'); } }
async function publish() {
  if (!(await ui.confirm('Publier', 'Publier cette version ? Chaque utilisateur de chaque pharmacie devra la lire et la signer à sa prochaine connexion.', 'Publier'))) return;
  const r = await ui.run('…', () => capi.post('/terms/publish')); if (r) { p.value = r; draft.value = null; ui.toast('Version publiée.'); }
}
async function dropDraft() { if (await ui.confirm('Abandonner', 'Supprimer le brouillon ?', 'Supprimer', true)) { const r = await ui.run('…', () => capi.del('/terms/draft')); if (r) { p.value = r; draft.value = null; } } }
async function view(v) { const r = await ui.run('…', () => capi.get('/terms/' + v.Version)); if (r) reading.value = r.terms; }
onMounted(load);
</script>
<style scoped>
.txt { white-space: pre-wrap; font-family: inherit; font-size: 13px; background: #f7fafa; border-radius: 8px; padding: 12px; max-height: 420px; overflow: auto; }
.ed { width: 100%; font-family: inherit; font-size: 13px; line-height: 1.5; }
</style>
