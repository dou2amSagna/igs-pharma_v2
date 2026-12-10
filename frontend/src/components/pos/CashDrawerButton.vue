<template>
  <button type="button" class="tbBtn drawerTb" title="Ouvrir le tiroir-caisse sans imprimer (F9)" @click="openAsk"><AppIcon name="drawer" /><span class="drTxt">Tiroir</span></button>

  <!-- ouverture sans dispensation : motif enregistré au nom de l'utilisateur -->
  <AppModal v-if="ask" title="Ouvrir le tiroir sans dispensation" icon="drawer" @close="ask = false">
    <div class="field"><label for="drw-reason">Motif (enregistré avec votre nom)</label>
      <input id="drw-reason" ref="reasonEl" v-model="reason" type="text" maxlength="200" placeholder="ex. Rendre la monnaie" @keydown.enter="confirmOpen"></div>
    <div class="rowFlex" style="gap:6px;flex-wrap:wrap">
      <button v-for="r in QUICK" :key="r" type="button" class="qChip" @click="reason = r">{{ r }}</button>
    </div>
    <p class="fHint" style="margin-top:10px">Branchement : <b>{{ DRAWER_MODES[cfg.mode] }}</b> · <a href="#" @click.prevent="openSettings">Modifier</a>.
      Le titulaire est prévenu de chaque ouverture sans vente.</p>
    <template #footer>
      <button class="btn ghost" @click="ask = false">Annuler</button>
      <button class="btn primary" :disabled="busy || !reason.trim()" @click="confirmOpen"><AppIcon name="unlock" :size="15" />Ouvrir le tiroir</button>
    </template>
  </AppModal>

  <!-- réglage du poste -->
  <AppModal v-if="setup" title="Tiroir-caisse de ce poste" icon="gear" @close="setup = false">
    <div class="drModes" role="radiogroup" aria-label="Branchement du tiroir">
      <label v-for="(l, k) in DRAWER_MODES" :key="k" class="drMode" :class="{ on: edit.mode === k }"><input v-model="edit.mode" type="radio" :value="k"><span>{{ l }}</span></label>
    </div>
    <template v-if="edit.mode !== 'off'">
      <div class="fGrid">
        <div class="field"><label>Broche du tiroir</label><select v-model.number="edit.pin"><option :value="2">Broche 2 (la plus courante)</option><option :value="5">Broche 5</option></select></div>
        <div v-if="edit.mode === 'agent'" class="field"><label>Adresse de l'agent</label><input v-model="edit.agentUrl" type="text"></div>
        <div v-if="edit.mode === 'serial'" class="field"><label>Vitesse du port</label><select v-model.number="edit.baudRate"><option v-for="b in [9600, 19200, 38400, 115200]" :key="b" :value="b">{{ b }} bauds</option></select></div>
      </div>
      <label class="chk"><input v-model="edit.autoCash" type="checkbox"> Ouvrir automatiquement quand des espèces sont encaissées</label>
      <p v-if="edit.mode === 'serial'" class="fHint">{{ serialSupported() ? 'Choisissez le port de l\'imprimante de tickets (ou du tiroir) : le navigateur s\'en souviendra pour ce poste.' : 'Ce navigateur ne gère pas les ports série : utilisez Chrome ou Edge, ou l\'agent igs-tiroir.' }}</p>
      <p v-else class="fHint">Installez l'agent igs-tiroir sur ce poste (dossier deploy/tiroir, lancé au démarrage de Windows). Il transmet l'ouverture à l'imprimante de tickets.</p>
    </template>
    <template #footer>
      <button v-if="edit.mode === 'serial'" class="btn secondary" :disabled="!serialSupported()" @click="pickPort"><AppIcon name="layers" :size="15" />Choisir le port</button>
      <button v-if="edit.mode !== 'off'" class="btn secondary" :disabled="busy" @click="test"><AppIcon name="unlock" :size="15" />Tester l'ouverture</button>
      <button class="btn primary" @click="saveSetup"><AppIcon name="check" :size="15" />Enregistrer</button>
    </template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, nextTick, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import AppModal from '../AppModal.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { drawerConfig, saveDrawerConfig, openDrawer, choosePort, serialSupported, DRAWER_MODES } from '../../utils/drawer.js';

const ui = useUi();
const QUICK = ['Rendre la monnaie', 'Faire de la monnaie', 'Dépôt de fonds', 'Vérification du fond de caisse'];
const ask = ref(false);
const setup = ref(false);
const busy = ref(false);
const reason = ref('');
const reasonEl = ref(null);
const cfg = ref(drawerConfig());
const edit = reactive({ ...cfg.value });

function openAsk() {
  cfg.value = drawerConfig();
  if (cfg.value.mode === 'off') { openSettings(); return; }
  reason.value = '';
  ask.value = true;
  nextTick(() => reasonEl.value && reasonEl.value.focus());
}
function openSettings() { Object.assign(edit, drawerConfig()); ask.value = false; setup.value = true; }

async function confirmOpen() {
  const r = reason.value.trim();
  if (!r || busy.value) return;
  busy.value = true;
  try {
    await openDrawer(cfg.value);
    ask.value = false;
    ui.toast('Tiroir ouvert.');
    // trace et alerte au titulaire (le tiroir est déjà ouvert : une erreur réseau ne doit pas le bloquer)
    java.post('/pos/drawer/openings', { reason: r, via: cfg.value.mode }).catch(() => ui.toast('Ouverture non enregistrée sur le serveur (réseau).', true));
  } catch (e) {
    ui.toast(e.message || 'Le tiroir ne répond pas.', true);
  } finally { busy.value = false; }
}

async function pickPort() {
  try { await choosePort(); edit.mode = 'serial'; ui.toast('Port enregistré pour ce poste.'); } catch (e) { if (e && e.name !== 'NotFoundError') ui.toast(e.message, true); }
}
async function test() {
  busy.value = true;
  try { await openDrawer({ ...drawerConfig(), ...edit }); ui.toast('Impulsion envoyée : le tiroir doit s\'ouvrir.'); } catch (e) { ui.toast(e.message, true); } finally { busy.value = false; }
}
function saveSetup() {
  saveDrawerConfig({ mode: edit.mode, pin: edit.pin, autoCash: edit.autoCash, agentUrl: edit.agentUrl, baudRate: edit.baudRate });
  cfg.value = drawerConfig();
  setup.value = false;
  ui.toast('Réglage du tiroir enregistré sur ce poste.');
}

const onKey = (e) => { if (e.key === 'F9' && !ask.value && !setup.value) { e.preventDefault(); openAsk(); } };
onMounted(() => window.addEventListener('keydown', onKey));
onBeforeUnmount(() => window.removeEventListener('keydown', onKey));
</script>

<style scoped>
.drawerTb { width: auto; padding: 0 10px; gap: 6px; font-weight: 700; font-size: 13px; }
@media (max-width: 900px) { .drTxt { display: none; } .drawerTb { padding: 0; width: 38px; } }
.drModes { display: grid; gap: 6px; margin-bottom: 12px; }
.drMode { display: flex; gap: 10px; align-items: center; border: 1px solid var(--line2); border-radius: 10px; padding: 9px 12px; cursor: pointer; font-weight: 600; }
.drMode.on { border-color: var(--brand); background: var(--brand-soft, var(--softer)); }
.chk { display: flex; gap: 8px; align-items: center; margin: 8px 0; font-weight: 600; }
.qChip { border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 999px; padding: 4px 11px; font: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
</style>
