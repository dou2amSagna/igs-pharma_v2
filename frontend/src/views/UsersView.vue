<template>
  <PageHead :compact="embedded" title="Utilisateurs" sub="Comptes de l'équipe, rôles et mots de passe.">
    <button class="btn primary" @click="edit = { Role: 'Cashier', Status: 'Active' }"><AppIcon name="plus" :size="15" />Nouvel utilisateur</button>
  </PageHead>
  <div v-if="!rows" class="skel" style="height:380px"></div>
  <DataTable v-else :rows="rows" :columns="cols" export-name="Utilisateurs" empty-icon="shield">
    <template #cell-Name="{ row }">
      <div style="display:flex;align-items:center;gap:8px"><span class="avatar" style="background:var(--soft);color:var(--price)">
        <img v-if="row.AvatarURL" :src="assetUrl(row.AvatarURL)" alt=""><template v-else>{{ String(row.Name || 'U').charAt(0).toUpperCase() }}</template></span><b>{{ row.Name }}</b></div>
    </template>
    <template #cell-Role="{ row }"><span class="pill lime">{{ row.Profile === 'pharmacist_cashier' ? 'Pharmacien qui encaisse aussi' : roleLabel(row.Role) }}</span><span v-if="row.OpenShift" class="pill" style="margin-left:4px" title="Caisse ouverte">caisse ouverte</span></template>
    <template #cell-Status="{ value }"><StatusPill :status="value" /></template>
    <template #actions="{ row }">
      <button class="rowBtn" title="Modifier" @click="edit = { ...row, Password: '' }"><AppIcon name="edit" :size="14" /></button>
      <button class="rowBtn" title="Réinitialiser le mot de passe" @click="resetPw(row)"><AppIcon name="lock" :size="14" /></button>
      <button v-if="row.UserID !== session.user.id" class="rowBtn del" :title="row.Status === 'Active' ? 'Désactiver' : 'Réactiver'" @click="toggle(row)"><AppIcon :name="row.Status === 'Active' ? 'x' : 'check'" :size="14" /></button>
    </template>
  </DataTable>

  <AppModal v-if="edit" :title="(edit.UserID ? 'Modifier' : 'Nouvel') + ' utilisateur'" icon="shield" @close="edit = null">
    <div class="fGrid">
      <div class="field"><label>Nom complet *</label><input v-model="edit.Name" type="text"></div>
      <div class="field"><label>Identifiant *</label><input v-model="edit.Username" type="text" autocomplete="off"></div>
      <div class="field"><label>E-mail</label><input v-model="edit.Email" type="email"></div>
      <div class="field"><label>Rôle *</label><select v-model="edit.Role"><option v-for="r in roles" :key="r" :value="r">{{ roleLabel(r) }}</option></select></div>
      <div v-if="edit.Role === 'Accountant'" class="field"><label>Voit la paie</label><select v-model="edit.SeesPayroll"><option value="NO">Non</option><option value="YES">Oui : bulletins et déclarations, en lecture seule</option></select><div class="fHint">C'est montrer au comptable les salaires de tout le personnel.</div></div>
      <div v-if="edit.Role === 'Pharmacist'" class="field"><label class="chk" style="font-weight:700"><input type="checkbox" :checked="edit.CanCash === 'YES'" :disabled="edit.OpenShift && edit.CanCash === 'YES'" @change="edit.CanCash = $event.target.checked ? 'YES' : 'NO'"> Peut aussi encaisser</label>
        <small class="fHint">Droits du pharmacien + ceux du caissier (ouvrir et clôturer sa caisse, encaisser, imprimer les reçus), rien de ce qui est réservé au propriétaire. Sa clôture reste à l'aveugle. {{ edit.OpenShift && edit.CanCash === 'YES' ? 'Caisse ouverte : clôturez-la avant de retirer l\'option.' : '' }}</small></div>
      <div v-if="edit.Role === 'Pharmacist'" class="field"><label>Gère le personnel</label><select v-model="edit.ManagesStaff"><option value="NO">Non</option><option value="YES">Oui : fiches, planning, présences, congés (jamais les salaires)</option></select><div class="fHint">La personne doit se reconnecter.</div></div>
      <div class="field"><label>{{ edit.UserID ? 'Nouveau mot de passe (vide = inchangé)' : 'Mot de passe *' }}</label><input v-model="edit.Password" type="password" autocomplete="new-password" placeholder="6 caractères minimum"></div>
      <div class="field"><label>URL de l'avatar</label><input v-model="edit.AvatarURL" type="text" placeholder="https://..."></div>
      <div class="field"><label>Statut</label><select v-model="edit.Status"><option value="Active">Actif</option><option value="Inactive">Inactif</option></select></div>
    </div>
    <p class="fHint">Administrateur : tout | Responsable : opérations, stock, rapports, annulations | Caissier : vente et sa session |
      Pharmacien : vente, dispensation, consultation du stock | Gestionnaire stock : produits, achats, inventaire | Lecteur : consultation.</p>
    <template #footer><button class="btn primary" @click="save"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import DataTable from '../components/DataTable.vue';
import StatusPill from '../components/StatusPill.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { roleLabel, assetUrl, fmtDate } from '../utils/format.js';

const session = useSession();
// embedded : affiché dans l'onglet « Équipe et droits » d'Administration (en-tête réduit aux boutons)
defineProps({ embedded: Boolean });
const ui = useUi();
const rows = ref(null);
const roles = ref(['Admin', 'Manager', 'Cashier', 'Pharmacist', 'Inventory User', 'Viewer']);
const edit = ref(null);
const cols = [
  { key: 'UserID', label: 'ID' }, { key: 'Name', label: 'Nom' }, { key: 'Username', label: 'Identifiant' }, { key: 'Email', label: 'E-mail' },
  { key: 'Role', label: 'Rôle' }, { key: 'LastLogin', label: 'Dernière connexion', format: fmtDate }, { key: 'Status', label: 'Statut' }
];
async function load() { const r = await ui.run('Chargement...', () => api.get('/users')); if (r) { rows.value = r.rows; roles.value = r.roles; } }
async function save() {
  const u = edit.value;
  if (!String(u.Name || '').trim() || !String(u.Username || '').trim()) { ui.toast('Le nom et l\'identifiant sont obligatoires.', true); return; }
  if (!u.UserID && String(u.Password || '').length < 6) { ui.toast('Le mot de passe doit contenir au moins 6 caractères.', true); return; }
  const ok = await ui.run('Enregistrement...', () => api.post('/users', u));
  if (ok) { ui.toast('Utilisateur enregistré.'); edit.value = null; load(); }
}
async function resetPw(u) {
  const pw = await ui.prompt('Réinitialiser le mot de passe', 'Nouveau mot de passe pour ' + u.Username + ' (6 caractères min.)', '', { type: 'password', required: true });
  if (!pw) return;
  const ok = await ui.run('Réinitialisation...', () => api.post('/users/' + encodeURIComponent(u.UserID) + '/password', { password: pw }));
  if (ok) ui.toast('Mot de passe réinitialisé.');
}
async function toggle(u) {
  const r = await ui.run('Mise à jour...', () => api.post('/users/' + encodeURIComponent(u.UserID) + '/toggle'));
  if (r) { ui.toast(r.status === 'Active' ? 'Utilisateur réactivé.' : 'Utilisateur désactivé.'); load(); }
}
onMounted(load);
</script>
