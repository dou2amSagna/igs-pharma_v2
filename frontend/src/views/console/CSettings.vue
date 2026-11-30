<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Réglages</h1></div>
    <div v-if="!s" class="skel" style="height:300px"></div>
    <template v-else>
      <div class="cxCard">
        <h2>Mentions légales</h2><p class="cxSub">Imprimées sur les factures d'abonnement remises aux pharmacies.</p>
        <div class="cxForm">
          <div class="field full"><label>Raison sociale</label><input v-model="s.LegalName"></div>
          <div class="field full"><label>Adresse</label><input v-model="s.LegalAddress"></div>
          <div class="field"><label>Téléphone</label><input v-model="s.LegalPhone"></div><div class="field"><label>E-mail</label><input v-model="s.LegalEmail"></div>
          <div class="field"><label>NINEA</label><input v-model="s.LegalNinea"></div><div class="field"><label>RC</label><input v-model="s.LegalRc"></div>
        </div>
        <h2 style="margin-top:18px">Abonnements</h2>
        <div class="cxForm"><div class="field"><label>Délai de grâce après l'échéance (jours)</label><input v-model="s.GraceDays" type="number" min="0"></div></div>
        <p class="cxSub">Passé ce délai, une pharmacie en suspension automatique est suspendue : un paiement la réactive.</p>
        <h2 style="margin-top:18px">Supervision</h2>
        <div class="cxForm">
          <div class="field"><label>Pharmacie « inactive » après (jours sans activité)</label><input v-model="s.InactiveDays" type="number" min="1"></div>
          <div class="field"><label>Déconnexion de la console après</label><select v-model="s.IdleMinutes"><option value="15">15 minutes</option><option value="30">30 minutes</option><option value="60">1 heure</option><option value="240">4 heures</option></select></div>
          <div class="field"><label>IA : taux du dollar (FCFA pour 1 $)</label><input v-model="s.UsdRate" type="number" min="0" placeholder="ex. 600"></div>
          <div class="field"><label>IA : questions par utilisateur et par jour (par défaut)</label><input v-model="s.AiDailyQuestions" type="number" min="0"></div>
          <div class="field"><label>IA, prix de secours : FCFA par million de jetons en entrée</label><input v-model="s.FallbackIn" type="number" min="0"></div>
          <div class="field"><label>IA, prix de secours : FCFA par million de jetons en sortie</label><input v-model="s.FallbackOut" type="number" min="0"></div>
          <div class="field"><label>IA : fournisseur par défaut</label><select v-model="s.AiDefaultProvider"><option value="">Automatique (selon les clés)</option><option value="anthropic">Anthropic (Claude)</option><option value="openai">Compatible OpenAI</option></select></div>
          <label class="cxChk full"><input type="checkbox" :checked="s.AiAutoExpense === 'YES'" @change="s.AiAutoExpense = $event.target.checked ? 'YES' : 'NO'"> Inscrire chaque mois la consommation d'IA dans les dépenses</label>
        </div>
        <p class="cxSub">Le coût de l'IA vient du prix de chaque modèle, en dollars par million de jetons (Finances → Coût de l'IA), converti avec ce taux ; chaque appel est chiffré le jour où il est fait. Les prix de secours, en FCFA, ne servent qu'aux appels d'un modèle sans prix. Inscrite automatiquement, la consommation devient une dépense « IA » de chaque mois terminé : ne saisissez plus alors les recharges du fournisseur en dépense, elles seraient comptées deux fois.</p>
        <button class="cxBtn primary" @click="save">Enregistrer</button>
      </div>
      <div class="cxCard"><h2>Clés d'IA communes</h2>
        <p class="cxSub">Utilisées par toutes les pharmacies qui n'ont pas leur propre clé. Sans clé ici, le serveur utilise celle du fichier .env. Un changement s'applique tout de suite, sans redémarrage.</p>
        <div v-if="!keys.secretSet" class="cxAlert bad"><AppIcon name="alert" :size="15" />Pour enregistrer une clé ici, ajoutez AI_KEYS_SECRET dans backend/.env du serveur (valeur donnée par : openssl rand -base64 32), puis redémarrez le serveur.</div>
        <table class="cxTable"><thead><tr><th>Fournisseur</th><th>Clé enregistrée ici</th><th>Utilisée actuellement</th><th></th></tr></thead>
          <tbody><tr v-for="k in keys.rows" :key="k.key"><td>{{ k.label }}<small v-if="k.key === 'openai' && k.baseUrl">{{ k.baseUrl }}</small></td><td>{{ k.stored ? k.hint + ' (' + fd(k.savedAt) + ')' : 'Aucune' }}</td>
            <td><span class="cxPill" :class="k.used === 'none' ? '' : 'info'">{{ { console: 'Clé de la console', env: 'Fichier .env du serveur', none: 'Aucune clé' }[k.used] }}</span></td>
            <td><div class="cxRowBtns"><button class="cxBtn sm" :disabled="!keys.secretSet" @click="editKey(k)"><AppIcon name="lock" :size="12" />Saisir une clé</button><button class="cxBtn sm" :disabled="k.used === 'none' && k.key !== 'openai'" @click="test(k)">Tester</button><button v-if="k.stored" class="cxLink bad" @click="clear(k)">Supprimer</button></div></td></tr></tbody></table>
      </div>
    </template>
  </div>
</template>
<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi } from '../../utils/consoleApi.js';
import { fd } from './fmt.js';
const emit = defineEmits(['brand']);
const ui = useUi();
const s = ref(null), keys = ref({ rows: [], secretSet: false });
async function load() { try { const r = await capi.get('/settings'); s.value = r.settings; keys.value = r.keys; } catch (e) { ui.error(e); } }
async function save() { const r = await ui.run('…', () => capi.put('/settings', s.value)); if (r) { s.value = r.settings; emit('brand', r.settings.LegalName); ui.toast('Réglages enregistrés.'); } }
async function editKey(k) {
  const fields = [{ key: 'key', label: k.key === 'anthropic' ? 'Clé API (sk-ant-…)' : 'Clé API (vide pour Ollama local)' }];
  if (k.key === 'openai') fields.push({ key: 'baseUrl', label: 'Adresse de l\'API (ex. https://api.deepseek.com/v1)', value: k.baseUrl || '' });
  const r = await ui.form({ title: k.label, fields, okLabel: 'Enregistrer' });
  if (!r) return;
  const out = await ui.run('…', () => capi.post('/settings/ai-keys/' + k.key, r)); if (out) { keys.value = out.keys; ui.toast('Clé enregistrée (chiffrée sur le serveur).'); }
}
async function clear(k) { if (await ui.confirm('Supprimer', `Supprimer la clé ${k.label} enregistrée dans la console ?`, 'Supprimer', true)) { const out = await ui.run('…', () => capi.post('/settings/ai-keys/' + k.key, { clear: true })); if (out) keys.value = out.keys; } }
async function test(k) { const r = await ui.run('Test…', () => capi.post(`/settings/ai-keys/${k.key}/test`)); if (r) ui.toast(r.message); }
onMounted(load);
</script>
