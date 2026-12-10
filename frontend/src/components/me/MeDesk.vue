<template>
  <!-- Mon espace : fiche professionnelle et coordonnées (mode profile) ; notes de service et demandes à la direction (mode desk) -->
  <div v-if="!p" class="skel" style="height:200px"></div>

  <div v-else-if="mode === 'profile'" class="meDeskGrid">
    <div class="card"><div class="cardHead"><h3>Informations professionnelles</h3></div><div class="cardBody">
      <template v-if="p.linked">
        <div v-for="r in proRows" :key="r[0]" class="kvRow"><span>{{ r[0] }}</span><b>{{ r[1] || '-' }}</b></div>
        <p class="fHint">Pour corriger ces informations, faites une demande à la direction (onglet Communications).</p>
      </template>
      <p v-else class="fHint">Votre compte n'est relié à aucune fiche du personnel : le responsable RH la relie dans Espace RH › Employés.</p>
    </div></div>
    <div v-if="p.linked" class="card"><div class="cardHead"><h3>Mes coordonnées</h3></div><div class="cardBody">
      <div class="fGrid">
        <div class="field"><label>Téléphone</label><input v-model="c.phone" type="tel" maxlength="40"></div>
        <div class="field"><label>E-mail</label><input v-model="c.email" type="email" maxlength="160"></div>
        <div class="field" style="grid-column:1/-1"><label>Adresse</label><input v-model="c.address" maxlength="300"></div>
        <div class="field" style="grid-column:1/-1"><label>Personne à prévenir (nom et téléphone)</label><input v-model="c.emergencyContact" maxlength="200" placeholder="ex. Awa Diop, 77 000 00 00"></div>
        <div class="field"><label>Paiement du salaire</label><select v-model="c.paymentMethod"><option v-for="x in PAY" :key="x">{{ x }}</option></select></div>
        <div class="field"><label>{{ c.paymentMethod === 'Espèces' ? 'Compte (sans objet)' : 'Numéro ou compte' }}</label><input v-model="c.paymentAccount" maxlength="100" :disabled="c.paymentMethod === 'Espèces'" :placeholder="c.paymentMethod === 'Virement' ? 'RIB / IBAN' : 'numéro Wave / Orange Money'"></div>
      </div>
      <button class="btn primary" type="button" :disabled="busy" @click="saveContact"><AppIcon name="check" :size="15" />Enregistrer mes coordonnées</button>
      <p class="fHint" style="margin-bottom:0">Le responsable RH est prévenu de la mise à jour.</p>
    </div></div>
  </div>

  <div v-else class="meDeskGrid">
    <div class="card"><div class="cardHead"><h3>Notes de service et annonces</h3></div><div class="cardBody">
      <div v-for="n in notes" :key="n.id" class="annBar" :class="n.level === 'danger' ? 'danger' : n.level === 'warning' ? 'warning' : 'info'" style="display:block;margin-bottom:8px">
        <b>{{ n.title }}</b><div style="white-space:pre-line;margin-top:3px">{{ n.body }}</div>
        <small style="opacity:.75">{{ n.createdBy }} · {{ fd(n.startsOn) }}{{ n.endsOn ? ' au ' + fd(n.endsOn) : '' }}</small>
      </div>
      <p v-if="!notes.length" class="fHint">Aucune annonce en cours.</p>
    </div></div>
    <div class="card"><div class="cardHead"><h3>Écrire à la direction</h3></div><div class="cardBody">
      <div class="field"><label>Objet</label><select v-model="msg.type"><option v-for="t in p.requestTypes" :key="t">{{ t }}</option></select></div>
      <div class="field"><label>Message</label><textarea v-model="msg.body" rows="4" maxlength="2000" placeholder="Votre message à la direction / aux RH"></textarea></div>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="btn primary" type="button" :disabled="busy || !msg.body.trim()" @click="send"><AppIcon name="mail" :size="15" />Envoyer la demande</button>
        <router-link v-if="session.has('messages')" class="btn secondary" to="/messages">Messagerie</router-link>
      </div>
    </div></div>
    <div class="card" style="grid-column:1/-1"><div class="cardHead"><h3>Mes demandes à la direction</h3></div>
      <DataTable :rows="reqs" :columns="cols" row-key="id" :per="10" :filters="false" empty-icon="mail" empty-text="Aucune demande.">
        <template #cell-body="{ row }"><span style="white-space:pre-line">{{ row.body }}</span></template>
        <template #cell-reply="{ row }"><template v-if="row.reply"><span style="white-space:pre-line" :style="{ fontWeight: row.seenAt ? 400 : 700 }">{{ row.reply }}</span><small style="display:block;color:var(--muted)">{{ row.repliedBy }} · {{ at(row.repliedAt) }}</small></template><span v-else style="color:var(--muted)">-</span></template>
        <template #cell-statusLabel="{ row }"><span class="pill" :class="{ warn: row.status === 'OPEN', ok: row.status === 'DONE', bad: row.status === 'REFUSED' }">{{ row.statusLabel }}</span><span v-if="row.reply && !row.seenAt" class="pill info" style="margin-left:4px">nouvelle réponse</span></template>
      </DataTable>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import AppIcon from '../AppIcon.vue';
import DataTable from '../DataTable.vue';
import { java } from '../../api.js';
import { useUi } from '../../stores/ui.js';
import { useSession } from '../../stores/session.js';
import { money } from '../../utils/format.js';

const props = defineProps({ mode: { type: String, default: 'desk' } });
const emit = defineEmits(['unread']);
const ui = useUi();
const session = useSession();
const PAY = ['Virement', 'Wave', 'Orange Money', 'Espèces', 'Chèque'];
const ST = { OPEN: 'En attente', DONE: 'Traitée', REFUSED: 'Refusée' };
const p = ref(null);
const notes = ref([]);
const reqs = ref([]);
const busy = ref(false);
const c = reactive({ phone: '', email: '', address: '', emergencyContact: '', paymentMethod: 'Virement', paymentAccount: '' });
const msg = reactive({ type: 'Question', body: '' });
const fd = (v) => (v ? String(v).split('-').reverse().join('/') : '');
const at = (v) => (v ? new Date(v).toLocaleString('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '');
const cols = [
  { key: 'createdAt', label: 'Date', format: (v) => at(v) }, { key: 'type', label: 'Objet' }, { key: 'body', label: 'Message' },
  { key: 'reply', label: 'Réponse' }, { key: 'statusLabel', label: 'État' }
];
function seniority(d) {
  if (!d) return '';
  const a = new Date(d), n = new Date();
  let mo = (n.getFullYear() - a.getFullYear()) * 12 + n.getMonth() - a.getMonth();
  if (n.getDate() < a.getDate()) mo--;
  if (mo < 0) return '';
  const y = Math.floor(mo / 12), r = mo % 12;
  return [y ? y + ' an' + (y > 1 ? 's' : '') : '', r ? r + ' mois' : ''].filter(Boolean).join(' et ') || 'moins d\'un mois';
}
const proRows = computed(() => {
  const e = (p.value && p.value.employee) || {};
  return [['Matricule', e.matricule], ['Poste', e.position], ['Service', e.department], ['Qualification', e.qualification],
    ['Contrat', (e.contract_type || '') + (e.contract_end ? ' jusqu\'au ' + fd(e.contract_end) : '')], ['Date d\'embauche', fd(e.hire_date)],
    ['Ancienneté', seniority(e.hire_date)], ['Fin de période d\'essai', fd(e.trial_end)], ['Heures par semaine', e.work_hours_week ? Number(e.work_hours_week) + ' h' : ''],
    ['Salaire de base', e.base_salary ? money(e.base_salary, session.settings) : ''], ['N° IPRES', e.ipres_no], ['N° CSS', e.css_no]].filter((r) => r[1]);
});
async function load() {
  try {
    p.value = await java.get('/me/desk/profile');
    const e = p.value.employee || {};
    Object.assign(c, { phone: e.phone || '', email: e.email || '', address: e.address || '', emergencyContact: e.emergency_contact || '', paymentMethod: e.payment_method || 'Virement', paymentAccount: e.payment_account || '' });
    if (p.value.requestTypes && p.value.requestTypes.length) msg.type = p.value.requestTypes[0];
    if (props.mode !== 'profile') await loadDesk();
  } catch (e) { ui.error(e); p.value = { linked: false, requestTypes: ['Question'] }; }
}
async function loadDesk() {
  const [n, r] = await Promise.all([java.get('/me/desk/notes').catch(() => []), java.get('/me/desk/requests').catch(() => [])]);
  notes.value = n;
  reqs.value = r.map((x) => ({ ...x, statusLabel: ST[x.status] || x.status }));
  const unseen = r.filter((x) => x.reply && !x.seenAt);
  emit('unread', unseen.length);
  // les réponses affichées sont considérées comme lues (la mise en gras reste jusqu'au prochain chargement)
  unseen.forEach((x) => java.put('/me/desk/requests/' + x.id + '/seen').catch(() => {}));
}
async function saveContact() {
  busy.value = true;
  try {
    const r = await java.put('/me/desk/contact', { ...c, paymentAccount: c.paymentMethod === 'Espèces' ? '' : c.paymentAccount });
    p.value = { ...p.value, ...r };
    ui.toast('Coordonnées enregistrées.');
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
async function send() {
  busy.value = true;
  try {
    await java.post('/me/desk/requests', { type: msg.type, body: msg.body.trim() });
    msg.body = '';
    ui.toast('Demande envoyée à la direction.');
    await loadDesk();
  } catch (e) { ui.error(e); } finally { busy.value = false; }
}
onMounted(load);
</script>

<style scoped>
.meDeskGrid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 14px; align-items: start; }
.kvRow { display: flex; justify-content: space-between; gap: 10px; padding: 6px 0; border-bottom: 1px dashed var(--line); font-size: 13.5px; }
.kvRow span { color: var(--muted); }
.kvRow b { text-align: right; }
</style>
