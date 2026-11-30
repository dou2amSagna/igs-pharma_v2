<template>
  <AppModal title="Client de la vente" icon="users" @close="$emit('close')">
    <div class="field">
      <label>Client</label>
      <ComboBox v-model="name" :options="options" :free="false" placeholder="Rechercher un client..." @pick="pick" />
    </div>
    <div class="fHint">Choisissez un client existant ou créez-en un. Laissez « Client de passage » pour une vente au comptoir.</div>
    <div style="display:flex;gap:8px;margin-top:14px">
      <button class="btn secondary sm" @click="walkIn"><AppIcon name="user" :size="14" />Client de passage</button>
      <button v-if="session.canWrite('customers')" class="btn secondary sm" @click="showNew = true"><AppIcon name="plus" :size="14" />Nouveau client</button>
    </div>
    <div v-if="showNew" style="margin-top:14px;border-top:1px dashed var(--line2);padding-top:14px">
      <div class="fGrid">
        <div class="field"><label>Nom *</label><input v-model="nc.CustomerName" type="text"></div>
        <div class="field"><label>Téléphone</label><input v-model="nc.Mobile" type="text" placeholder="+221 ..."></div>
        <div class="field"><label>WhatsApp</label><input v-model="nc.WhatsApp" type="text" placeholder="Idem téléphone"></div>
        <div class="field"><label>E-mail</label><input v-model="nc.Email" type="email"></div>
        <div class="field"><label>Date de naissance</label><input v-model="nc.DateOfBirth" type="date"></div>
        <div class="field"><label>IPM / assurance</label><select v-model="nc.InsurerID"><option value="">Aucune</option><option v-for="i in pos.insurers" :key="i.InsurerID" :value="i.InsurerID">{{ i.Name }}</option></select></div>
        <div v-if="nc.InsurerID" class="field"><label>Matricule / n° d'adhérent</label><input v-model="nc.MemberNo" type="text"></div>
        <div class="field"><button class="btn primary" style="margin-top:21px" @click="saveNew"><AppIcon name="check" :size="15" />Enregistrer</button></div>
      </div>
    </div>
    <template #footer><button class="btn primary" @click="$emit('close')">Terminé</button></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed } from 'vue';
import AppModal from '../AppModal.vue';
import AppIcon from '../AppIcon.vue';
import ComboBox from '../ComboBox.vue';
import { usePos } from '../../stores/pos.js';
import { useSession } from '../../stores/session.js';
import { useUi } from '../../stores/ui.js';
import { api } from '../../api.js';

const emit = defineEmits(['close']);
const pos = usePos();
const session = useSession();
const ui = useUi();
const name = ref(pos.customerName);
const showNew = ref(false);
const nc = reactive({ CustomerName: '', Mobile: '', WhatsApp: '', Email: '', DateOfBirth: '', InsurerID: '', MemberNo: '' });
const options = computed(() => pos.customers.map((c) => ({ label: c.CustomerName + (c.Mobile ? ' | ' + c.Mobile : '') + (c.InsurerName ? ' | ' + c.InsurerName : ''), row: c })));

// client affilié : son IPM / assurance, son taux et son matricule sont repris dans le panier
function pick(o) {
  pos.pickCustomer(o.row);
  if (o.row.InsurerID) ui.toast(`Tiers payant ${o.row.InsurerName} appliqué (${pos.coverageRate} %).`);
}
function walkIn() { pos.pickCustomer(null); name.value = 'Client de passage'; }
async function saveNew() {
  if (!nc.CustomerName.trim()) { ui.toast('Le nom du client est obligatoire.', true); return; }
  await ui.run('Enregistrement du client...', async () => {
    const rec = { ...nc, WhatsApp: nc.WhatsApp || nc.Mobile, LoyaltyPoints: 0, Status: 'Active' };
    const r = await api.post('/modules/customers', rec);
    const ins = pos.insurers.find((i) => i.InsurerID === rec.InsurerID);
    const row = { CustomerID: r.id, CustomerName: rec.CustomerName.trim(), Mobile: rec.Mobile, InsurerID: rec.InsurerID, InsurerName: ins ? ins.Name : '', MemberNo: rec.MemberNo, Coverage: null };
    pos.customers.push(row);
    pos.pickCustomer(row);
    ui.toast('Client enregistré.');
    emit('close');
  });
}
</script>
