<template>
  <div class="cxPage">
    <div class="cxTop"><h1>Finances de {{ brand }}</h1></div>
    <p class="cxSub">Les comptes de l'éditeur : les abonnements encaissés auprès des pharmacies, ce qu'elles doivent encore, nos dépenses et le résultat. Les chiffres de ventes des pharmacies n'y figurent jamais.</p>
    <div class="cxTabs"><button v-for="t in TABS" :key="t.k" :class="{ on: tab === t.k }" @click="tab = t.k; load()">{{ t.l }}</button></div>

    <template v-if="tab === 'overview' && ov">
      <div class="cxKpis">
        <div class="cxKpi"><small>Encaissé en {{ monthLong(ov.current.month) }}</small><b>{{ money(ov.current.encaisse) }}</b><span>Abonnements payés par les pharmacies</span></div>
        <div class="cxKpi"><small>Dépenses du mois</small><b>{{ money(ov.current.depenses) }}</b><span>Charges récurrentes comprises</span></div>
        <div class="cxKpi" :class="{ bad: ov.current.resultat < 0 }"><small>Résultat du mois</small><b>{{ money(ov.current.resultat) }}</b><span>Encaissé moins dépenses</span></div>
        <div class="cxKpi"><small>Revenu mensuel récurrent</small><b>{{ money(ov.mrr) }}</b><span>{{ ov.paying }} pharmacie(s) payante(s), {{ ov.trial }} en essai</span></div>
      </div>
      <div class="cxCard"><div class="cxCardHead"><h2>Année {{ ov.year }}</h2><div class="yrs"><button v-for="y in ov.years" :key="y" :class="{ on: y === ov.year }" @click="year = y; load()">{{ y }}</button></div></div>
        <div class="cxKpis">
          <div class="cxKpi"><small>Encaissé</small><b>{{ money(ov.yearTotals.encaisse) }}</b></div>
          <div class="cxKpi"><small>Dépenses</small><b>{{ money(ov.yearTotals.depenses) }}</b></div>
          <div class="cxKpi"><small>Résultat</small><b>{{ money(ov.yearTotals.resultat) }}</b></div>
        </div>
        <p v-if="!ov.yearTotals.encaisse && !ov.yearTotals.depenses" class="cxEmpty">Aucun encaissement ni aucune dépense en {{ ov.year }}.</p>
        <table class="cxTable"><thead><tr><th>Mois</th><th class="r">Encaissé</th><th class="r">Dépenses</th><th class="r">Résultat</th><th class="r">Coût IA estimé</th></tr></thead>
          <tbody><tr v-for="m in ov.months" :key="m.month"><td>{{ monthLong(m.month) }}</td><td class="r">{{ money(m.encaisse) }}</td><td class="r">{{ money(m.depenses) }}</td><td class="r"><b :style="{ color: m.resultat < 0 ? '#b4232a' : '' }">{{ money(m.resultat) }}</b></td><td class="r">{{ m.aiCost === null ? '—' : money(m.aiCost) }}</td></tr></tbody></table>
      </div>
    </template>

    <div v-if="tab === 'payments'" class="cxCard"><div class="cxCardHead"><h2>Encaissements</h2><button class="cxBtn" @click="exportPay"><AppIcon name="download" :size="13" />Exporter CSV</button></div>
      <p class="cxSub">Un paiement s'enregistre depuis la fiche de la pharmacie (onglet Abonnement) : il prolonge la date « payé jusqu'au » et crée la facture.</p>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Facture</th><th>Pharmacie</th><th class="r">Montant</th><th>Durée</th><th>Moyen</th><th>Payé jusqu'au</th><th></th></tr></thead>
        <tbody><tr v-for="p in pays" :key="p.PayID"><td>{{ fdate(p.PaidAt) }}</td><td class="cxMono">{{ p.InvoiceNo }}</td><td>{{ p.Name }}</td><td class="r"><b>{{ money(p.Amount) }}</b></td><td>{{ p.Months }} mois</td><td>{{ p.Method }}<small v-if="p.Ref">{{ p.Ref }}</small></td><td>{{ fdate(p.NewExpiry) }}</td>
          <td><div class="cxRowBtns"><button class="cxLink" @click="invoice(p)">Facture</button><button class="cxLink bad" @click="delPay(p)">Annuler</button></div></td></tr>
          <tr v-if="!pays.length"><td colspan="8" class="cxEmpty">Aucun encaissement.</td></tr></tbody></table></div>
    </div>

    <div v-if="tab === 'due'" class="cxCard"><h2>Échéances</h2>
      <p class="cxSub">Les pharmacies dont l'abonnement est suivi, de la plus en retard à la plus lointaine. « Coupure » : date de suspension automatique (si elle est activée).</p>
      <div class="cxScroll"><table class="cxTable"><thead><tr><th>Pharmacie</th><th>Formule</th><th class="r">Prix mensuel</th><th>Payé jusqu'au</th><th>État</th><th>Coupure</th></tr></thead>
        <tbody><tr v-for="t in due" :key="t.Code"><td><b>{{ t.Name }}</b> <span v-if="t.IsDemo === 'YES'" class="cxPill demo">Démo</span></td><td>{{ t.Plan }}</td><td class="r">{{ money(t.MonthlyFee) }}</td><td>{{ fdate(t.ExpiresAt) }}</td>
          <td><span class="cxPill" :class="{ ok: 'ok', soon: 'warn', late: 'bad' }[t.Sub.key]">{{ t.Sub.label }}{{ t.Sub.left < 0 ? ' de ' + -t.Sub.left + ' j' : t.Sub.key === 'soon' ? ' (' + t.Sub.left + ' j)' : '' }}</span></td><td>{{ t.CutAt ? fdate(t.CutAt) : '—' }}</td></tr>
          <tr v-if="!due.length"><td colspan="6" class="cxEmpty">Aucun abonnement suivi.</td></tr></tbody></table></div>
    </div>

    <div v-if="tab === 'expenses'" class="cxCard"><div class="cxCardHead"><h2>Dépenses</h2><button class="cxBtn primary" @click="ex = { Date: today, Label: '', Category: 'Serveur', Amount: '', Recurring: 'NO' }"><AppIcon name="plus" :size="13" />Ajouter une dépense</button></div>
      <div v-if="ex" class="cxForm" style="margin-bottom:12px">
        <div class="field"><label>Date</label><input v-model="ex.Date" type="date"></div><div class="field"><label>Libellé</label><input v-model="ex.Label" placeholder="ex. hébergement du serveur"></div>
        <div class="field"><label>Catégorie</label><input v-model="ex.Category" list="excat"><datalist id="excat"><option>Serveur</option><option>IA</option><option>Salaires</option><option>Marketing</option><option>Déplacements</option><option>Autre</option></datalist></div>
        <div class="field"><label>Montant (FCFA)</label><input v-model.number="ex.Amount" type="number" min="0"></div>
        <label class="cxChk"><input type="checkbox" :checked="ex.Recurring === 'YES'" @change="ex.Recurring = $event.target.checked ? 'YES' : 'NO'"> Chaque mois (charge récurrente)</label>
        <div v-if="ex.Recurring === 'YES'" class="field"><label>Jusqu'au (facultatif)</label><input v-model="ex.EndDate" type="date"></div>
        <div class="full"><button class="cxBtn primary" @click="saveEx">Enregistrer</button> <button class="cxBtn" @click="ex = null">Annuler</button></div>
      </div>
      <table class="cxTable"><thead><tr><th>Date</th><th>Libellé</th><th>Catégorie</th><th class="r">Montant</th><th></th></tr></thead>
        <tbody><tr v-for="e in exps" :key="e.ExpID"><td>{{ fdate(e.Date) }}</td><td>{{ e.Label }} <span v-if="e.Recurring === 'YES'" class="cxPill info">chaque mois{{ e.EndDate ? ' jusqu\'au ' + fdate(e.EndDate) : '' }}</span></td><td>{{ e.Category }}</td><td class="r">{{ money(e.Amount) }}</td>
          <td><div class="cxRowBtns"><button class="cxLink" @click="ex = { ...e }">Modifier</button><button class="cxLink bad" @click="delEx(e)">Supprimer</button></div></td></tr>
          <tr v-if="!exps.length"><td colspan="5" class="cxEmpty">Aucune dépense.</td></tr></tbody></table>
    </div>

    <template v-if="tab === 'ai' && ai">
      <div class="cxCard"><div class="cxCardHead"><h2>Prix par modèle</h2><button class="cxBtn" @click="model = { Model: '', Provider: 'openai', PriceIn: '', PriceOut: '' }"><AppIcon name="plus" :size="13" />Ajouter un modèle</button></div>
        <p class="cxSub">En dollars par million de jetons, comme sur la page des tarifs du fournisseur. Chaque appel est chiffré le jour où il est fait, avec le taux du dollar des Réglages : changer un prix ne modifie pas les mois passés.</p>
        <div v-if="!ai.usdRate" class="cxAlert warn">Renseignez le taux du dollar dans Réglages : sans lui, les prix par modèle ne sont pas utilisés.</div>
        <div v-if="ai.unpriced.length" class="cxAlert warn" style="flex-wrap:wrap"><b>Modèles utilisés sans prix</b> : leurs appels ne sont pas chiffrés (ou le sont aux prix de secours).
          <button v-for="u in ai.unpriced" :key="u.Model" class="cxBtn sm" @click="model = { Model: u.Model, Provider: u.Provider, PriceIn: '', PriceOut: '' }">+ {{ u.Model }}</button></div>
        <div v-if="model" class="cxForm" style="margin-bottom:12px">
          <div class="field"><label>Modèle</label><input v-model="model.Model" placeholder="ex. deepseek-chat"></div>
          <div class="field"><label>Fournisseur</label><select v-model="model.Provider"><option value="anthropic">Anthropic</option><option value="openai">Compatible OpenAI</option></select></div>
          <div class="field"><label>Entrée ($ / million de jetons)</label><input v-model="model.PriceIn" type="number" min="0" step="0.01"></div>
          <div class="field"><label>Sortie ($ / million de jetons)</label><input v-model="model.PriceOut" type="number" min="0" step="0.01"></div>
          <div class="full"><button class="cxBtn primary" @click="saveModel">Enregistrer</button> <button class="cxBtn" @click="model = null">Annuler</button></div>
        </div>
        <p v-if="!ai.models.length" class="cxEmpty">Aucun prix pour l'instant : ajoutez les modèles de vos fournisseurs.</p>
        <table v-else class="cxTable"><thead><tr><th>Modèle</th><th>Fournisseur</th><th class="r">Entrée</th><th class="r">Sortie</th><th></th></tr></thead>
          <tbody><tr v-for="m in ai.models" :key="m.Model"><td class="cxMono">{{ m.Model }}</td><td>{{ m.Provider === 'anthropic' ? 'Anthropic' : 'Compatible OpenAI' }}</td><td class="r">{{ m.PriceIn }} $</td><td class="r">{{ m.PriceOut }} $</td>
            <td><div class="cxRowBtns"><button class="cxLink" @click="model = { ...m }">Modifier</button><button class="cxLink bad" @click="delModel(m)">Retirer</button></div></td></tr></tbody></table>
      </div>
      <div class="cxCard"><div class="cxCardHead"><h2>Estimation et factures</h2><button class="cxBtn" @click="inv = { Month: new Date().toISOString().slice(0, 7), Amount: '', Note: '' }"><AppIcon name="plus" :size="13" />Saisir une facture</button></div>
        <p class="cxSub">L'estimation additionne le coût des appels des pharmacies (assistant, suggestions de commande, lecture des factures). Saisissez ce que le fournisseur a réellement facturé pour le mois, converti en FCFA : un écart important signale un prix à corriger ou des appels hors des pharmacies.</p>
        <div v-if="inv" class="cxForm" style="margin-bottom:12px">
          <div class="field"><label>Mois</label><input v-model="inv.Month" type="month"></div><div class="field"><label>Montant facturé (FCFA)</label><input v-model.number="inv.Amount" type="number" min="0"></div>
          <div class="field full"><label>Note</label><input v-model="inv.Note"></div>
          <div class="full"><button class="cxBtn primary" @click="saveInv">Enregistrer</button> <button class="cxBtn" @click="inv = null">Annuler</button></div>
        </div>
        <table class="cxTable"><thead><tr><th>Mois</th><th class="r">Estimé</th><th class="r">Facturé</th><th class="r">Écart</th><th class="r">Jetons sans prix</th></tr></thead>
          <tbody><tr v-for="m in ai.months" :key="m.month"><td>{{ monthLong(m.month) }}</td><td class="r">{{ m.estimate === null ? '—' : money(m.estimate) }}</td><td class="r">{{ m.invoice === null ? '—' : money(m.invoice) }}</td>
            <td class="r"><span v-if="m.gap !== null" :style="{ color: Math.abs(m.gap) > Math.max(5000, (m.invoice || 0) * 0.2) ? '#b4232a' : '' }">{{ money(m.gap) }}</span><span v-else>—</span></td>
            <td class="r"><span v-if="m.noPriceTokens" class="cxPill warn">{{ num(m.noPriceTokens) }}</span><span v-else>—</span></td></tr></tbody></table>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import { useUi } from '../../stores/ui.js';
import { capi, consoleToken } from '../../utils/consoleApi.js';
import { API_ORIGIN } from '../../utils/format.js';
import { money, num, fdate, monthLong, csv } from './fmt.js';

const ui = useUi();
const TABS = [{ k: 'overview', l: 'Vue d\'ensemble' }, { k: 'payments', l: 'Encaissements' }, { k: 'due', l: 'Échéances' }, { k: 'expenses', l: 'Dépenses' }, { k: 'ai', l: 'Coût de l\'IA' }];
const tab = ref('overview'), year = ref(''), brand = ref('IGS Pharma');
const ov = ref(null), pays = ref([]), due = ref([]), exps = ref([]), ex = ref(null), ai = ref(null), model = ref(null), inv = ref(null);
const today = new Date().toISOString().slice(0, 10);
async function load() {
  try {
    if (tab.value === 'overview') ov.value = await capi.get('/finances', { year: year.value });
    if (tab.value === 'payments') pays.value = (await capi.get('/finances/payments')).rows;
    if (tab.value === 'due') due.value = (await capi.get('/finances/due')).rows;
    if (tab.value === 'expenses') exps.value = (await capi.get('/finances/expenses')).rows;
    if (tab.value === 'ai') ai.value = await capi.get('/finances/ai');
  } catch (e) { ui.error(e); }
}
async function invoice(p) {
  const res = await fetch(API_ORIGIN + '/api/console/finances/payments/' + p.PayID + '/invoice', { headers: { Authorization: 'Bearer ' + consoleToken.get() } });
  if (!res.ok) return ui.toast('Facture introuvable.', true);
  const w = window.open('', '_blank'); if (!w) return ui.toast('Autorisez les fenêtres pour ce site.', true);
  w.document.write(await res.text()); w.document.close();
}
async function delPay(p) { if (await ui.confirm('Annuler le paiement', `Annuler ${p.InvoiceNo} (${money(p.Amount)}) ? La date « payé jusqu'au » de ${p.Name} revient en arrière.`, 'Annuler le paiement', true)) { if (await ui.run('…', async () => { await capi.del('/finances/payments/' + p.PayID); return true; })) load(); } }
function exportPay() { csv('encaissements', ['Date', 'Facture', 'Pharmacie', 'Montant', 'Mois', 'Moyen', 'Référence', 'Payé jusqu\'au'], pays.value.map((p) => [p.PaidAt, p.InvoiceNo, p.Name, p.Amount, p.Months, p.Method, p.Ref, p.NewExpiry])); }
async function saveEx() { if (await ui.run('…', () => capi.post('/finances/expenses', ex.value))) { ex.value = null; load(); } }
async function delEx(e) { if (await ui.confirm('Supprimer', `Supprimer « ${e.Label} » ?`, 'Supprimer', true)) { await ui.run('…', () => capi.del('/finances/expenses/' + e.ExpID)); load(); } }
async function saveModel() { if (await ui.run('…', () => capi.post('/finances/ai/models', model.value))) { model.value = null; load(); } }
async function delModel(m) { if (await ui.confirm('Retirer', `Retirer le prix de ${m.Model} ? Les mois passés gardent leur coût.`, 'Retirer', true)) { await ui.run('…', () => capi.del('/finances/ai/models/' + encodeURIComponent(m.Model))); load(); } }
async function saveInv() { if (await ui.run('…', () => capi.post('/finances/ai/invoices', inv.value))) { inv.value = null; load(); } }
onMounted(async () => { load(); try { brand.value = (await capi.get('/me')).brand; } catch (e) { /* facultatif */ } });
</script>

<style scoped>
.yrs { display: flex; gap: 4px; } .yrs button { border: 1px solid #dfe7e9; background: #fff; border-radius: 7px; padding: 4px 10px; font-weight: 700; font-size: 12px; cursor: pointer; } .yrs button.on { background: var(--cx-teal); color: #fff; border-color: var(--cx-teal); }
</style>
