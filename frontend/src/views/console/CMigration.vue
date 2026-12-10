<template>
  <div v-if="!info" class="skel" style="height:300px"></div>
  <template v-else>
    <!-- ============ plan de migration ============ -->
    <div class="cxCard">
      <div class="cxCardHead"><h2>Migration depuis l'ancien logiciel</h2><span class="cxPill" :class="{ Terminée: 'ok', 'En cours': 'info', Demandée: 'warn' }[plan.Status] || ''">{{ plan.Status }}</span>
        <button class="cxBtn sm" @click="report"><AppIcon name="print" :size="13" />Rapport de migration</button></div>
      <p class="cxSub">Dans l'ordre des numéros : le catalogue, le stock de départ (le jour de la bascule), l'historique des ventes, puis les fournisseurs et leurs factures impayées, les organismes, les prescripteurs, les clients avec leurs dettes et avoirs, et l'ordonnancier. Chaque import est vérifié avant d'être appliqué et peut être annulé tant que rien de plus récent n'en dépend.</p>
      <div v-if="!info.support.allowed" class="cxAlert warn"><AppIcon name="lock" :size="14" />Pas d'accès support : vous pouvez préparer et vérifier les fichiers, mais l'import demande l'autorisation du propriétaire (Paramètres → Accès du support, ou case cochée dans sa demande de migration).</div>
      <div v-if="plan.RequestedAt" class="cxAlert"><AppIcon name="mail" :size="14" /><span>Demande de la pharmacie le {{ fd(plan.RequestedAt) }} par {{ plan.RequestedBy }}{{ plan.TicketID ? ' (demande ' + plan.TicketID + ' dans Support)' : '' }}.{{ plan.RequestNotes ? ' « ' + plan.RequestNotes + ' »' : '' }}</span></div>
      <div class="cxForm">
        <div class="field"><label>Ancien logiciel</label><input v-model="pf.OldSoftware" list="oldsw" placeholder="nom du logiciel utilisé avant"><datalist id="oldsw"><option v-for="p in profileNames" :key="p">{{ p }}</option></datalist></div>
        <div class="field"><label>Date de bascule (comptage du stock)</label><input v-model="pf.Cutover" type="date"></div>
        <div class="field"><label>Personne à contacter</label><input v-model="pf.Contact"></div>
        <div class="field"><label>Téléphone</label><input v-model="pf.Phone"></div>
        <div class="field"><label>Statut</label><select v-model="pf.Status"><option>Non commencée</option><option>Demandée</option><option>En cours</option><option>Terminée</option></select></div>
        <div class="field full"><label>Notes internes</label><textarea v-model="pf.Notes" rows="2" placeholder="particularités de l'ancien logiciel, exports à redemander…"></textarea></div>
      </div>
      <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" @click="savePlan()">Enregistrer</button>
        <button class="cxBtn" :disabled="plan.Status === 'Terminée' || !info.support.allowed" @click="finish">Marquer la migration terminée</button></div>
    </div>

    <!-- ============ étapes ============ -->
    <div class="cxCard"><div class="cxCardHead"><h2>Étapes</h2><span class="cxSub" style="margin:0">{{ doneCount }} / 10 traitées</span></div>
      <div class="prog"><i :style="{ width: doneCount * 10 + '%' }"></i></div>
      <div class="tiles">
        <div v-for="s in info.steps" :key="s.key" class="tile" :class="{ on: step === s.key, done: stepState(s.key) === 'done', skip: stepState(s.key) === 'skip' }" @click="pick(s.key)">
          <div class="tn">{{ s.n }}</div>
          <div class="tb"><b>{{ s.label }}</b>
            <small v-if="stepState(s.key) === 'done'">{{ lastBatch(s.key).Inserted }} créée(s) · {{ num(info.counts[s.key]) }} dans le logiciel</small>
            <small v-else-if="stepState(s.key) === 'skip'">Sans objet</small>
            <small v-else-if="filesFor(s.key).length">{{ filesFor(s.key).length }} fichier(s) reçu(s)</small>
            <small v-else>À faire</small></div>
          <label class="cxChk sk" @click.stop><input type="checkbox" :checked="pf.Skipped.includes(s.key)" :disabled="stepState(s.key) === 'done'" @change="toggleSkip(s.key, $event.target.checked)"> sans objet</label>
        </div>
      </div>
    </div>

    <!-- ============ fichiers envoyés par la pharmacie ============ -->
    <div class="cxCard"><div class="cxCardHead"><h2>Fichiers de la pharmacie</h2><button class="cxBtn sm" @click="upEl.click()"><AppIcon name="upload" :size="13" />Ajouter un fichier</button><input ref="upEl" type="file" accept=".xlsx,.xls,.ods,.csv,.tsv,.txt,.pdf,.zip" style="display:none" @change="uploadFile"></div>
      <p class="cxSub">Envoyés par le propriétaire depuis son logiciel (Aide et support → Migration des données) ou ajoutés ici. Gardés sur le serveur hors du dossier public : ils contiennent des données de patients.</p>
      <p v-if="!info.files.length" class="cxEmpty">Aucun fichier reçu.</p>
      <div v-else class="cxScroll"><table class="cxTable"><thead><tr><th>Fichier</th><th>Étape</th><th>Envoyé</th><th class="r">Taille</th><th>État</th><th></th></tr></thead>
        <tbody><tr v-for="f in info.files" :key="f.FileID"><td><b>{{ f.Name }}</b><small v-if="f.Note">{{ f.Note }}</small></td>
          <td><select :value="f.Step" style="width:auto" @change="setFileStep(f, $event.target.value)"><option value="">— à classer —</option><option v-for="s in info.steps" :key="s.key" :value="s.key">{{ s.n }}. {{ s.label }}</option></select></td>
          <td>{{ fd(f.At) }}<small>{{ f.UploadedBy }}</small></td><td class="r">{{ size(f.Size) }}</td><td><span class="cxPill" :class="f.UsedAt ? 'ok' : 'warn'">{{ f.UsedAt ? 'Importé le ' + fdate(f.UsedAt) : 'À traiter' }}</span></td>
          <td><div class="cxRowBtns"><button class="cxBtn sm primary" :disabled="!/\.(xlsx|xls|ods|csv|tsv|txt)$/i.test(f.Name)" @click="openFile(f)">Ouvrir dans l'assistant</button><button class="cxBtn sm" title="Télécharger" @click="dlFile(f)"><AppIcon name="download" :size="13" /></button><button class="cxBtn sm danger" title="Supprimer" @click="delFile(f)"><AppIcon name="trash" :size="13" /></button></div></td></tr></tbody></table></div>
    </div>

    <!-- ============ assistant de l'étape ============ -->
    <div class="cxCard wiz">
      <div class="cxCardHead"><h2>{{ cur.n }}. {{ cur.label }}</h2><span v-if="file" class="cxSub" style="margin:0">{{ file.name }}</span></div>
      <p class="cxSub">{{ cur.desc }}</p>
      <div class="stepper"><button v-for="(w, i) in WIZ" :key="w" :class="{ on: ws === i, ok: ws > i }" :disabled="i > maxWs" @click="ws = i">{{ i + 1 }}. {{ w }}</button></div>

      <!-- 1. fichier -->
      <div v-if="ws === 0">
        <label class="drop" :class="{ over: dragOver }" @dragover.prevent="dragOver = true" @dragleave="dragOver = false" @drop.prevent="onDrop">
          <input type="file" accept=".xlsx,.xls,.ods,.csv,.tsv,.txt" @change="onFile">
          <AppIcon name="upload" :size="20" /><b>{{ file ? file.name : 'Choisir un fichier Excel, CSV ou TSV' }}</b><small>{{ file ? rows.length + ' ligne(s) de données · cliquez pour en choisir un autre' : 'Exporté de l\'ancien logiciel (ou glissez-le ici)' }}</small>
        </label>
        <div v-if="filesFor(step).length && !file" class="fromFiles"><span class="cxSub" style="margin:0">Fichiers reçus pour cette étape :</span><button v-for="f in filesFor(step)" :key="f.FileID" class="cxBtn sm" @click="openFile(f)">{{ f.Name }}</button></div>
        <div class="tplRow"><button class="cxLink" @click="template">Télécharger un modèle de colonnes</button><span class="cxSub" style="margin:0">Colonnes utiles : {{ cur.fields.map((f) => f.label + (f.req ? ' *' : '')).join(', ') }}</span></div>
        <template v-if="tbl">
          <div class="cxForm" style="margin-top:12px">
            <div v-if="tbl.sheets.length > 1" class="field"><label>Feuille du classeur</label><select :value="tbl.sheet" @change="reread({ sheet: $event.target.value, headerRow: undefined })"><option v-for="n in tbl.sheets" :key="n">{{ n }}</option></select></div>
            <div v-if="tbl.isText" class="field"><label>Encodage du texte</label><select :value="encSel" @change="encSel = $event.target.value; reread({ encoding: encSel })"><option value="auto">Automatique ({{ tbl.encoding === 'windows-1252' ? 'Windows / Latin-1' : 'UTF-8' }})</option><option value="utf-8">UTF-8</option><option value="windows-1252">Windows / Latin-1 (vieux logiciels)</option></select><small class="fHint">Changez-le si les accents s'affichent mal (Ã©, �…).</small></div>
          </div>
          <h3 class="h3">Ligne des intitulés</h3>
          <p class="cxSub">Cliquez sur la ligne qui contient les noms des colonnes (les lignes au-dessus, souvent un titre ou une date d'export, sont ignorées).</p>
          <div class="cxScroll rawWrap"><table class="cxTable raw"><tbody>
            <tr v-for="(r, i) in tbl.raw" :key="i" :class="{ hdr: i === tbl.headerRow, above: i < tbl.headerRow }" @click="reread({ headerRow: i })"><td class="ln">{{ i + 1 }}</td><td v-for="(c, j) in r.slice(0, 10)" :key="j">{{ String(c).slice(0, 30) }}</td></tr></tbody></table></div>
          <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn primary" :disabled="!rows.length" @click="toColumns">Suivant : les colonnes</button><span class="cxSub" style="margin:0;align-self:center">{{ rows.length }} ligne(s) de données · {{ tbl.headers.length }} colonne(s)</span></div>
        </template>
      </div>

      <!-- 2. colonnes -->
      <div v-if="ws === 1">
        <div class="cxFilters">
          <select v-model="profileSel" style="min-width:240px" @change="applyProfile"><option value="">Profil de colonnes enregistré…</option><option v-for="p in profilesForStep" :key="p.ProfileID" :value="p.ProfileID">{{ p.Name }}{{ p.match ? ' (' + p.match + ' % des colonnes)' : '' }}</option></select>
          <button class="cxBtn sm" @click="autoMap">Reconnaître automatiquement</button>
          <button class="cxBtn sm" @click="aiMap"><AppIcon name="sparkle" :size="13" />Proposer avec l'IA</button>
          <button class="cxBtn sm" @click="saveProfile">Enregistrer comme profil</button>
          <button v-if="profileSel" class="cxLink bad" @click="delProfile">Supprimer le profil</button>
        </div>
        <p class="cxSub">Reliez chaque champ à une colonne du fichier. À droite, la première valeur trouvée dans la colonne choisie. Les champs marqués * sont obligatoires.</p>
        <table class="cxTable"><thead><tr><th>Champ du logiciel</th><th>Colonne du fichier</th><th>Exemple</th></tr></thead>
          <tbody><tr v-for="fl in cur.fields" :key="fl.k"><td><b>{{ fl.label }}</b>{{ fl.req ? ' *' : '' }}</td>
            <td><select v-model="map[fl.k]" :class="{ miss: fl.req && !map[fl.k] }"><option value="">— non importé —</option><option v-for="h in tbl.headers" :key="h" :value="h">{{ h }}{{ usedBy(h, fl.k) ? ' (déjà pour « ' + usedBy(h, fl.k) + ' »)' : '' }}</option></select></td>
            <td class="ex">{{ example(map[fl.k]) }}</td></tr></tbody></table>
        <p v-if="unmapped.length" class="cxSub" style="margin-top:8px">Colonnes du fichier non utilisées : {{ unmapped.join(', ') }}.</p>
        <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn" @click="ws = 0">Retour</button><button class="cxBtn primary" :disabled="missingReq.length > 0" @click="preview(true)">Suivant : vérifier</button><span v-if="missingReq.length" class="cxSub" style="margin:0;align-self:center;color:#b4232a">À relier : {{ missingReq.join(', ') }}</span></div>
      </div>

      <!-- 3. vérification -->
      <div v-if="ws === 2 && pv">
        <div v-if="cur.options.length || step === 'stock'" class="opts">
          <div v-if="step === 'stock'" class="field" style="max-width:240px"><label>Date de la bascule (comptage)</label><input v-model="cutover" type="date"></div>
          <template v-for="o in cur.options" :key="o.k">
            <label v-if="o.type === 'bool'" class="cxChk"><input v-model="opts[o.k]" type="checkbox" @change="preview()"> {{ o.label }}</label>
            <div v-else class="field" style="max-width:260px"><label>{{ o.label }}</label><input v-model="opts[o.k]" type="date" @change="preview()"></div>
          </template>
        </div>
        <div class="cxKpis">
          <div class="cxKpi"><small>Lignes lues</small><b>{{ pv.total }}</b></div>
          <div class="cxKpi"><small>Prêtes à créer</small><b style="color:#1b6b47">{{ pv.ready }}</b><span v-if="pv.extra.bills">{{ pv.extra.bills }} facture(s)</span></div>
          <div v-if="opts.update" class="cxKpi"><small>Fiches mises à jour</small><b>{{ pv.updated }}</b></div>
          <div class="cxKpi" :class="{ warn: pv.ignored }"><small>Ignorées</small><b>{{ pv.ignored }}</b></div>
          <div class="cxKpi" :class="{ bad: pv.rejected }"><small>Rejetées (à corriger)</small><b>{{ pv.rejected }}</b></div>
        </div>
        <div v-if="pv.extra.newSuppliers || pv.extra.newInsurers || pv.extra.newCustomers" class="cxAlert warn">Seront aussi créés : {{ [pv.extra.newSuppliers && pv.extra.newSuppliers + ' fournisseur(s)', pv.extra.newInsurers && pv.extra.newInsurers + ' organisme(s) (taux à vérifier)', pv.extra.newCustomers && pv.extra.newCustomers + ' client(s)'].filter(Boolean).join(', ') }}.</div>

        <template v-if="Object.keys(pv.totals).length"><h3 class="h3">Contrôle des totaux</h3>
          <p class="cxSub">Comparez avec les totaux affichés par l'ancien logiciel (état du stock, balance clients, échéancier fournisseurs). Les chiffres saisis figurent dans le rapport de migration.</p>
          <table class="cxTable ctl"><thead><tr><th>Total</th><th class="r">Fichier (lignes prêtes)</th><th>Ancien logiciel</th><th class="r">Écart</th></tr></thead>
            <tbody><tr v-for="(v, k) in pv.totals" :key="k"><td>{{ TL[k] || k }}</td><td class="r"><b>{{ ['du', 'au'].includes(k) ? fdate(v) : num(v) }}</b></td>
              <td><input v-if="!['du', 'au'].includes(k)" v-model="control[k]" type="number" step="any" placeholder="à saisir"></td>
              <td class="r"><span v-if="control[k] !== undefined && control[k] !== '' && !['du', 'au'].includes(k)" :class="Math.abs(v - control[k]) < 0.5 ? 'gOk' : 'gBad'">{{ Math.abs(v - control[k]) < 0.5 ? '✓' : num(v - control[k]) }}</span></td></tr></tbody></table></template>

        <template v-if="pv.sample.length"><h3 class="h3">Aperçu de ce qui sera créé</h3>
          <div class="cxScroll"><table class="cxTable"><thead><tr><th v-for="k in Object.keys(pv.sample[0])" :key="k">{{ k }}</th></tr></thead>
            <tbody><tr v-for="(s, i) in pv.sample" :key="i"><td v-for="k in Object.keys(pv.sample[0])" :key="k">{{ s[k] ?? '' }}</td></tr></tbody></table></div></template>

        <template v-if="pv.errors.length"><h3 class="h3">Lignes rejetées : corrigez-les ici</h3>
          <p class="cxSub">Modifiez les valeurs directement puis « Vérifier de nouveau ». Une ligne sans intérêt peut être retirée du fichier.</p>
          <div class="cxScroll fix"><table class="cxTable"><thead><tr><th>Ligne</th><th>Problème</th><th v-for="h in fixCols" :key="h">{{ h }}</th><th></th></tr></thead>
            <tbody><tr v-for="e in pv.errors.slice(0, fixLimit)" :key="e.line"><td>{{ e.line }}</td><td class="err">{{ e.msg }}</td>
              <td v-for="h in fixCols" :key="h"><input v-if="rows[e.line - 2]" v-model="rows[e.line - 2][h]" @input="dirty = true"></td>
              <td><button class="cxLink bad" title="Retirer cette ligne" @click="dropRow(e.line)">✕</button></td></tr></tbody></table></div>
          <div class="cxRowBtns" style="justify-content:flex-start;margin-top:8px"><button class="cxBtn" :class="{ primary: dirty }" @click="preview()"><AppIcon name="refresh" :size="13" />Vérifier de nouveau</button>
            <button v-if="pv.errors.length > fixLimit" class="cxBtn sm" @click="fixLimit += 50">Afficher 50 de plus</button>
            <button class="cxLink" @click="exportErrors">Exporter les lignes rejetées</button><button class="cxLink bad" @click="dropAllRejected">Retirer toutes les lignes rejetées</button></div>
        </template>
        <details v-if="pv.ignoredList.length" class="det"><summary>{{ pv.ignored }} ligne(s) ignorée(s)</summary><ul><li v-for="e in pv.ignoredList" :key="e.line">Ligne {{ e.line }} : {{ e.msg }}</li></ul></details>
        <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn" @click="ws = 1">Retour</button><button class="cxBtn primary" :disabled="!pv.ready && !pv.updated" @click="ws = 3; maxWs = 3">Suivant : importer</button></div>
      </div>

      <!-- 4. import -->
      <div v-if="ws === 3 && pv">
        <div class="sumBox">
          <p><b>{{ pv.ready }}</b> ligne(s) à créer{{ pv.updated ? ', ' + pv.updated + ' fiche(s) à mettre à jour' : '' }} dans <b>{{ tenantName }}</b>, étape « {{ cur.label }} ».</p>
          <p v-if="pv.rejected" class="gBad">{{ pv.rejected }} ligne(s) rejetée(s) ne seront pas importées.</p>
          <p v-if="ctlGaps.length" class="gBad">Écart avec l'ancien logiciel : {{ ctlGaps.join(', ') }}.</p>
          <p class="cxSub">Un point de restauration est pris juste avant. L'import pourra être annulé tant que la pharmacie n'aura pas travaillé et qu'aucun import plus récent n'en dépendra.</p>
        </div>
        <div v-if="!info.support.allowed" class="cxAlert warn">L'accès du support n'est pas autorisé par le propriétaire : l'import est impossible pour l'instant.</div>
        <div class="cxModalFoot" style="justify-content:flex-start"><button class="cxBtn" @click="ws = 2">Retour</button><button class="cxBtn primary" :disabled="!info.support.allowed || busy" @click="apply">{{ busy ? 'Import en cours…' : 'Importer maintenant' }}</button></div>
      </div>

      <!-- 5. rapport -->
      <div v-if="ws === 4 && done">
        <div class="cxAlert ok">Import « {{ cur.label }} » terminé : {{ done.ready }} ligne(s) créée(s){{ done.updated ? ', ' + done.updated + ' mise(s) à jour' : '' }}, {{ done.ignored }} ignorée(s), {{ done.rejected }} rejetée(s).</div>
        <table v-if="Object.keys(done.totals || {}).length" class="cxTable ctl"><thead><tr><th>Total</th><th class="r">Importé</th><th class="r">Ancien logiciel</th></tr></thead>
          <tbody><tr v-for="(v, k) in done.totals" :key="k"><td>{{ TL[k] || k }}</td><td class="r">{{ ['du', 'au'].includes(k) ? fdate(v) : num(v) }}</td><td class="r">{{ doneControl[k] !== undefined && doneControl[k] !== '' ? num(doneControl[k]) : '—' }}</td></tr></tbody></table>
        <div class="cxModalFoot" style="justify-content:flex-start"><button v-if="nextStep" class="cxBtn primary" @click="pick(nextStep.key)">Étape suivante : {{ nextStep.n }}. {{ nextStep.label }}</button><span v-else class="cxSub" style="margin:0">Toutes les étapes sont traitées : cochez la liste de bascule puis « Marquer la migration terminée ».</span></div>
      </div>
    </div>

    <!-- ============ liste de bascule ============ -->
    <div class="cxCard"><div class="cxCardHead"><h2>Liste de bascule</h2><span class="cxSub" style="margin:0">{{ Object.keys(plan.Checklist).length }} / {{ info.checklist.length }}</span></div>
      <div class="chk"><label v-for="c in info.checklist" :key="c.k" class="cxChk"><input type="checkbox" :checked="!!plan.Checklist[c.k]" @change="toggleCheck(c.k, $event.target.checked)"> <span>{{ c.label }}<small v-if="plan.Checklist[c.k]"> · {{ fd(plan.Checklist[c.k].at) }}, {{ plan.Checklist[c.k].by }}</small></span></label></div>
    </div>

    <!-- ============ classement du catalogue ============ -->
    <CClassify :code="code" :name="name" />

    <!-- ============ historique ============ -->
    <div class="cxCard"><h2>Historique des imports</h2>
      <p v-if="!info.batches.length" class="cxEmpty">Aucun import pour l'instant.</p>
      <div v-else class="cxScroll"><table class="cxTable"><thead><tr><th>Date</th><th>Étape</th><th>Fichier</th><th class="r">Créées</th><th class="r">Ignorées</th><th class="r">Rejetées</th><th>Par</th><th></th></tr></thead>
        <tbody><tr v-for="b in info.batches" :key="b.BatchID" :style="{ opacity: b.Undone === 'YES' ? .5 : 1 }"><td>{{ fd(b.At) }}</td><td><b>{{ b.Label }}</b></td><td>{{ b.FileName }}</td>
          <td class="r">{{ b.Inserted }}</td><td class="r">{{ b.Ignored }}</td><td class="r">{{ b.Rejected }}</td><td>{{ b.Dev }}</td>
          <td><span v-if="b.Undone === 'YES'" class="cxPill">Annulé le {{ fd(b.UndoneAt) }}</span><button v-else-if="b.CanUndo" class="cxLink bad" @click="undo(b)">Annuler</button></td></tr></tbody></table></div>
    </div>
  </template>
</template>

<script setup>
import { ref, computed, reactive, onMounted } from 'vue';
import AppIcon from '../../components/AppIcon.vue';
import CClassify from './CClassify.vue';
import { useUi } from '../../stores/ui.js';
import { capi, consoleToken } from '../../utils/consoleApi.js';
import { API_ORIGIN, fileToBase64 } from '../../utils/format.js';
import { exportRows } from '../../utils/excel.js';
import { readTable } from '../../utils/migrationFile.js';
import { fd, fdate, num, size } from './fmt.js';

const props = defineProps({ code: { type: String, required: true }, name: { type: String, default: '' } });
const emit = defineEmits(['changed']);
const ui = useUi();
const WIZ = ['Fichier', 'Colonnes', 'Vérification', 'Import', 'Rapport'];
const TL = { medicaments: 'Médicaments', unites: 'Unités en stock', valeur: 'Valeur d\'achat du stock (FCFA)', factures: 'Factures', montant: 'Montant des ventes (FCFA)', reste_du: 'Reste dû aux fournisseurs (FCFA)', fournisseurs: 'Fournisseurs', organismes: 'Organismes', prescripteurs: 'Prescripteurs', clients: 'Clients', assures: 'Clients assurés', dettes: 'Dettes des clients (FCFA)', avoirs: 'Avoirs des clients (FCFA)', delivrances: 'Délivrances', du: 'Première date', au: 'Dernière date' };
const info = ref(null), plan = ref({}), pf = ref({ Skipped: [] });
const step = ref('catalog'), ws = ref(0), maxWs = ref(0), file = ref(null), fileId = ref(null), tbl = ref(null), rows = ref([]), encSel = ref('auto');
const map = ref({}), pv = ref(null), opts = reactive({}), control = reactive({}), done = ref(null), doneControl = ref({}), busy = ref(false), dirty = ref(false), fixLimit = ref(50);
const profileSel = ref(''), dragOver = ref(false), upEl = ref(null);
const cutover = ref(new Date().toISOString().slice(0, 10));
const tenantName = computed(() => props.name || props.code);
const cur = computed(() => (info.value ? info.value.steps.find((s) => s.key === step.value) : { fields: [], options: [] }));
const lastBatch = (k) => info.value.batches.find((b) => b.Step === k && b.Undone === 'NO');
const stepState = (k) => (lastBatch(k) ? 'done' : pf.value.Skipped.includes(k) ? 'skip' : 'todo');
const doneCount = computed(() => (info.value ? info.value.steps.filter((s) => stepState(s.key) !== 'todo').length : 0));
const filesFor = (k) => info.value.files.filter((f) => f.Step === k);
const nextStep = computed(() => info.value.steps.find((s, i) => i > info.value.steps.findIndex((x) => x.key === step.value) && stepState(s.key) === 'todo') || info.value.steps.find((s) => stepState(s.key) === 'todo'));
const profileNames = computed(() => [...new Set(info.value.profiles.map((p) => p.Name))]);
const profilesForStep = computed(() => info.value.profiles.filter((p) => p.Step === step.value).map((p) => ({ ...p, match: tbl.value && p.Headers.length ? Math.round(100 * p.Headers.filter((h) => tbl.value.headers.includes(h)).length / p.Headers.length) : 0 })).sort((a, b) => b.match - a.match));
const missingReq = computed(() => cur.value.fields.filter((f) => f.req && !map.value[f.k]).map((f) => f.label));
const unmapped = computed(() => (tbl.value ? tbl.value.headers.filter((h) => !Object.values(map.value).includes(h)) : []));
const fixCols = computed(() => [...new Set(Object.values(map.value).filter(Boolean))]);
const usedBy = (h, k) => { const e = Object.entries(map.value).find(([kk, v]) => v === h && kk !== k); return e ? (cur.value.fields.find((f) => f.k === e[0]) || {}).label : ''; };
const example = (h) => { if (!h) return ''; const r = rows.value.find((x) => String(x[h] ?? '').trim() !== ''); return r ? String(r[h]).slice(0, 40) : '(vide)'; };
const ctlGaps = computed(() => (pv.value ? Object.entries(pv.value.totals).filter(([k, v]) => control[k] !== undefined && control[k] !== '' && Math.abs(v - control[k]) >= 0.5).map(([k, v]) => `${TL[k] || k} ${num(v - control[k])}`) : []));

async function load() {
  try {
    info.value = await capi.get(`/tenants/${props.code}/migration`);
    plan.value = info.value.plan;
    pf.value = { OldSoftware: plan.value.OldSoftware, Cutover: plan.value.Cutover, Contact: plan.value.Contact, Phone: plan.value.Phone, Status: plan.value.Status, Notes: plan.value.Notes, Skipped: [...(plan.value.Skipped || [])] };
    if (plan.value.Cutover) cutover.value = plan.value.Cutover;
  } catch (e) { ui.error(e); }
}
async function savePlan(extra = {}, quiet = false) {
  const r = await ui.run('Enregistrement…', () => capi.put(`/tenants/${props.code}/migration/plan`, { ...pf.value, Checklist: Object.fromEntries(Object.keys(plan.value.Checklist).map((k) => [k, true])), ...extra }));
  if (r) { plan.value = r.plan; pf.value.Skipped = [...(r.plan.Skipped || [])]; pf.value.Status = r.plan.Status; if (!quiet) ui.toast('Plan de migration enregistré.'); }
}
function toggleSkip(k, on) { pf.value.Skipped = on ? [...pf.value.Skipped, k] : pf.value.Skipped.filter((x) => x !== k); savePlan({}, true); }
function toggleCheck(k, on) { const c = Object.fromEntries(Object.keys(plan.value.Checklist).map((x) => [x, true])); if (on) c[k] = true; else delete c[k]; savePlan({ Checklist: c }, true); }
async function finish() {
  if (!(await ui.confirm('Terminer la migration', 'Marquer la migration terminée ? Un point de restauration final est pris. Les étapes non importées doivent être cochées « sans objet ».', 'Terminer'))) return;
  const r = await ui.run('…', () => capi.post(`/tenants/${props.code}/migration/finish`)); if (r) { ui.toast('Migration terminée.'); load(); emit('changed'); }
}
async function report() {
  const res = await fetch(API_ORIGIN + `/api/console/tenants/${props.code}/migration/report`, { headers: { Authorization: 'Bearer ' + consoleToken.get() } });
  if (!res.ok) return ui.toast('Rapport indisponible.', true);
  const w = window.open('', '_blank'); if (!w) return ui.toast('Autorisez les fenêtres pour ce site.', true);
  w.document.write(await res.text()); w.document.close();
}
function reset() { file.value = null; fileId.value = null; tbl.value = null; rows.value = []; map.value = {}; pv.value = null; done.value = null; ws.value = 0; maxWs.value = 0; profileSel.value = ''; dirty.value = false; fixLimit.value = 50; encSel.value = 'auto'; Object.keys(opts).forEach((k) => delete opts[k]); Object.keys(control).forEach((k) => delete control[k]); }
function pick(k) { step.value = k; reset(); const c = plan.value.Controls && plan.value.Controls[k]; if (c) Object.entries(c).forEach(([kk, v]) => { if (kk !== 'at') control[kk] = v; }); }

/* 1. fichier */
async function readFile(f, id = null) {
  if (!f) return;
  const t = await ui.run('Lecture du fichier…', () => readTable(f));
  if (!t) return;
  if (!t.rows.length) { ui.toast('Aucune ligne de données trouvée dans ce fichier.', true); return; }
  const keepStep = step.value; reset(); step.value = keepStep;
  file.value = f; fileId.value = id; tbl.value = t; rows.value = t.rows;
}
async function reread(o) {
  const t = await ui.run('Lecture…', () => readTable(file.value, { sheet: o.sheet ?? tbl.value.sheet, headerRow: o.headerRow, encoding: o.encoding ?? encSel.value }));
  if (t) { tbl.value = t; rows.value = t.rows; map.value = {}; pv.value = null; maxWs.value = 0; }
}
const onFile = (e) => { readFile(e.target.files[0]); e.target.value = ''; };
const onDrop = (e) => { dragOver.value = false; readFile(e.dataTransfer.files[0]); };
async function fetchFile(f) {
  const res = await fetch(API_ORIGIN + `/api/console/tenants/${props.code}/migration/files/${f.FileID}`, { headers: { Authorization: 'Bearer ' + consoleToken.get() } });
  if (!res.ok) throw new Error('Fichier introuvable sur le serveur.');
  return new File([await res.blob()], f.Name);
}
async function openFile(f) { if (f.Step && f.Step !== step.value) step.value = f.Step; const blob = await ui.run('Ouverture…', () => fetchFile(f)); if (blob) { await readFile(blob, f.FileID); document.querySelector('.wiz') && document.querySelector('.wiz').scrollIntoView({ behavior: 'smooth' }); } }
async function dlFile(f) { const blob = await ui.run('…', () => fetchFile(f)); if (blob) { const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = f.Name; a.click(); } }
async function delFile(f) { if (await ui.confirm('Supprimer', `Supprimer le fichier « ${f.Name} » du serveur ?`, 'Supprimer', true)) { if (await ui.run('…', async () => { await capi.del(`/tenants/${props.code}/migration/files/${f.FileID}`); return true; })) load(); } }
async function setFileStep(f, s) { if (await ui.run('…', async () => { await capi.put(`/tenants/${props.code}/migration/files/${f.FileID}`, { step: s }); return true; })) load(); }
async function uploadFile(e) {
  const f = e.target.files[0]; e.target.value = ''; if (!f) return;
  const b = await fileToBase64(f);
  if (await ui.run('Envoi…', () => capi.post(`/tenants/${props.code}/migration/files`, { step: step.value, name: f.name, base64: b.base64 }))) load();
}
async function template() { const r = await ui.run('…', () => capi.get('/migration/template/' + step.value)); if (r) exportRows(r.fileName, r.headers, []); }

/* 2. colonnes */
async function toColumns() {
  // correspondance proposée par le serveur (intitulés usuels) ; un profil qui colle à 80 % est appliqué
  const r = await ui.run('Reconnaissance des colonnes…', () => capi.post(`/tenants/${props.code}/migration/${step.value}/preview`, { rows: rows.value.slice(0, 50), opts: {} }));
  if (!r) return;
  map.value = { ...Object.fromEntries(cur.value.fields.map((f) => [f.k, ''])), ...r.map };
  const best = profilesForStep.value[0];
  if (best && best.match >= 80) { profileSel.value = best.ProfileID; applyProfile(); }
  ws.value = 1; maxWs.value = Math.max(maxWs.value, 1);
}
function autoMap() { capi.post(`/tenants/${props.code}/migration/${step.value}/preview`, { rows: rows.value.slice(0, 50) }).then((r) => { map.value = { ...Object.fromEntries(cur.value.fields.map((f) => [f.k, ''])), ...r.map }; ui.toast('Colonnes reconnues d\'après leurs intitulés.'); }).catch(ui.error); }
function applyProfile() { const p = info.value.profiles.find((x) => x.ProfileID === Number(profileSel.value)); if (!p) return; map.value = Object.fromEntries(cur.value.fields.map((f) => [f.k, tbl.value.headers.includes(p.Map[f.k]) ? p.Map[f.k] : ''])); }
async function aiMap() {
  const r = await ui.run('L\'IA lit les colonnes…', () => capi.post(`/migration/${step.value}/ai-map`, { headers: tbl.value.headers, sample: rows.value.slice(0, 5) }));
  if (r) { const n = Object.keys(r.map).length; map.value = { ...map.value, ...r.map }; ui.toast(n ? `${n} colonne(s) proposée(s) : vérifiez avant de continuer.` : 'L\'IA n\'a rien trouvé de sûr.'); }
}
async function saveProfile() {
  const name = await ui.prompt('Profil de colonnes', 'Nom du profil (souvent le nom de l\'ancien logiciel)', pf.value.OldSoftware || '');
  if (!name) return;
  if (await ui.run('…', () => capi.post('/migration/profiles', { Name: name, Step: step.value, Map: map.value, Headers: tbl.value.headers }))) { ui.toast('Profil enregistré : il sera proposé pour les prochains fichiers semblables.'); const keep = { ...map.value }; await load(); map.value = keep; }
}
async function delProfile() { if (await ui.confirm('Supprimer', 'Supprimer ce profil de colonnes ?', 'Supprimer', true)) { await ui.run('…', () => capi.del('/migration/profiles/' + profileSel.value)); profileSel.value = ''; const keep = { ...map.value }; await load(); map.value = keep; } }

/* 3. vérification */
async function preview(next = false) {
  const r = await ui.run('Vérification…', () => capi.post(`/tenants/${props.code}/migration/${step.value}/preview`, { rows: rows.value, map: map.value, opts: { ...opts } }));
  if (!r) return;
  pv.value = r; dirty.value = false;
  if (next) { ws.value = 2; maxWs.value = Math.max(maxWs.value, 2); }
}
function dropRow(line) { rows.value.splice(line - 2, 1); preview(); }
async function dropAllRejected() {
  if (!(await ui.confirm('Retirer', `Retirer les ${pv.value.rejected} ligne(s) rejetée(s) du fichier (le fichier d'origine n'est pas modifié) ?`, 'Retirer'))) return;
  const lines = new Set(pv.value.errors.map((e) => e.line - 2)); rows.value = rows.value.filter((_, i) => !lines.has(i)); preview();
}
function exportErrors() { const cols = fixCols.value; exportRows('Lignes_rejetees_' + step.value, ['Ligne', 'Problème', ...cols], pv.value.errors.map((e) => [e.line, e.msg, ...cols.map((h) => (rows.value[e.line - 2] || {})[h] ?? '')])); }

/* 4. import */
async function apply() {
  busy.value = true;
  try {
    const ctl = Object.fromEntries(Object.entries(control).filter(([, v]) => v !== '' && v !== null && v !== undefined).map(([k, v]) => [k, Number(v)]));
    const r = await ui.run('Import en cours…', () => capi.post(`/tenants/${props.code}/migration/${step.value}/apply`, { rows: rows.value, map: map.value, fileName: file.value ? file.value.name : '', cutover: cutover.value, opts: { ...opts }, control: Object.keys(ctl).length ? ctl : null, fileId: fileId.value }));
    if (!r) return;
    done.value = r; doneControl.value = ctl; ws.value = 4; maxWs.value = 4;
    const keepStep = step.value; await load(); step.value = keepStep; emit('changed');
  } finally { busy.value = false; }
}
async function undo(b) {
  if (!(await ui.confirm('Annuler l\'import', `Annuler l'import « ${b.Label} » du ${fd(b.At)} ? La pharmacie revient exactement à son état d'avant cet import.`, 'Annuler l\'import', true))) return;
  const r = await ui.run('Annulation…', () => capi.post(`/tenants/${props.code}/migration/batches/${b.BatchID}/undo`));
  if (r) { ui.toast('Import annulé.'); load(); emit('changed'); }
}
onMounted(load);
</script>

<style scoped>
.prog { height: 6px; border-radius: 99px; background: #e6eef0; overflow: hidden; margin-bottom: 12px; } .prog i { display: block; height: 100%; background: #11a37f; }
.tiles { display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: 8px; }
.tile { display: grid; grid-template-columns: 30px 1fr; gap: 2px 8px; border: 1px solid #dfe7e9; border-radius: 10px; padding: 9px 10px; cursor: pointer; background: #fff; }
.tile:hover { border-color: #9fd1c2; } .tile.on { border-color: var(--cx-teal); box-shadow: 0 0 0 2px rgba(15,118,110,.18); }
.tn { grid-row: span 2; width: 28px; height: 28px; border-radius: 50%; background: #eef3f4; display: grid; place-items: center; font-weight: 800; font-size: 12.5px; }
.tile.done .tn { background: #11a37f; color: #fff; } .tile.skip .tn { background: #cfd8db; color: #fff; } .tile.skip b { color: #7a8b90; }
.tb small { display: block; color: #7a8b90; font-size: 11.5px; } .sk { grid-column: 2; font-size: 11.5px; color: #7a8b90; }
.stepper { display: flex; gap: 4px; flex-wrap: wrap; margin: 4px 0 14px; }
.stepper button { border: 0; border-bottom: 3px solid #e3eaec; background: none; padding: 7px 12px; font-weight: 700; font-size: 12.5px; color: #7a8b90; cursor: pointer; }
.stepper button.ok { color: #1b6b47; border-color: #a9d8c3; } .stepper button.on { color: var(--cx-teal); border-color: var(--cx-teal); } .stepper button:disabled { cursor: default; opacity: .6; }
.drop { display: grid; place-items: center; gap: 4px; border: 2px dashed #9fd1c2; border-radius: 12px; padding: 26px 14px; text-align: center; cursor: pointer; color: var(--cx-teal); background: #fbfefd; }
.drop.over { background: #eaf7f2; } .drop input { display: none; } .drop small { color: #6b7c82; font-size: 12px; }
.fromFiles { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; margin-top: 10px; }
.tplRow { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; margin-top: 8px; }
.h3 { font-size: 14px; margin: 18px 0 4px; }
.rawWrap { max-height: 320px; overflow: auto; border: 1px solid #e3eaec; border-radius: 8px; }
.raw td { padding: 5px 8px; font-size: 12px; cursor: pointer; white-space: nowrap; } .raw tr:hover td { background: #f3f8f8; }
.raw tr.hdr td { background: #dff3ea; font-weight: 800; } .raw tr.above td { color: #b0bcbf; } .raw .ln { color: #9aa9ad; width: 30px; }
.miss { border-color: #e5484d !important; } .ex { color: #5b6b73; font-size: 12px; }
.opts { display: flex; gap: 10px 20px; flex-wrap: wrap; align-items: end; padding: 10px 12px; background: #f7fafa; border-radius: 10px; margin-bottom: 12px; }
.ctl input { width: 150px; } .gOk { color: #1b6b47; font-weight: 800; } .gBad { color: #b4232a; font-weight: 700; }
.fix { max-height: 420px; overflow: auto; } .fix input { min-width: 110px; padding: 4px 6px; font-size: 12px; } .err { color: #b4232a; font-size: 12px; min-width: 200px; }
.det { margin-top: 10px; font-size: 12.8px; } .det summary { cursor: pointer; font-weight: 700; } .det ul { max-height: 220px; overflow: auto; margin: 6px 0; padding-left: 18px; }
.sumBox { background: #f7fafa; border-radius: 10px; padding: 12px 14px; } .sumBox p { margin: 4px 0; }
.chk { display: grid; gap: 7px; } .chk small { color: #7a8b90; }
</style>
