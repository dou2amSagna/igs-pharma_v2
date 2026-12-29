<template>
  <PageHead title="Espace RH" :sub="full ? 'Personnel, planning et gardes, présences, congés, paie et avances (Sénégal).' : 'Personnel, planning et gardes, présences et congés.'">
    <router-link v-if="session.has('clock')" class="btn secondary" to="/clock"><AppIcon name="clock" :size="15" />Pointage</router-link>
  </PageHead>
  <div v-if="alerts.length" class="hrBell"><AppIcon name="alert" :size="15" /><span v-for="a in alerts" :key="a.label" class="pill warn" style="cursor:pointer" @click="followAlert(a)">{{ a.label }}</span></div>
  <div class="tabs hrTopTabs"><button v-for="(l, k) in TABS" :key="k" :class="{ on: tab === k }" @click="$router.replace({ query: { tab: k } })">{{ l }}</button></div>

  <StaffDeskPanel v-if="tab === 'desk' && full" />

  <!-- ================= TABLEAU DE BORD (courbes) ================= -->
  <template v-if="tab === 'dash'">
    <div v-if="!dash" class="skel" style="height:420px"></div>
    <template v-else>
      <div v-if="notif && W" class="card" style="margin-bottom:12px"><div class="cardBody rowFlex" style="gap:14px;flex-wrap:wrap;align-items:center">
        <AppIcon name="mail" :size="16" /><b>Prévenir le personnel</b>
        <small class="fHint" style="margin:0;flex:1;min-width:220px">Planning publié, congé accordé ou refusé, avance versée, bulletin disponible, salaire versé.</small>
        <label class="chk"><input v-model="notif.notifyEmail" type="checkbox" @change="saveNotif"> Mail automatique</label>
        <label class="chk"><input v-model="notif.notifyWhatsapp" type="checkbox" @change="saveNotif"> Bouton « Informer via WhatsApp »</label>
      </div></div>
      <div class="kpiGrid">
        <div class="kpi"><span>Effectif</span><b>{{ dash.kpis.headcount }}</b><small>{{ dash.byContract.map((x) => x.value + ' ' + x.label).join(' · ') }}</small></div>
        <div class="kpi" style="cursor:pointer" @click="$router.replace({ query: { tab: 'leave' } })"><span>Congés et absences</span><b>{{ dash.kpis.onLeaveToday }}</b><small>aujourd'hui · {{ dash.kpis.pendingLeaves }} demande(s) à traiter</small></div>
        <div class="kpi" style="cursor:pointer" @click="$router.replace({ query: { tab: 'att' } })"><span>Heures du mois</span><b>{{ fmtNum(dash.kpis.hoursMonth) }} h</b><small>prévues {{ fmtNum(dash.kpis.plannedMonth) }} h · {{ dash.kpis.lateMonth }} retard(s)</small></div>
        <div class="kpi" style="cursor:pointer" @click="onlyFlag = true; $router.replace({ query: { tab: 'att' } })"><span>Pointages à vérifier</span><b :style="{ color: dash.kpis.flagged ? 'var(--warn-ink)' : '' }">{{ dash.kpis.flagged }}</b><small>sur 7 jours</small></div>
        <div v-if="dash.kpis.pendingAdvances !== null" class="kpi"><span>Avances demandées</span><b>{{ dash.kpis.pendingAdvances }}</b><small>à verser ou refuser</small></div>
        <div v-if="dash.payroll && dash.payroll.length" class="kpi"><span>Coût employeur ({{ dash.payroll[dash.payroll.length - 1].label }})</span><b>{{ m(dash.payroll[dash.payroll.length - 1].employer) }}</b><small>net {{ m(dash.payroll[dash.payroll.length - 1].net) }}</small></div>
      </div>
      <div class="chartGrid">
        <div v-if="dash.payroll" class="card"><div class="cardBody">
          <SeriesChart v-if="dash.payroll.length" title="Masse salariale" subtitle="12 derniers mois de paie (FCFA)" :labels="dash.payroll.map((x) => x.label)"
            :series="[{ name: 'Brut', values: dash.payroll.map((x) => x.gross) }, { name: 'Net', values: dash.payroll.map((x) => x.net) }, { name: 'Coût employeur', values: dash.payroll.map((x) => x.employer) }]" :format="(v) => m(v)" />
          <p v-else class="fHint">La courbe de la masse salariale apparaît après la première paie préparée.</p>
        </div></div>
        <div class="card"><div class="cardBody">
          <SeriesChart type="bars" title="Heures prévues et travaillées" subtitle="8 dernières semaines (lundi)" :labels="dash.hours.map((x) => x.label)"
            :series="[{ name: 'Prévues au planning', values: dash.hours.map((x) => x.planned) }, { name: 'Travaillées (pointages)', values: dash.hours.map((x) => x.worked) }]" :format="(v) => fmtNum(v) + ' h'" />
        </div></div>
        <div class="card"><div class="cardBody">
          <SeriesChart title="Retards, absences et congés" subtitle="6 derniers mois (jours)" :labels="dash.monthly.map((x) => x.label)"
            :series="[{ name: 'Jours de retard', values: dash.monthly.map((x) => x.late) }, { name: 'Absences', values: dash.monthly.map((x) => x.absent) }, { name: 'Jours de congé', values: dash.monthly.map((x) => x.leaveDays) }]" :format="(v) => fmtNum(v) + ' j'" />
        </div></div>
        <div class="card"><div class="cardBody stack">
          <HBars title="Retards du mois" subtitle="jours en retard (minutes)" :items="dash.lateTop.map((x) => ({ label: x.label, value: x.value, note: x.minutes + ' min' }))" empty="Aucun retard ce mois-ci." />
          <HBars title="Effectif par poste" :items="dash.byPosition" />
        </div></div>
        <div class="card"><div class="cardBody stack">
          <HBars title="Congés accordés sur 12 mois" subtitle="jours, par type" :items="dash.leavesByType" empty="Aucun congé accordé sur 12 mois." />
          <div><b>À surveiller</b>
            <p v-if="!dash.onLeave.length && !dash.ending.length" class="fHint">Rien à signaler.</p>
            <div v-for="l in dash.onLeave" :key="'l' + l.name" class="tRow"><span class="tl">{{ l.name }} · {{ l.type }}</span><small>jusqu'au {{ fmtDate(l.to) }}</small></div>
            <div v-for="e in dash.ending" :key="'e' + e.name" class="tRow"><span class="tl">{{ e.name }} · {{ e.what }}</span><span class="pill warn">{{ fmtDate(e.date) }}</span></div>
          </div>
        </div></div>
      </div>
    </template>
  </template>

  <!-- ================= JOURNAL RH ================= -->
  <template v-if="tab === 'journal'">
    <div class="card"><div class="cardBody rowFlex" style="gap:8px;flex-wrap:wrap">
      <input v-model="jq" type="search" placeholder="Nom, action, détail…" style="max-width:260px">
      <select v-model="jUser" style="width:auto"><option value="">Tout le monde</option><option v-for="u in journalUsers" :key="u">{{ u }}</option></select>
      <span class="spacer"></span><button class="btn ghost sm" @click="exportJournal"><AppIcon name="download" :size="14" />Exporter</button>
    </div></div>
    <DataTable :rows="journalShown" :columns="jCols" export-name="Journal_RH" empty-icon="list" empty-text="Aucune action RH enregistrée." />
    <p class="fHint">Chaque modification faite dans l'espace RH : par qui, quand, et le détail. Seuls le propriétaire et les responsables le voient.</p>
  </template>

  <!-- ================= EMPLOYÉS ================= -->
  <template v-if="tab === 'emp'">
    <div class="rowFlex" style="margin-bottom:10px;gap:8px;flex-wrap:wrap">
      <button v-if="full" class="btn primary" @click="startHire"><AppIcon name="plus" :size="15" />Embaucher (fiche + contrat)</button>
      <button v-if="W" class="btn secondary" @click="openEmp()"><AppIcon name="users" :size="15" />Nouvelle fiche seule</button>
      <button class="btn secondary" @click="printRegister"><AppIcon name="print" :size="15" />Registre du personnel</button>
      <button v-if="session.isAdmin" class="btn ghost" @click="openAccess"><AppIcon name="shield" :size="15" />Accès du personnel</button>
      <label class="chk"><input v-model="showLeft" type="checkbox" @change="loadEmps"> Voir aussi les anciens employés</label>
    </div>
    <!-- fiches créées d'office avec les comptes de l'équipe (Mon espace, pointage) : à compléter -->
    <div v-if="emps && todoCount" class="todoBanner" role="status">
      <AppIcon name="alert" :size="18" />
      <span><b>{{ todoCount }} fiche{{ todoCount > 1 ? 's' : '' }} du personnel à compléter.</b> Créée{{ todoCount > 1 ? 's' : '' }} avec le compte de la personne (contrat par défaut selon son rôle) : vérifiez le contrat et ajoutez la date d'entrée, le salaire et le CNI, puis enregistrez.</span>
      <button class="btn sm" :class="fTodo ? 'secondary' : 'primary'" @click="fTodo = !fTodo">{{ fTodo ? 'Voir toutes les fiches' : 'Voir seulement celles-ci' }}</button>
    </div>
    <div v-if="emps" class="empBar">
      <span class="sumChip">Actifs<b>{{ emps.filter((x) => x.Status === 'Active').length }}</b></span>
      <span v-for="c in contracts" v-show="emps.some((x) => x.ContractType === c && x.Status === 'Active')" :key="c" class="sumChip">{{ c }}<b>{{ emps.filter((x) => x.ContractType === c && x.Status === 'Active').length }}</b></span>
      <span class="spacer"></span>
      <select v-model="fContract" style="width:auto"><option value="">Tous les contrats</option><option v-for="c in contracts" :key="c">{{ c }}</option></select>
      <select v-model="fCategory" style="width:auto"><option value="">Toutes les catégories</option><option>Employé</option><option>Agent de maîtrise</option><option>Cadre</option></select>
      <select v-model="fPost" style="width:auto"><option value="">Tous les postes</option><option v-for="x in [...new Set(emps.map((e) => e.Position).filter(Boolean))].sort()" :key="x">{{ x }}</option></select>
    </div>
    <DataTable v-if="emps" :rows="empShown" :columns="empCols" export-name="Personnel" empty-icon="users" empty-text="Aucune fiche : créez la première.">
      <template #cell-Name="{ row }"><a href="#" @click.prevent="openEmp(row)"><b>{{ row.Name }}</b></a><br><small style="color:var(--muted)">{{ row.Matricule }} · {{ row.EmpCategory }}</small><div v-if="row.ToComplete && row.Status === 'Active'" class="pill warn" style="margin-top:3px">fiche à compléter</div><div v-if="row.EndingSoon" class="pill warn" style="margin-top:3px">{{ row.EndingSoon }}</div></template>
      <template #cell-BaseSalary="{ value }">{{ value === undefined ? '—' : m(value) }}</template>
      <template #cell-Status="{ row }"><span class="pill" :class="row.Status === 'Active' ? 'ok' : ''">{{ row.Status === 'Active' ? 'Actif' : 'Sorti le ' + fmtDate(row.ExitDate) }}</span></template>
      <template #cell-Username="{ row }"><span v-if="row.Username" class="pill ok">compte {{ row.Username }}</span><span v-else-if="row.Status === 'Active'" class="pill">sans compte</span></template>
      <template #actions="{ row }">
        <button class="rowBtn" title="Voir la fiche" @click="viewEmp(row)"><AppIcon name="eye" :size="14" /></button>
        <button v-if="W" class="rowBtn" title="Modifier" @click="openEmp(row)"><AppIcon name="edit" :size="14" /></button>
        <template v-if="W && row.Status === 'Active'">
          <button class="rowBtn" title="Accès à Mon espace (pointage, planning…)" @click="meAccess(row)"><AppIcon name="pos" :size="14" /></button>
          <button class="rowBtn" title="Disponibilités" @click="openAvail(row)"><AppIcon name="calendar" :size="14" /></button>
          <button class="rowBtn" title="Contrats de travail" @click="openContracts(row)"><AppIcon name="list" :size="14" /></button>
          <button class="rowBtn" title="Documents" @click="docs = row"><AppIcon name="bill" :size="14" /></button>
          <button class="rowBtn del" title="Sortie" @click="exitEmp(row)"><AppIcon name="out" :size="14" /></button>
          <button v-if="full" class="rowBtn" title="Dupliquer" @click="dupEmp(row)"><AppIcon name="split" :size="14" /></button>
          <button v-if="full" class="rowBtn del" title="Supprimer" @click="delEmp(row)"><AppIcon name="trash" :size="14" /></button>
        </template>
        <button v-if="row.Status !== 'Active'" class="rowBtn" title="Certificat de travail" @click="printCert(row)"><AppIcon name="print" :size="14" /></button>
        <button v-if="W && row.Status !== 'Active'" class="rowBtn" title="Réintégrer" @click="reinstate(row)"><AppIcon name="refresh" :size="14" /></button>
        <button v-if="row.Status !== 'Active'" class="rowBtn" title="Contrats de travail" @click="openContracts(row)"><AppIcon name="list" :size="14" /></button>
      </template>
    </DataTable>
  </template>

  <!-- ================= PLANNING ET GARDES ================= -->
  <template v-if="tab === 'plan'">
    <div class="viewSwitch"><button :class="{ on: planView === 'week' }" @click="planView = 'week'">Semaine</button><button :class="{ on: planView === 'month' }" @click="openMonth()">Mois</button></div>
  </template>
  <!-- ================= PLANNING DU MOIS ================= -->
  <template v-if="tab === 'plan' && planView === 'month' && pm">
    <div class="card"><div class="cardBody rowFlex" style="flex-wrap:wrap;gap:8px">
      <button class="btn ghost sm" @click="openMonth(shiftMonth(pm.month, -1))">◀</button>
      <b style="min-width:130px;text-align:center">{{ monthTitle(pm.month) }}</b>
      <button class="btn ghost sm" @click="openMonth(shiftMonth(pm.month, 1))">▶</button>
      <button class="btn ghost sm" @click="openMonth(todayStr().slice(0, 7))">Ce mois</button>
      <select v-model="pmPerson" style="width:auto"><option value="">Tout le personnel</option><option v-for="e in pm.employees" :key="e.EmployeeID" :value="e.EmployeeID">{{ e.Name }}</option></select>
      <span class="spacer"></span>
      <template v-if="W">
        <button class="btn secondary sm" @click="fillMonth('templates')">Remplir avec les semaines types</button>
        <button class="btn secondary sm" @click="fillMonth('week')">Répéter une semaine sur le mois</button>
        <button class="btn ghost sm" @click="clearMonth">Vider le mois</button>
      </template>
      <button class="btn ghost sm" @click="exportMonth"><AppIcon name="download" :size="14" />Excel</button>
      <button class="btn ghost sm" @click="printMonth"><AppIcon name="print" :size="14" />Imprimer</button>
    </div></div>
    <PlanningPublishBar :from="pm.month + '-01'" :to="pm.days[pm.days.length - 1].date" :label="monthTitle(pm.month)" :publication="pm.publication" :dirty="pmDirty" :can-write="W" @published="openMonth(pm.month)" />
    <PlanningRequestsCard :can-write="W" />
    <div v-if="pmDirty" class="planDraft">Mois modifié, pas encore enregistré. <button class="btn primary sm" :disabled="pm.issues.some((i) => i.level === 'red')" @click="saveMonth">Enregistrer le mois</button> <button class="btn ghost sm" @click="openMonth(pm.month)">Annuler</button></div>
    <div v-if="pm.issues.length" class="card" style="margin-top:10px"><div class="cardBody"><b>À vérifier ({{ pm.issues.length }})</b>
      <div v-for="(i, k) in pm.issues.slice(0, pmAllIssues ? 999 : 6)" :key="k" :style="{ color: i.level === 'red' ? 'var(--danger)' : 'var(--warn-ink)', fontSize: '12.5px' }">{{ i.level === 'red' ? '⛔' : '⚠' }} {{ i.msg }}</div>
      <a v-if="pm.issues.length > 6" href="#" class="fHint" @click.prevent="pmAllIssues = !pmAllIssues">{{ pmAllIssues ? 'Réduire' : 'Tout voir' }}</a></div></div>
    <div class="card tScroll" style="margin-top:10px"><table class="planM">
      <thead><tr><th class="pmName">Personne</th>
        <th v-for="d in pm.days" :key="d.date" :class="{ hol: d.holiday, sun: d.dow === 7, wkStart: d.dow === 1 }" :title="d.holiday">{{ 'LMMJVSD'[d.dow - 1] }}<br>{{ Number(d.date.slice(8)) }}</th>
        <th class="num">Heures</th><th class="num">Gardes</th><th class="num">Jours</th></tr></thead>
      <tbody><tr v-for="e in pm.employees.filter((x) => !pmPerson || x.EmployeeID === pmPerson)" :key="e.EmployeeID">
        <td class="pmName"><b>{{ e.Name }}</b><br><small style="color:var(--muted)">{{ e.Position }} · {{ e.WorkHoursWeek }} h/sem.</small></td>
        <td v-for="d in pm.days" :key="d.date" class="pmCell" :class="{ hol: d.holiday, sun: d.dow === 7, wkStart: d.dow === 1, red: pmIssue(e.EmployeeID, d.date) === 'red', ocre: pmIssue(e.EmployeeID, d.date) === 'ocre' }" @click="W && editMonthCell(e, d.date)">
          <span v-if="pmLeave(e.EmployeeID, d.date)" class="pmLeave" :title="pmLeave(e.EmployeeID, d.date).Type">{{ leaveAbbr(pmLeave(e.EmployeeID, d.date)) }}</span>
          <span v-for="(r, i) in pmRows(e.EmployeeID, d.date)" :key="i" class="pmSlot" :class="{ guard: r.Guard === 'YES' }" :title="r.Start + '–' + r.End + (r.Guard === 'YES' ? ' · garde' : '') + ' · ' + r.Post">{{ shortH(r.Start) }}<br>{{ shortH(r.End) }}</span>
        </td>
        <td class="num"><b :style="{ color: pmMinutes(e.EmployeeID) > e.expected + 60 ? 'var(--warn-ink)' : pmMinutes(e.EmployeeID) < e.expected - 60 ? 'var(--muted)' : 'var(--price)' }">{{ fmtH(pmMinutes(e.EmployeeID)) }}</b><br><small style="color:var(--muted)">attendu {{ fmtH(e.expected) }}</small></td>
        <td class="num">{{ pm.rows.filter((r) => r.EmployeeID === e.EmployeeID && r.Guard === 'YES').length }}</td>
        <td class="num">{{ new Set(pm.rows.filter((r) => r.EmployeeID === e.EmployeeID).map((r) => r.Date)).size }}</td>
      </tr></tbody>
      <tfoot><tr><td class="pmName"><b>Présents</b></td><td v-for="d in pm.days" :key="d.date" class="num" :class="{ hol: d.holiday, sun: d.dow === 7 }"><small>{{ new Set(pm.rows.filter((r) => r.Date === d.date).map((r) => r.EmployeeID)).size || '' }}</small></td><td class="num"><b>{{ fmtH(pm.rows.reduce((a, r) => a + slotMin(r), 0)) }}</b></td><td class="num">{{ pm.rows.filter((r) => r.Guard === 'YES').length }}</td><td></td></tr></tfoot>
    </table></div>
    <div class="weekTotals card" style="margin-top:10px"><div class="cardBody"><b>Heures par semaine</b>
      <div class="tScroll"><table class="miniTable"><thead><tr><th>Personne</th><th v-for="w in pmWeeks" :key="w" class="num">Sem. du {{ fmtDate(w).slice(0, 5) }}</th></tr></thead>
        <tbody><tr v-for="e in pm.employees.filter((x) => !pmPerson || x.EmployeeID === pmPerson)" :key="e.EmployeeID"><td>{{ e.Name }}</td>
          <td v-for="w in pmWeeks" :key="w" class="num" :style="{ color: weekMin(e.EmployeeID, w) > e.WorkHoursWeek * 60 ? 'var(--warn-ink)' : '' }">{{ weekMin(e.EmployeeID, w) ? fmtH(weekMin(e.EmployeeID, w)) : '—' }}</td></tr></tbody></table></div>
      <p class="fHint">Les semaines au bord du mois ne comptent que les jours de ce mois. En ocre : au-delà des heures du contrat (heures supplémentaires).</p></div></div>
    <p class="fHint">Cliquez sur une case pour ajouter ou modifier un horaire. Ocre = garde ; CP = congé payé, M = maladie, A = absence. Une fin plus tôt que le début se termine le lendemain (nuit).</p>
  </template>
  <template v-if="tab === 'plan' && planView === 'week' && plan">
    <div class="card"><div class="cardBody rowFlex" style="flex-wrap:wrap;gap:8px">
      <button class="btn ghost sm" @click="loadPlan(addDays(plan.monday, -7))">◀</button>
      <b>Semaine du {{ fmtDate(plan.monday) }}</b>
      <button class="btn ghost sm" @click="loadPlan(addDays(plan.monday, 7))">▶</button>
      <span class="spacer"></span>
      <template v-if="W">
        <button class="btn secondary sm" @click="planAction('templates')">Remplir avec les semaines types</button>
        <button class="btn secondary sm" @click="planAction('copy')">Copier la semaine précédente</button>
        <button class="btn secondary sm" @click="proposePlan">Proposer un planning</button>
        <button class="btn ghost sm" @click="needsOpen = true">Besoins de la pharmacie</button>
      </template>
      <button class="btn ghost sm" @click="printPlan"><AppIcon name="print" :size="14" />Imprimer</button>
    </div></div>
    <PlanningPublishBar :from="plan.monday" :to="addDays(plan.monday, 6)" :label="'de la semaine du ' + fmtDate(plan.monday)" :publication="plan.publication" :dirty="planDirty" :can-write="W" @published="loadPlan(plan.monday)" />
    <PlanningRequestsCard :can-write="W" />
    <div v-if="planDirty" class="planDraft">Semaine modifiée, pas encore enregistrée. <button class="btn primary sm" :disabled="planIssues.some((i) => i.level === 'red')" @click="savePlan">Enregistrer la semaine</button> <button class="btn ghost sm" @click="loadPlan(plan.monday)">Annuler</button></div>
    <div v-if="planIssues.length" class="card" style="margin-top:10px"><div class="cardBody"><b>À vérifier</b>
      <div v-for="(i, k) in planIssues" :key="k" :style="{ color: i.level === 'red' ? 'var(--danger)' : 'var(--warn-ink)', fontSize: '12.5px' }">{{ i.level === 'red' ? '⛔' : '⚠' }} {{ i.msg }}</div></div></div>
    <div v-if="proposal" class="card" style="margin-top:10px"><div class="cardBody">
      <b>Planning proposé</b> · besoins {{ proposal.summary.needs }} h · contrats {{ proposal.summary.contracts }} h
      <div v-for="(u, k) in proposal.uncovered" :key="k" style="font-size:12.5px;color:var(--warn-ink)">Besoin non couvert {{ fmtDate(u.Date) }} {{ u.slot }} ({{ u.post }}, {{ u.what }}) : {{ u.reason }}</div>
      <div v-if="proposal.understood && proposal.understood.length" class="fHint" style="margin-top:6px">Pris en compte : {{ proposal.understood.join(' · ') }}<template v-if="proposal.comment"> — {{ proposal.comment }}</template></div>
      <div class="aiAsk"><label><AppIcon name="sparkle" :size="14" /> Demander un changement{{ aiOn ? ' à l\'IA' : '' }}</label>
        <div class="rowFlex" style="gap:6px"><input v-model="changeReq" type="text" placeholder="Par exemple : « Awa ne peut pas mardi », « Moussa fait la garde de samedi soir », « pas plus de 30 h pour Khady »" @keydown.enter="askChange">
          <button class="btn secondary sm" :disabled="!changeReq.trim()" @click="askChange">Refaire la proposition</button></div></div>
    </div></div>
    <div class="card tScroll" style="margin-top:10px"><table class="planT">
      <thead><tr><th>Personne</th><th v-for="d in plan.days" :key="d.date" :class="{ hol: d.holiday }">{{ dayName(d.date) }}<br><small>{{ d.date.slice(8) }}/{{ d.date.slice(5, 7) }}</small><div v-if="d.holiday" class="holTag">{{ d.holiday }}</div></th><th class="num">Heures</th></tr></thead>
      <tbody><tr v-for="e in plan.employees" :key="e.EmployeeID">
        <td><b>{{ e.Name }}</b><br><small style="color:var(--muted)">{{ e.Position }}<template v-if="e.IsPharmacist === 'YES'"> · Dr</template></small></td>
        <td v-for="d in plan.days" :key="d.date" class="cell" :class="{ red: cellIssue(e.EmployeeID, d.date) === 'red', ocre: cellIssue(e.EmployeeID, d.date) === 'ocre' }" @click="W && editCell(e, d.date)">
          <div v-if="leaveOf(e.EmployeeID, d.date)" class="leaveTag">{{ leaveOf(e.EmployeeID, d.date).Type }}<small v-if="leaveOf(e.EmployeeID, d.date).Status === 'Pending'"> (demandé)</small></div>
          <div v-for="(s, i) in cellRows(e.EmployeeID, d.date)" :key="i" class="slot" :class="{ guard: s.Guard === 'YES' }">{{ s.Start }}–{{ s.End }}</div>
        </td>
        <td class="num" :style="{ color: weekHours(e.EmployeeID) > e.WorkHoursWeek ? 'var(--warn-ink)' : '' }">{{ weekHours(e.EmployeeID) }} / {{ e.WorkHoursWeek }}</td>
      </tr></tbody>
    </table></div>
    <p class="fHint">Ocre = garde. Une fin plus tôt que le début se termine le lendemain (nuit). Un congé accordé retire tout seul les horaires de ces jours.</p>
  </template>

  <!-- ================= PRÉSENCES ================= -->
  <template v-if="tab === 'att'">
    <div class="card"><div class="cardBody rowFlex" style="gap:10px;flex-wrap:wrap;align-items:flex-end">
      <div class="field" style="margin:0"><label>Du</label><input v-model="attFrom" type="date"></div>
      <div class="field" style="margin:0"><label>Au</label><input v-model="attTo" type="date"></div>
      <button class="btn ghost sm" @click="attPreset('week')">Cette semaine</button><button class="btn ghost sm" @click="attPreset('month')">Ce mois-ci</button>
      <label class="chk"><input v-model="onlyFlag" type="checkbox"> ⚠ À vérifier</label>
      <button class="btn primary sm" @click="loadAtt">Afficher</button>
      <span class="spacer"></span>
      <button v-if="W" class="btn secondary sm" @click="addPunch()"><AppIcon name="plus" :size="14" />Ajouter un pointage</button>
      <button v-if="full" class="btn ghost sm" @click="clockOpen = true"><AppIcon name="gear" :size="14" />Cadre du pointage</button>
    </div></div>
    <p v-if="att && !att.clock.enabled" class="fHint">Pointage désactivé : un jour prévu sans pointage est « Prévu au planning », jamais « Absent ».</p>
    <template v-if="att">
      <div class="rowFlex" style="gap:8px;margin:10px 0;flex-wrap:wrap"><select v-model="attPerson" style="width:auto"><option value="">Tout le personnel</option><option v-for="r in att.rows" :key="r.EmployeeID" :value="r.EmployeeID">{{ r.Name }}</option></select>
        <button class="btn ghost sm" @click="exportAtt"><AppIcon name="download" :size="14" />Exporter</button></div>
      <div class="card"><div class="cardHead"><h3>Résumé de la période</h3></div><div class="tScroll"><table class="dt">
        <thead><tr><th>Personne</th><th class="num">Prévu</th><th class="num">Travaillé</th><th class="num">Écart</th><th class="num">Retards</th><th class="num">Absences</th><th class="num">Jours pointés</th></tr></thead>
        <tbody><tr v-for="r in att.rows.filter((x) => !attPerson || x.EmployeeID === attPerson)" :key="r.EmployeeID">
          <td><b>{{ r.Name }}</b><small style="display:block;color:var(--muted)">{{ r.Position }}</small></td><td class="num">{{ fmtH(r.planned) }}</td><td class="num">{{ fmtH(r.minutes) }}</td>
          <td class="num" :style="{ color: r.minutes - r.planned < 0 ? 'var(--danger)' : 'var(--price)' }">{{ (r.minutes - r.planned < 0 ? '−' : '+') + fmtH(Math.abs(r.minutes - r.planned)) }}</td>
          <td class="num">{{ r.lateDays ? r.lateDays + ' (' + r.late + ' min)' : '—' }}</td><td class="num">{{ r.absent || '—' }}</td><td class="num">{{ r.daysPresent }}</td></tr></tbody></table></div></div>
      <div class="card" style="margin-top:10px"><div class="cardHead"><h3>{{ onlyFlag ? 'Pointages à vérifier' : 'Jour par jour' }}</h3></div><div class="tScroll"><table class="dt">
        <thead><tr><th>Jour</th><th>Personne</th><th>Prévu</th><th>Pointages</th><th class="num">Heures</th><th>État</th></tr></thead>
        <tbody><tr v-for="x in attDays" :key="x.r.EmployeeID + x.d.date">
          <td>{{ fmtDate(x.d.date) }}</td><td><b>{{ x.r.Name }}</b></td><td style="color:var(--muted)">{{ x.d.plan.join(', ') || '—' }}</td>
          <td><span v-for="p in x.d.punches" :key="p.id" class="pill" :class="{ ok: p.kind === 'in', warn: p.flag && !p.verified }" style="margin:1px;cursor:pointer" :title="(p.source || '') + (p.flag ? ' · ' + p.flag : '') + (p.edit ? ' · ✎ ' + p.edit : '')" @click="W && punchDlg(p)">{{ p.kind === 'in' ? '↘' : '↗' }} {{ p.time }}{{ p.source === 'phone' ? ' 📱' : '' }}</span>
            <span v-if="!x.d.punches.length">—</span>
            <div v-for="p in x.d.punches.filter((y) => y.flag && !y.verified)" :key="'f' + p.id" style="font-size:11.5px;color:var(--warn-ink)">⚠ {{ p.flag }} <a v-if="W" href="#" @click.prevent="verify(p)">Marquer vérifié</a></div></td>
          <td class="num">{{ x.d.minutes ? fmtH(x.d.minutes) : '—' }}</td><td><span class="pill" :class="stateCls(x.d.state)">{{ x.d.state }}</span></td></tr>
          <tr v-if="!attDays.length"><td colspan="6"><div class="empty">Rien sur la période.</div></td></tr></tbody></table></div></div>
    </template>
  </template>

  <!-- ================= CONGÉS ET ABSENCES ================= -->
  <template v-if="tab === 'leave'">
    <div class="tabs sub"><button v-for="(l, k) in LTABS" :key="k" :class="{ on: ltab === k }" @click="ltab = k; loadLeaveTab()">{{ l }}</button>
      <span class="spacer"></span><button v-if="W" class="btn primary sm" @click="newLeave"><AppIcon name="plus" :size="14" />Enregistrer un congé ou une absence</button></div>
    <template v-if="ltab === 'pending' || ltab === 'all'">
      <div v-if="ltab === 'pending' && balances && balances.rows.some((b) => b.ToTake)" class="planDraft">À faire prendre : {{ balances.rows.filter((b) => b.ToTake).map((b) => b.Name + ' (' + b.Balance + ' j)').join(', ') }}</div>
      <DataTable v-if="leaves" :rows="ltab === 'pending' ? leaves.filter((l) => l.Status === 'Pending') : leaves" :columns="leaveCols" export-name="Conges" empty-icon="clock" :empty-text="ltab === 'pending' ? 'Aucune demande à traiter.' : 'Aucun congé.'">
        <template #cell-Status="{ row }"><span class="pill" :class="{ ok: row.Status === 'Approved', warn: row.Status === 'Pending', bad: row.Status === 'Rejected' }">{{ LS[row.Status] || row.Status }}</span></template>
        <template #cell-BalanceAfter="{ value }"><span v-if="value !== null" :style="{ color: value < 0 ? 'var(--warn-ink)' : '' }">{{ value }} j</span></template>
        <template #actions="{ row }">
          <template v-if="W && row.Status === 'Pending'"><button class="btn primary sm" @click="decide(row, true)">Accorder</button><button class="btn ghost sm" @click="decide(row, false)">Refuser</button></template>
          <button v-if="W && ['Approved', 'Rejected'].includes(row.Status)" class="rowBtn" title="Informer via WhatsApp" @click="waInform('/hr/leaves/' + row.LeaveID + '/whatsapp')"><AppIcon name="whatsapp" :size="14" /></button>
          <button v-if="W && row.Status === 'Approved'" class="rowBtn del" title="Annuler" @click="cancelLeave(row)"><AppIcon name="trash" :size="14" /></button>
        </template>
      </DataTable>
    </template>
    <template v-if="ltab === 'bal' && balances">
      <div class="rowFlex" style="margin-bottom:8px"><span>Signaler à partir de</span><input v-model.number="balances.threshold" type="number" style="width:70px"><span>jours</span><button v-if="W" class="btn ghost sm" @click="saveThreshold">OK</button></div>
      <table class="miniTable card"><thead><tr><th>Personne</th><th class="num">Acquis</th><th class="num">Pris / accordés</th><th class="num">Demandés</th><th class="num">Solde</th><th></th></tr></thead>
        <tbody><tr v-for="b in balances.rows" :key="b.EmployeeID"><td>{{ b.Name }}</td><td class="num">{{ b.Acquired ?? '—' }}</td><td class="num">{{ b.Taken }}</td><td class="num">{{ b.Asked }}</td><td class="num"><b>{{ b.Balance ?? '—' }}</b></td><td><span v-if="b.ToTake" class="pill warn">À faire prendre</span></td></tr></tbody></table>
    </template>
    <template v-if="ltab === 'hol' && hols">
      <div class="rowFlex" style="margin-bottom:8px;gap:8px"><button class="btn ghost sm" @click="loadHol(holYear - 1)">◀</button><b>{{ holYear }}</b><button class="btn ghost sm" @click="loadHol(holYear + 1)">▶</button><span class="spacer"></span><button v-if="W" class="btn secondary sm" @click="addHoliday">Ajouter un jour férié</button></div>
      <div class="holWrap">
        <div class="calYear"><div v-for="mo in 12" :key="mo" class="calMonth"><b>{{ MONTHS_FR[mo - 1] }}</b>
          <div class="calGrid"><span v-for="dn in ['L', 'M', 'M', 'J', 'V', 'S', 'D']" :key="dn + Math.random()" class="dn">{{ dn }}</span>
            <span v-for="c in monthCells(holYear, mo)" :key="c.key" class="cd" :class="[c.kind, { today: c.date === todayStr(), sun: c.sun }]" :title="c.title">{{ c.day }}</span></div></div></div>
        <div class="calSide"><div class="calLeg"><span class="cd legal">1</span> Selon la loi · <span class="cd announced">1</span> Annoncée · <span class="cd pending">1</span> Date prévue</div>
          <b>Prochains jours fériés</b>
          <div v-for="h in upcomingHols" :key="'u' + h.Date" class="tRow"><span class="tl"><b>{{ h.Name }}</b><br><small>{{ fmtDate(h.Date) }} · {{ daysTo(h.Date) === 0 ? 'aujourd\'hui' : daysTo(h.Date) === 1 ? 'demain' : 'dans ' + daysTo(h.Date) + ' jours' }}</small></span></div>
          <template v-if="hols.some((h) => h.Status === 'pending')"><b style="display:block;margin-top:10px">Fêtes lunaires pas encore annoncées</b>
            <small class="fHint">Elles comptent comme fériées dès que leur date est annoncée (calendrier publié des jours fériés du Sénégal).</small></template>
        </div>
      </div>
      <table class="miniTable card"><tbody><tr v-for="h in hols" :key="h.Date + h.Name" :style="{ opacity: h.Status === 'discarded' ? .5 : 1 }">
        <td style="width:120px"><b>{{ fmtDate(h.Date) }}</b></td><td>{{ h.Name }}</td>
        <td><span class="pill" :class="{ ok: h.Kind === 'legal' && h.Status === 'confirmed', warn: h.Status === 'pending' }" :style="h.Status === 'pending' ? 'border:1px dashed var(--warn-ink)' : ''">{{ h.Status === 'pending' ? 'Fête lunaire à confirmer' : h.Status === 'discarded' ? 'Écarté' : h.Kind === 'legal' ? 'Fixé par la loi' : 'Annoncé' }}</span></td>
        <td><template v-if="W"><button v-if="h.Status === 'pending'" class="btn ghost sm" @click="holAction(h, 'confirm')">Confirmer</button><button v-if="h.Status === 'pending'" class="btn ghost sm" @click="holAction(h, 'other')">Autre date</button>
          <button v-if="h.Status === 'confirmed' && h.Kind !== 'legal'" class="btn ghost sm" @click="holAction(h, 'discard')">Écarter</button><button v-if="h.Status === 'discarded'" class="btn ghost sm" @click="holAction(h, 'restore')">Rétablir</button></template></td></tr></tbody></table>
    </template>
  </template>

  <!-- ================= PAIE ET AVANCES ================= -->
  <template v-if="tab === 'pay'">
    <div class="tabs sub"><button v-for="(l, k) in PTABS" :key="k" :class="{ on: ptab === k }" @click="ptab = k; loadPayTab()">{{ l }}</button></div>
    <template v-if="ptab === 'month'">
      <template v-if="!run">
        <button v-if="full" class="btn primary" style="margin-bottom:10px" @click="newRun"><AppIcon name="plus" :size="15" />Préparer la paie du mois</button>
        <DataTable v-if="runs" :rows="runs" :columns="runCols" export-name="Paies" empty-icon="wallet" empty-text="Aucune paie.">
          <template #cell-Period="{ value }"><b>{{ periodLabel(value) }}</b></template>
          <template #cell-Status="{ value }"><span class="pill" :class="{ warn: value === 'Draft', ok: value === 'Paid' }">{{ RS[value] }}</span></template>
          <template #cell-TotalGross="{ value }">{{ m(value) }}</template><template #cell-TotalNet="{ value }"><b>{{ m(value) }}</b></template><template #cell-TotalEmployer="{ value }">{{ m(value) }}</template>
          <template #actions="{ row }"><button class="btn secondary sm" @click="openRun(row.RunID)">Ouvrir</button></template>
        </DataTable>
      </template>
      <template v-else>
        <div v-if="run.recurringSalaryWarning" class="planDraft">La charge récurrente « {{ run.recurringSalaryWarning }} » existe encore dans Finances : arrêtez-la, sinon les salaires compteront deux fois.</div>
        <div v-if="run.run.Status === 'Draft' && !full" class="planDraft">Les montants peuvent encore changer tant que le propriétaire n'a pas validé la paie.</div>
        <div class="card"><div class="cardBody rowFlex" style="flex-wrap:wrap;gap:8px">
          <button class="btn ghost sm" @click="run = null; loadRuns()">◀ Toutes les paies</button>
          <h3 style="margin:0 8px">Paie de {{ periodLabel(run.run.Period) }}</h3>
          <span class="pill" :class="{ warn: run.run.Status === 'Draft', ok: run.run.Status === 'Paid' }">{{ RS[run.run.Status] }}</span>
          <span class="spacer"></span>
          <template v-if="full">
            <button v-if="run.run.Status === 'Draft'" class="btn secondary sm" @click="act('recompute', 'Bulletins recalculés d\'après les fiches.')"><AppIcon name="refresh" :size="14" />Recalculer d'après les fiches</button>
            <button v-if="run.run.Status === 'Draft'" class="btn primary sm" @click="validateRun"><AppIcon name="check" :size="14" />Valider la paie</button>
            <button v-if="run.run.Status !== 'Draft'" class="btn primary sm" @click="paySalaries()"><AppIcon name="wallet" :size="14" />Payer les salaires</button>
            <button v-if="run.run.Status !== 'Draft'" class="btn ghost sm" @click="reopenRun">Rouvrir</button>
            <button v-if="run.run.Status === 'Draft'" class="btn ghost sm" style="color:var(--danger)" @click="delRun">Supprimer</button>
          </template>
          <button class="btn secondary sm" @click="printAll"><AppIcon name="print" :size="14" />Imprimer les bulletins</button>
        </div></div>
        <div class="kpiGrid" style="margin-top:12px">
          <div class="kpi"><span>Salaires bruts</span><b>{{ m(run.run.TotalGross) }}</b><small>{{ run.slips.length }} bulletin(s)</small></div>
          <div class="kpi"><span>Net à payer</span><b>{{ m(run.run.TotalNet) }}</b></div>
          <div class="kpi"><span>Coût employeur</span><b>{{ m(run.run.TotalEmployer) }}</b><small>la charge du mois dans Finances</small></div>
        </div>
        <div class="card tScroll"><table class="miniTable">
          <thead><tr><th>Bulletin</th><th class="num">Brut</th><th class="num">Cotis.</th><th class="num">Impôts</th><th class="num">Retenues</th><th class="num">Net à payer</th><th>Paiement</th><th></th></tr></thead>
          <tbody><tr v-for="s in run.slips" :key="s.SlipID">
            <td><b>{{ s.EmployeeName }}</b> <small style="color:var(--muted)">{{ s.result.contract }}</small><div v-for="w in s.result.warnings" :key="w" style="color:var(--warn-ink);font-size:11.5px">⚠ {{ w }}</div>
              <div style="font-size:11.5px;color:var(--muted)"><template v-if="s.vars.prorata < 1">{{ Math.round(s.vars.prorata * 100) }} % du mois · </template><template v-if="s.vars.absenceDays">{{ s.vars.absenceDays }} j non payés · </template><template v-if="s.vars.advance">avance {{ m(s.vars.advance) }} · </template><template v-if="(s.vars.guardBonuses || []).length">primes de garde · </template><template v-if="s.Note">note</template></div></td>
            <td class="num">{{ m(s.result.gross) }}</td><td class="num">{{ m(s.result.employeeSocial) }}</td><td class="num">{{ m(s.result.taxes) }}</td><td class="num">{{ m(s.result.deductions) }}</td>
            <td class="num"><b>{{ m(s.result.netToPay) }}</b></td>
            <td><span v-if="run.run.Status !== 'Draft'" class="pill" :class="{ ok: s.PaidStatus === 'Payé', warn: s.PaidStatus !== 'Payé' }">{{ s.PaidStatus }}</span></td>
            <td><div class="rowBtns">
              <button v-if="full && run.run.Status === 'Draft'" class="rowBtn" title="Éléments du mois" @click="editVars(s)"><AppIcon name="edit" :size="14" /></button>
              <button v-if="full && run.run.Status !== 'Draft' && s.PaidStatus !== 'Payé'" class="rowBtn" title="Enregistrer le paiement" @click="paySalaries(s)"><AppIcon name="wallet" :size="14" /></button>
              <button v-if="full && run.run.Status !== 'Draft'" class="rowBtn" title="Informer via WhatsApp : bulletin disponible" @click="waInform('/hr/slips/' + s.SlipID + '/whatsapp')"><AppIcon name="whatsapp" :size="14" /></button>
              <button class="rowBtn" title="Bulletin" @click="printSlip(s)"><AppIcon name="print" :size="14" /></button></div></td>
          </tr></tbody>
        </table></div>
        <div v-if="run.organisms.length" class="card" style="margin-top:12px"><div class="cardHead"><h3>Cotisations et impôts du mois</h3></div><div class="cardBody">
          <table class="miniTable"><thead><tr><th>Organisme</th><th class="num">Dû</th><th class="num">Payé</th><th class="num">Reste</th><th></th></tr></thead>
            <tbody><tr v-for="o in run.organisms" :key="o.organism"><td><b>{{ o.organism }}</b><small v-if="o.organism === 'DGID'" style="color:var(--muted)"> IR, TRIMF, CFCE, BRS</small></td><td class="num">{{ m(o.due) }}</td><td class="num">{{ m(o.paid) }}</td><td class="num"><b>{{ m(o.rest) }}</b></td>
              <td><button v-if="full && o.rest > 0" class="btn ghost sm" @click="payOrg(o)">Enregistrer le paiement</button></td></tr></tbody></table>
          <p class="fHint">IPRES et CSS avant le 15 du mois suivant (chaque trimestre sous 20 salariés) ; IPM selon votre IPM ; DGID avant le 15 avec la VRS et la BRS. Indicatif : votre comptable et les organismes font foi.</p>
        </div></div>
        <div v-if="run.payments.length" class="card" style="margin-top:12px"><div class="cardHead"><h3>Paiements du mois</h3></div><div class="tScroll"><table class="miniTable"><tbody>
          <tr v-for="p in run.payments" :key="p.PayID" :style="{ opacity: p.Cancelled === 'YES' ? .5 : 1 }"><td>{{ fmtDate(p.Date) }}</td><td>{{ p.Kind === 'salary' ? 'Salaire ' + (run.slips.find((s) => s.SlipID === p.SlipID) || {}).EmployeeName : p.Organism }}</td><td class="num">{{ m(p.Amount) }}</td><td>{{ p.Reference }}</td>
            <td><span v-if="p.Cancelled === 'YES'" class="pill">Annulé : {{ p.CancelReason }}</span><button v-else-if="full" class="btn ghost sm" @click="cancelPay(p)">Annuler</button></td></tr></tbody></table></div></div>
      </template>
    </template>
    <template v-if="ptab === 'adv'">
      <button class="btn primary" style="margin-bottom:10px" @click="newAdvance"><AppIcon name="plus" :size="15" />Verser une avance</button>
      <DataTable v-if="advances" :rows="advances" :columns="advCols" export-name="Avances" empty-icon="wallet">
        <template #cell-Amount="{ value }"><b>{{ m(value) }}</b></template>
        <template #cell-Status="{ row }"><span class="pill" :class="{ warn: row.Status === 'Requested', ok: row.Status === 'Paid' }">{{ AS[row.Status] }}{{ row.SlipID ? ' · retenue' : '' }}</span></template>
        <template #actions="{ row }">
          <template v-if="row.Status === 'Requested'"><button class="btn primary sm" @click="payAdv(row)">Verser</button><button class="btn ghost sm" @click="refuseAdv(row)">Refuser</button></template>
          <button v-if="row.Status === 'Paid'" class="rowBtn" title="Informer via WhatsApp" @click="waInform('/hr/advances/' + row.AdvID + '/whatsapp')"><AppIcon name="whatsapp" :size="14" /></button>
          <button v-if="row.Status === 'Paid'" class="btn ghost sm" @click="cancelAdv(row)">Annuler</button>
        </template>
      </DataTable>
    </template>
    <template v-if="ptab === 'sav' && sav">
      <table class="miniTable card"><thead><tr><th>Personne</th><th class="num">Retenue / mois</th><th class="num">Solde</th><th></th></tr></thead>
        <tbody><tr v-for="x in sav.rows" :key="x.EmployeeID"><td>{{ x.Name }}</td><td class="num">{{ m(x.Monthly) }}</td><td class="num"><b>{{ m(x.Balance) }}</b></td><td><button v-if="x.Balance > 0" class="btn ghost sm" @click="giveSav(x)">Remettre</button></td></tr>
          <tr v-if="!sav.rows.length"><td colspan="4"><div class="empty">Aucune épargne : réglez « Épargne retenue chaque mois » dans la fiche.</div></td></tr></tbody></table>
      <h4>Dépôts et remises</h4>
      <table class="miniTable card"><tbody><tr v-for="x in sav.moves" :key="x.SavID" :style="{ opacity: x.Cancelled === 'YES' ? .5 : 1 }"><td>{{ fmtDate(x.Date) }}</td><td>{{ x.Name }}</td><td>{{ x.Kind === 'deposit' ? 'Dépôt (paie)' : 'Remise' }}</td><td class="num">{{ m(x.Amount) }}</td>
        <td><button v-if="x.Kind === 'withdraw' && x.Cancelled !== 'YES'" class="btn ghost sm" @click="cancelSav(x)">Annuler</button><span v-if="x.Cancelled === 'YES'">annulé</span></td></tr></tbody></table>
    </template>
    <template v-if="ptab === 'decl'">
      <div class="rowFlex" style="margin-bottom:10px"><select v-model="declRun" @change="loadDecl"><option value="">Choisir un mois validé</option><option v-for="r0 in (runs || []).filter((x) => x.Status !== 'Draft')" :key="r0.RunID" :value="r0.RunID">{{ periodLabel(r0.Period) }}</option></select></div>
      <div v-if="decl" class="stGrid">
        <div class="card"><div class="cardHead"><h3>VRS : retenues sur salaires</h3></div><div class="cardBody"><table class="miniTable"><tbody><tr v-for="l in decl.vrs" :key="l.line"><td style="width:50px">{{ l.line }}</td><td>{{ l.label }}</td><td class="num"><b>{{ l.count ? l.value : fmtNum(Math.round(l.value)) }}</b></td></tr></tbody></table></div></div>
        <div class="card"><div class="cardHead"><h3>BRS : prestations</h3></div><div class="cardBody"><table class="miniTable"><tbody><tr v-for="l in decl.brsLines" :key="l.line"><td style="width:50px">{{ l.line }}</td><td>{{ l.label }}</td><td class="num"><b>{{ l.count || l.text ? l.value : fmtNum(Math.round(l.value)) }}</b></td></tr></tbody></table></div></div>
      </div>
      <p class="fHint">Lignes à reporter dans e-tax (DGID) avant le 15 du mois suivant. IGS Pharma ne dépose rien et ne produit pas les fichiers IPRES / CSS.</p>
    </template>
    <template v-if="ptab === 'params' && params">
      <div class="card"><div class="cardBody">
        <p class="fHint" style="margin-top:0">Valeurs proposées par défaut, à faire vérifier par votre comptable. Un bulletin garde les taux avec lesquels il a été calculé.</p>
        <div class="fGrid">
          <div class="field"><label>IPRES général salarié / employeur (%) · plafond</label><div class="rowFlex"><input v-model.number="params.ipresRate.employee" type="number" step="0.1"><input v-model.number="params.ipresRate.employer" type="number" step="0.1"><input v-model.number="params.ipresCap" type="number"></div></div>
          <div class="field"><label>IPRES cadres salarié / employeur (%) · plafond</label><div class="rowFlex"><input v-model.number="params.ipresCadreRate.employee" type="number" step="0.1"><input v-model.number="params.ipresCadreRate.employer" type="number" step="0.1"><input v-model.number="params.ipresCadreCap" type="number"></div></div>
          <div class="field"><label>CSS prestations familiales · accidents du travail (%) · plafond</label><div class="rowFlex"><input v-model.number="params.cssFamilyRate" type="number" step="0.1"><input v-model.number="params.cssAtRate" type="number" step="0.1"><input v-model.number="params.cssCap" type="number"></div></div>
          <div class="field"><label>IPM salarié / employeur (%) · plafond</label><div class="rowFlex"><input v-model.number="params.ipmRate.employee" type="number" step="0.1"><input v-model.number="params.ipmRate.employer" type="number" step="0.1"><input v-model.number="params.ipmCap" type="number"></div></div>
          <div class="field"><label>CFCE (%) · BRS prestations (%)</label><div class="rowFlex"><input v-model.number="params.cfceRate" type="number" step="0.1"><input v-model.number="params.brsRate" type="number" step="0.1"></div></div>
          <div class="field"><label>Abattement IR (%) · plafond annuel</label><div class="rowFlex"><input v-model.number="params.abatementRate" type="number"><input v-model.number="params.abatementCap" type="number"></div></div>
          <div class="field"><label>Transport exonéré / mois · transport d'une nouvelle fiche</label><div class="rowFlex"><input v-model.number="params.transportExempt" type="number"><input v-model.number="params.defaultTransport" type="number"></div></div>
          <div class="field"><label>Jour d'absence = salaire ÷</label><select v-model.number="params.absenceDivisor"><option :value="26">26 (jours ouvrables)</option><option :value="30">30 (jours calendaires)</option></select></div>
          <div class="field"><label>Congés acquis par mois</label><input v-model.number="params.leaveDaysPerMonth" type="number" step="0.5"></div>
          <div class="field"><label>Ancienneté : dès N ans · % · + %/an · max %</label><div class="rowFlex"><input v-model.number="params.seniority.startYears" type="number"><input v-model.number="params.seniority.startRate" type="number"><input v-model.number="params.seniority.stepRate" type="number"><input v-model.number="params.seniority.maxRate" type="number"></div></div>
          <div class="field"><label>Heures sup. majorations (%)</label><div class="rowFlex"><input v-model.number="params.overtime.h15" type="number"><input v-model.number="params.overtime.h40" type="number"><input v-model.number="params.overtime.h60" type="number"><input v-model.number="params.overtime.h100" type="number"></div></div>
          <div class="field"><label>SMIG mensuel (contrôle)</label><input v-model.number="params.smig" type="number"></div>
        </div>
        <h4>Gardes et jours fériés travaillés</h4>
        <label class="chk"><input v-model="params.guardBonuses.enabled" type="checkbox"> Ajouter chaque mois des primes fixes d'après le planning</label>
        <div v-if="params.guardBonuses.enabled" class="fGrid" style="margin-top:6px">
          <div class="field"><label>Dimanche (agent / stagiaire)</label><div class="rowFlex"><input v-model.number="params.guardBonuses.sundayAgent" type="number"><input v-model.number="params.guardBonuses.sundayIntern" type="number"></div></div>
          <div class="field"><label>Nuit de garde</label><input v-model.number="params.guardBonuses.night" type="number"></div>
          <div class="field"><label>Achats de nuit / semaine</label><input v-model.number="params.guardBonuses.nightPurchases" type="number"></div>
          <div class="field"><label>Jour férié travaillé</label><input v-model.number="params.guardBonuses.holiday" type="number"></div>
          <div class="field"><label>Primes de garde imposables</label><select v-model="params.guardBonuses.taxable"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
        </div>
        <h4>Barème IR annuel</h4>
        <div class="rowFlex" style="flex-wrap:wrap;gap:6px"><span v-for="(b, i) in params.irBrackets" :key="i" class="pill">{{ b[0] === null ? 'au-delà' : '≤ ' + fmtNum(b[0]) }} : <input v-model.number="b[1]" type="number" style="width:52px;padding:2px 4px"> %</span></div>
        <h4>TRIMF (montant annuel)</h4>
        <div class="rowFlex" style="flex-wrap:wrap;gap:6px"><span v-for="(b, i) in params.trimf" :key="i" class="pill">{{ b[0] === null ? 'au-delà' : '≤ ' + fmtNum(b[0]) }} : <input v-model.number="b[1]" type="number" style="width:70px;padding:2px 4px"></span></div>
        <div class="rowFlex" style="margin-top:14px;gap:8px"><button class="btn primary" @click="saveParams"><AppIcon name="check" :size="15" />Enregistrer</button><button class="btn ghost" @click="resetParams">Valeurs par défaut</button></div>
      </div></div>
    </template>
    <template v-if="ptab === 'sim' && simR">
      <div class="stGrid">
        <div class="card"><div class="cardBody fGrid">
          <div class="field"><label>Contrat</label><select v-model="sim.ContractType" @change="simulate"><option v-for="c in contracts" :key="c">{{ c }}</option></select></div>
          <div class="field"><label>Salaire de base</label><input v-model.number="sim.BaseSalary" type="number" @input="simulate"></div>
          <div class="field"><label>Transport</label><input v-model.number="sim.TransportAllowance" type="number" @input="simulate"></div>
          <div class="field"><label>Situation</label><select v-model="sim.MaritalStatus" @change="simulate"><option v-for="x in MARITAL" :key="x">{{ x }}</option></select></div>
          <div class="field"><label>Enfants</label><input v-model.number="sim.Children" type="number" @input="simulate"></div>
          <div class="field"><label>Cadre</label><select v-model="sim.IsCadre" @change="simulate"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
        </div></div>
        <div class="card"><div class="cardBody"><div class="kpiGrid"><div class="kpi"><span>Brut</span><b>{{ m(simR.gross) }}</b></div><div class="kpi"><span>Net</span><b>{{ m(simR.net) }}</b></div><div class="kpi"><span>Coût employeur</span><b>{{ m(simR.employerCost) }}</b></div></div>
          <table class="miniTable"><tbody><tr v-for="(l, i) in simR.lines" :key="i"><td>{{ l.label }}</td><td class="num">{{ l.gain ? fmtNum(l.gain) : '' }}</td><td class="num">{{ l.retenue ? '−' + fmtNum(l.retenue) : '' }}</td><td class="num" style="color:var(--muted)">{{ l.employer ? fmtNum(l.employer) : '' }}</td></tr></tbody></table></div></div>
      </div>
    </template>
  </template>

  <!-- ================= FICHE ================= -->
  <AppModal v-if="emp" :title="emp.EmployeeID ? emp.FirstName + ' ' + emp.LastName : 'Nouvelle fiche'" icon="users" sticky @close="emp = null">
    <h4 class="sec">Identité</h4>
    <div class="fGrid">
      <div class="field"><label>Prénom *</label><input v-model="emp.FirstName"></div><div class="field"><label>Nom *</label><input v-model="emp.LastName"></div>
      <div class="field"><label>Poste (sur le bulletin)</label><ComboBox v-model="emp.Position" :options="['Pharmacien titulaire', 'Pharmacien assistant', 'Préparateur', 'Vendeur(se)', 'Caissier(ère)', 'Magasinier', 'Livreur', 'Gardien', 'Femme de ménage', 'Comptable']" /></div>
      <div class="field"><label>Docteur en pharmacie</label><select v-model="emp.IsPharmacist"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
      <div class="field"><label>Postes au planning</label><div class="rowFlex" style="flex-wrap:wrap;gap:8px"><label v-for="p in ['Officine', 'Gardiennage', 'Entretien', 'Livraison']" :key="p" class="chk"><input v-model="emp.PlanningPosts" type="checkbox" :value="p"> {{ p }}</label></div></div>
      <div class="field"><label>Sexe</label><select v-model="emp.Gender"><option value="">—</option><option value="F">Femme</option><option value="M">Homme</option></select></div>
      <div class="field"><label>Date de naissance</label><input v-model="emp.BirthDate" type="date"></div>
      <div class="field"><label>Lieu de naissance</label><input v-model="emp.BirthPlace"></div>
      <div class="field"><label>Nationalité</label><input v-model="emp.Nationality" placeholder="Sénégalaise"></div>
      <div class="field"><label>N° CNI / passeport</label><input v-model="emp.IdNumber"></div>
      <div class="field full"><label>Adresse</label><input v-model="emp.Address"></div>
      <div class="field"><label>Diplôme / qualification</label><input v-model="emp.Qualification" placeholder="Docteur en pharmacie, BEP…"></div>
      <div v-if="emp.IsPharmacist === 'YES'" class="field"><label>N° d'inscription à l'Ordre</label><input v-model="emp.OrdreNo"></div>
      <div class="field"><label>Personne à prévenir</label><input v-model="emp.EmergencyContact" placeholder="Nom et téléphone"></div>
      <div class="field"><label>Téléphone (WhatsApp)</label><input v-model="emp.Phone" placeholder="77 123 45 67"></div>
      <div class="field"><label>E-mail (planning, congés, bulletins)</label><input v-model="emp.Email" type="email" placeholder="prenom.nom@exemple.sn"></div>
      <div class="field"><label>Prévenir par</label><div class="rowFlex" style="gap:14px;flex-wrap:wrap">
        <label class="chk"><input type="checkbox" :checked="emp.NotifyEmail !== 'NO'" @change="emp.NotifyEmail = $event.target.checked ? 'YES' : 'NO'"> Mail automatique</label>
        <label class="chk"><input type="checkbox" :checked="emp.NotifyWhatsapp !== 'NO'" @change="emp.NotifyWhatsapp = $event.target.checked ? 'YES' : 'NO'"> WhatsApp</label></div></div>
      <div class="field"><label>Situation de famille</label><select v-model="emp.MaritalStatus"><option v-for="x in MARITAL" :key="x">{{ x }}</option></select></div>
      <div class="field"><label>Enfants à charge</label><input v-model.number="emp.Children" type="number" min="0"></div>
      <div v-if="emp.MaritalStatus === 'Marié(e)'" class="field"><label>Conjoint avec revenus</label><select v-model="emp.SpouseWorks"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
      <div class="field"><label>Nationalité étrangère</label><select v-model="emp.Foreign"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
    </div>
    <h4 class="sec">Contrat et semaine type</h4>
    <div class="fGrid">
      <div class="field"><label>Type de contrat</label><select v-model="emp.ContractType"><option v-for="c in contracts" :key="c">{{ c }}</option></select></div>
      <div class="field"><label>Catégorie</label><select v-model="emp.EmpCategory"><option>Employé</option><option>Agent de maîtrise</option><option>Cadre</option></select></div>
      <div class="field"><label>Date d'entrée</label><input v-model="emp.HireDate" type="date"></div>
      <div class="field"><label>Fin de la période d'essai</label><input v-model="emp.TrialEnd" type="date"><div class="fHint">Proposée : 1, 2 ou 3 mois selon la catégorie</div></div>
      <div v-if="emp.ContractType !== 'CDI'" class="field"><label>Fin du contrat</label><input v-model="emp.ContractEnd" type="date"></div>
      <div class="field"><label>Heures par semaine</label><input v-model.number="emp.WorkHoursWeek" type="number"></div>
      <div class="field"><label>N° IPRES · N° CSS</label><div class="rowFlex"><input v-model="emp.IpresNo"><input v-model="emp.CssNo"></div></div>
      <div class="field full"><label>Semaine type (horaires habituels ; vide = repos)</label>
        <div class="wkGrid"><div v-for="d in 7" :key="d" class="wkDay"><b>{{ DAYS[d - 1] }}</b><input v-model="tpl[d].s" type="time"><input v-model="tpl[d].e" type="time"></div></div></div>
    </div>
    <template v-if="full">
      <h4 class="sec">Comptes liés et paie</h4>
      <div class="fGrid">
        <div class="field"><label>Compte IGS Pharma (son « Mon espace »)</label><select v-model="emp.UserID"><option value="">Aucun</option><option v-for="u in users" :key="u.UserID" :value="u.UserID">{{ u.Name || u.Username }} ({{ u.Username }})</option></select></div>
        <div class="field"><label>Crédit du personnel (fiche patient)</label><select v-model="emp.StaffCustomerID"><option value="">Aucune</option><option v-for="c in staffCustomers" :key="c.CustomerID" :value="c.CustomerID">{{ c.CustomerName }}</option></select></div>
        <div class="field"><label>Congés repris, à la date d'entrée (j)</label><input v-model.number="emp.LeaveDaysTaken0" type="number" step="0.5"></div>
        <div class="field"><label>Salaire de base mensuel *</label><input v-model.number="emp.BaseSalary" type="number"></div>
        <div class="field"><label>Minimum de la catégorie (base ancienneté)</label><input v-model.number="emp.MinCategorySalary" type="number" placeholder="vide : salaire de base"></div>
        <div class="field"><label>Sursalaire · logement</label><div class="rowFlex"><input v-model.number="emp.Sursalaire" type="number"><input v-model.number="emp.HousingAllowance" type="number"></div></div>
        <div class="field"><label>Indemnité de transport</label><input v-model.number="emp.TransportAllowance" type="number"></div>
        <div class="field"><label>Parts fiscales</label><input v-model.number="emp.Parts" type="number" step="0.5" placeholder="vide : calculées"></div>
        <div class="field"><label>Payé par · numéro / RIB</label><div class="rowFlex"><select v-model="emp.PaymentMethod"><option>Espèces</option><option>Virement</option><option>Wave</option><option>Orange Money</option></select><input v-model="emp.PaymentAccount"></div></div>
        <div class="field"><label>Affilié(e) à l'IPM</label><select v-model="emp.IpmMember"><option value="YES">Oui</option><option value="NO">Non</option></select></div>
        <div class="field"><label>Épargne retenue chaque mois</label><input v-model.number="emp.SavingsMonthly" type="number"></div>
        <div class="field full"><label>Primes et indemnités fixes</label>
          <div v-for="(o, i) in emp.OtherAllowances" :key="i" class="rowFlex" style="margin-bottom:5px"><input v-model="o.label" placeholder="Prime de caisse..."><input v-model.number="o.amount" type="number" style="max-width:120px"><select v-model="o.taxable" style="max-width:140px"><option value="YES">imposable</option><option value="NO">non imposable</option></select><button class="rowBtn del" @click="emp.OtherAllowances.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></div>
          <button class="btn ghost sm" @click="emp.OtherAllowances.push({ label: '', amount: '', taxable: 'YES' })"><AppIcon name="plus" :size="13" />Ajouter</button></div>
      </div>
    </template>
    <template #footer><button class="btn primary" @click="saveEmp"><AppIcon name="check" :size="15" />Enregistrer</button></template>
  </AppModal>

  <!-- documents -->
  <AppModal v-if="docs" :title="'Documents · ' + docs.Name" icon="bill" @close="docs = null">
    <div v-for="(d, i) in docs.Documents" :key="i" class="rowFlex" style="margin-bottom:6px"><a :href="assetUrl(d.url)" target="_blank" rel="noopener">{{ d.name }}</a><small style="color:var(--muted)">{{ fmtDate(d.date) }}</small><button class="rowBtn del" @click="delDoc(i)"><AppIcon name="trash" :size="13" /></button></div>
    <div v-if="!docs.Documents.length" class="empty">Aucun document.</div>
    <button class="btn secondary" @click="docEl.click()"><AppIcon name="upload" :size="15" />Ajouter (PDF ou photo, 3 Mo)</button>
    <input ref="docEl" type="file" accept="image/*,.pdf" style="display:none" @change="uploadDoc">
  </AppModal>

  <!-- besoins -->
  <AppModal v-if="needsOpen && plan" title="Besoins de la pharmacie" icon="list" sticky @close="needsOpen = false">
    <table class="miniTable"><thead><tr><th>Jour</th><th>Début</th><th>Fin</th><th>Poste</th><th>Pers.</th><th>dont Dr</th><th>Garde</th><th></th></tr></thead>
      <tbody><tr v-for="(n, i) in plan.needs" :key="i"><td><select v-model.number="n.day"><option v-for="d in 7" :key="d" :value="d">{{ DAYS[d - 1] }}</option></select></td><td><input v-model="n.start" type="time"></td><td><input v-model="n.end" type="time"></td>
        <td><select v-model="n.post"><option>Officine</option><option>Gardiennage</option><option>Entretien</option><option>Livraison</option></select></td><td><input v-model.number="n.count" type="number" min="1" style="width:56px"></td><td><input v-model.number="n.pharmacists" type="number" min="0" style="width:56px"></td>
        <td><input v-model="n.guard" type="checkbox"></td><td><button class="rowBtn del" @click="plan.needs.splice(i, 1)"><AppIcon name="trash" :size="13" /></button></td></tr></tbody></table>
    <button class="btn ghost sm" @click="plan.needs.push({ day: 1, start: '08:00', end: '14:00', post: 'Officine', count: 1, pharmacists: 0, guard: false })"><AppIcon name="plus" :size="13" />Créneau</button>
    <template #footer><button class="btn primary" @click="saveNeeds">Enregistrer</button></template>
  </AppModal>

  <!-- cadre du pointage -->
  <AppModal v-if="clockOpen" title="Cadre du pointage" icon="clock" @close="clockOpen = false">
    <p class="fHint" style="margin-top:0">Chacun pointe depuis son téléphone (Mon espace) : en scannant le QR code de la caisse principale (ou son code à 6 chiffres), ou avec sa seule position. Dans les deux cas la position est obligatoire et doit être dans le rayon.</p>
    <div class="field" style="margin-top:10px"><label>Repère de la pharmacie</label><div class="rowFlex" style="flex-wrap:wrap"><span>{{ clock.lat !== null && clock.lat !== undefined ? clock.lat.toFixed(5) + ', ' + clock.lng.toFixed(5) : 'non enregistré' }}<small v-if="clock.source" style="color:var(--muted)"> · {{ clock.source === 'DEVICE' ? 'poste de la caisse principale' : clock.source === 'PHARMACY' ? 'position de la pharmacie' : '' }}</small><small v-if="clock.moved" style="color:var(--warn-ink)"> · nouvelle position, à enregistrer</small></span><button class="btn secondary sm" @click="here">Relever ma position (à faire sur place)</button></div></div>
    <div class="field"><label>Rayon autorisé</label><select v-model.number="clock.radius"><option :value="100">100 m</option><option :value="150">150 m</option><option :value="200">200 m</option><option :value="300">300 m (au plus)</option></select></div>
    <p class="fHint">Hors du rayon, sans position ou avec une position trop imprécise, le pointage est refusé et vous êtes prévenu(e). Seule la distance est gardée, jamais la position de la personne. Un téléphone sans localisation : ajoutez le pointage à la main (« Ajouter un pointage »).</p>
    <template #footer><button class="btn primary" @click="saveClock">Enregistrer</button></template>
  </AppModal>
  <!-- embauche : fiche + contrat de travail, contrôles du Code du travail -->
  <AppModal v-if="hireF" :title="hireF.contract.ContractID ? 'Contrat de ' + hireF.e.FirstName + ' ' + hireF.e.LastName : 'Embaucher'" icon="users" size="xl" sticky @close="hireF = null">
    <div class="steps"><button v-for="(l, i) in HIRE_STEPS" :key="l" :class="{ on: hireF.step === i, done: hireF.step > i }" :disabled="hireF.existing && i === 0" @click="hireF.step = i">{{ i + 1 }}. {{ l }}</button></div>
    <template v-if="hireF.step === 0">
      <div class="fGrid">
        <div class="field"><label>Prénom *</label><input v-model="hireF.e.FirstName"></div><div class="field"><label>Nom *</label><input v-model="hireF.e.LastName"></div>
        <div class="field"><label>Sexe</label><select v-model="hireF.e.Gender"><option value="">—</option><option value="F">Femme</option><option value="M">Homme</option></select></div>
        <div class="field"><label>Date de naissance *</label><input v-model="hireF.e.BirthDate" type="date"></div>
        <div class="field"><label>Lieu de naissance</label><input v-model="hireF.e.BirthPlace"></div>
        <div class="field"><label>Nationalité</label><input v-model="hireF.e.Nationality" placeholder="Sénégalaise"></div>
        <div class="field"><label>N° CNI / passeport *</label><input v-model="hireF.e.IdNumber"></div>
        <div class="field"><label>Téléphone</label><input v-model="hireF.e.Phone"></div>
        <div class="field full"><label>Adresse *</label><input v-model="hireF.e.Address"></div>
        <div class="field"><label>Situation de famille</label><select v-model="hireF.e.MaritalStatus"><option v-for="x in MARITAL" :key="x">{{ x }}</option></select></div>
        <div class="field"><label>Enfants à charge</label><input v-model.number="hireF.e.Children" type="number" min="0"></div>
        <div class="field"><label>Diplôme / qualification</label><input v-model="hireF.e.Qualification"></div>
        <div class="field"><label>Docteur en pharmacie</label><select v-model="hireF.e.IsPharmacist"><option value="NO">Non</option><option value="YES">Oui</option></select></div>
        <div v-if="hireF.e.IsPharmacist === 'YES'" class="field"><label>N° d'inscription à l'Ordre</label><input v-model="hireF.e.OrdreNo"></div>
        <div class="field"><label>N° IPRES</label><input v-model="hireF.e.IpresNo"></div><div class="field"><label>N° CSS</label><input v-model="hireF.e.CssNo"></div>
        <div class="field"><label>Personne à prévenir</label><input v-model="hireF.e.EmergencyContact"></div>
      </div>
    </template>
    <template v-if="hireF.step === 1">
      <div class="fGrid">
        <div class="field"><label>Type de contrat *</label><select v-model="hireF.contract.Type" @change="recheck"><option v-for="t in ctrOpts.types" :key="t">{{ t }}</option></select></div>
        <div class="field"><label>{{ hireF.contract.Type === 'Contrat de prestation' ? 'Prestation' : 'Emploi (poste) *' }}</label><ComboBox v-model="hireF.contract.Position" :options="['Pharmacien assistant', 'Préparateur en pharmacie', 'Vendeur(se)', 'Caissier(ère)', 'Magasinier', 'Livreur', 'Gardien', 'Agent d\'entretien', 'Stagiaire en pharmacie']" /></div>
        <div v-if="hireF.contract.Type !== 'Contrat de prestation'" class="field"><label>Catégorie</label><select v-model="hireF.contract.EmpCategory" @change="catChanged"><option v-for="c in ctrOpts.categories" :key="c">{{ c }}</option></select></div>
        <div v-if="hireF.contract.Type !== 'Contrat de prestation'" class="field"><label>Classification (convention)</label><input v-model="hireF.contract.Classification" placeholder="ex. 3e catégorie"></div>
        <div v-if="hireF.contract.Type !== 'Contrat de prestation'" class="field full"><label>Convention collective</label><input v-model="hireF.contract.Convention"></div>
        <div class="field"><label>Début *</label><input v-model="hireF.contract.StartDate" type="date" @change="recheck"></div>
        <div v-if="hireF.contract.Type !== 'CDI'" class="field"><label>Fin {{ hireF.contract.Type === 'CDD' ? '* (2 ans au plus)' : '' }}</label><input v-model="hireF.contract.EndDate" type="date" @change="recheck"></div>
        <template v-if="hireF.contract.Type === 'CDD'">
          <div class="field"><label>Motif du CDD *</label><select v-model="hireF.contract.Motive" @change="recheck"><option value="">Choisir…</option><option v-for="m0 in ctrOpts.motives" :key="m0">{{ m0 }}</option></select></div>
          <div v-if="hireF.contract.Motive === 'Remplacement d\'un travailleur absent'" class="field"><label>Travailleur remplacé</label><input v-model="hireF.contract.ReplacedPerson"></div>
          <div class="field"><label>Précision du motif</label><input v-model="hireF.contract.MotiveDetail" placeholder="ex. congé de maternité de Mme X jusqu'au …"></div>
        </template>
        <template v-if="!['Contrat de prestation'].includes(hireF.contract.Type)">
          <div class="field"><label>Période d'essai</label><div class="rowFlex" style="gap:6px"><input v-model.number="hireF.contract.TrialValue" type="number" min="0" style="width:90px" @change="recheck"><select v-model="hireF.contract.TrialUnit" style="width:auto" @change="recheck"><option>jours</option><option>mois</option></select></div>
            <small class="fHint">Proposé pour un {{ String(hireF.contract.EmpCategory).toLowerCase() }} : {{ (ctrOpts.trial[hireF.contract.EmpCategory] || {}).value }} {{ (ctrOpts.trial[hireF.contract.EmpCategory] || {}).unit }} (convention). 6 mois au plus, renouvellement compris.</small></div>
          <div class="field"><label>Essai renouvelable une fois</label><select v-model="hireF.contract.TrialRenewable" @change="recheck"><option value="YES">Oui</option><option value="NO">Non</option></select></div>
          <div class="field"><label>Heures par semaine (40 au plus)</label><input v-model.number="hireF.contract.HoursWeek" type="number" min="0" max="40" @change="recheck"></div>
          <div class="field"><label>Gardes et permanences</label><select v-model="hireF.contract.Guards"><option value="YES">Oui</option><option value="NO">Non</option></select></div>
          <div class="field full"><label>Lieu de travail</label><input v-model="hireF.contract.WorkPlace"></div>
          <div class="field full"><label>Horaires (texte du contrat, facultatif)</label><input v-model="hireF.contract.ScheduleText" placeholder="du lundi au samedi selon le planning, de 8 h à 16 h"></div>
          <div v-if="hireF.contract.Type === 'CDI'" class="field"><label>Préavis de rupture</label><input v-model="hireF.contract.NoticeText" :placeholder="ctrOpts.notice[hireF.contract.EmpCategory]"></div>
        </template>
      </div>
    </template>
    <template v-if="hireF.step === 2">
      <div class="fGrid">
        <div class="field"><label>{{ hireF.contract.Type === 'Stage' ? 'Gratification mensuelle' : hireF.contract.Type === 'Contrat de prestation' ? 'Prix mensuel de la prestation *' : 'Salaire de base mensuel *' }} (FCFA)</label><input v-model.number="hireF.contract.BaseSalary" type="number" min="0" @change="recheck"><small class="fHint">{{ words(hireF.contract.BaseSalary) }}</small></div>
        <template v-if="!['Contrat de prestation', 'Stage'].includes(hireF.contract.Type)">
          <div class="field"><label>Sursalaire</label><input v-model.number="hireF.contract.Sursalaire" type="number" min="0"></div>
          <div class="field"><label>Indemnité de transport</label><input v-model.number="hireF.contract.TransportAllowance" type="number" min="0"></div>
          <div class="field"><label>Indemnité de logement</label><input v-model.number="hireF.contract.HousingAllowance" type="number" min="0"></div>
        </template>
        <div class="field"><label>Paiement par</label><select v-model="hireF.contract.PaymentMethod"><option>Virement</option><option>Espèces</option><option>Wave</option><option>Orange Money</option><option>Chèque</option></select></div>
        <div class="field full"><label>Autres éléments de rémunération (texte)</label><input v-model="hireF.contract.OtherPay" placeholder="Prime de garde selon le barème de la pharmacie…"></div>
        <div v-if="hireF.contract.Type !== 'Contrat de prestation'" class="field full"><label>Clauses</label><div class="clauses"><label v-for="cl in ctrOpts.clauses" :key="cl.key" class="chk"><input v-model="hireF.contract.Clauses" type="checkbox" :value="cl.key"> {{ cl.label }}</label></div></div>
        <div class="field full"><label>{{ hireF.contract.Type === 'Contrat de prestation' ? 'Description de la prestation' : 'Clauses particulières (texte libre)' }}</label><textarea v-model="hireF.contract.ExtraClauses" rows="3"></textarea></div>
      </div>
      <div v-if="hireF.contract.Type !== 'Contrat de prestation' && hireF.contract.BaseSalary" class="paySim">Estimation : brut {{ m(Number(hireF.contract.BaseSalary || 0) + Number(hireF.contract.Sursalaire || 0) + Number(hireF.contract.HousingAllowance || 0) + Number(hireF.contract.TransportAllowance || 0)) }} par mois · le simulateur de paie (Paie → Simulateur) donne le net et le coût employeur.</div>
    </template>
    <div v-if="hireF.check" class="legal">
      <div v-for="x in hireF.check.errors" :key="x" class="lErr">⛔ {{ x }}</div>
      <div v-for="x in hireF.check.warnings" :key="x" class="lWarn">⚠ {{ x }}</div>
      <details v-if="hireF.check.steps.length" :open="hireF.step === 2"><summary>Formalités à accomplir ({{ hireF.check.steps.length }})</summary><div v-for="x in hireF.check.steps" :key="x" class="lStep">• {{ x }}</div></details>
      <small class="fHint">Contrôles d'après la {{ ctrOpts.legal }}. Modèle à relire avant signature ; il ne remplace pas l'avis de l'inspection du travail ou d'un conseil.</small>
    </div>
    <template #footer>
      <button v-if="hireF.step > (hireF.existing ? 1 : 0)" class="btn secondary" @click="hireF.step--">Précédent</button>
      <button v-if="hireF.step < 2" class="btn primary" @click="nextStep">Suivant</button>
      <button v-else class="btn primary" :disabled="hireF.check && hireF.check.errors.length" @click="saveHire">{{ hireF.existing ? 'Enregistrer le contrat' : 'Embaucher et créer le contrat' }}</button>
    </template>
  </AppModal>

  <!-- horaire d'une case du planning du mois -->
  <AppModal v-if="pmCell" :title="pmCell.name + ' · ' + fmtDate(pmCell.date)" icon="clock" @close="pmCell = null">
    <div v-for="(r, i) in pmCell.rows" :key="i" class="rowFlex slotRow">
      <input v-model="r.Start" type="time" style="width:auto"><span>→</span><input v-model="r.End" type="time" style="width:auto">
      <label class="chk"><input v-model="r.g" type="checkbox"> Garde</label>
      <select v-model="r.Post" style="width:auto"><option v-for="p0 in ['Officine', 'Gardiennage', 'Entretien', 'Livraison']" :key="p0">{{ p0 }}</option></select>
      <small style="color:var(--muted)">{{ fmtH(slotMin(r)) }}</small>
      <button class="btn ghost sm" @click="pmCell.rows.splice(i, 1)">Retirer</button>
    </div>
    <button class="btn secondary sm" @click="pmCell.rows.push({ Start: '08:00', End: '16:00', g: false, Post: pmCell.post })">Ajouter un horaire</button>
    <div class="rowFlex" style="gap:8px;margin-top:10px;flex-wrap:wrap"><label class="chk"><input v-model="pmCell.repeat" type="checkbox"> Appliquer aussi aux mêmes jours de la semaine ({{ dayName(pmCell.date) }}) du mois</label></div>
    <p class="fHint">Une fin plus tôt que le début se termine le lendemain (garde de nuit).</p>
    <template #footer><button class="btn secondary" @click="pmCell = null">Annuler</button><button class="btn primary" @click="applyMonthCell">Appliquer</button></template>
  </AppModal>

  <!-- fiche en lecture -->
  <AppModal v-if="empView" :title="empView.employee.FirstName + ' ' + empView.employee.LastName" icon="users" size="lg" @close="empView = null">
    <div class="evHead"><span class="evAv">{{ (empView.employee.FirstName || '?').charAt(0) }}{{ (empView.employee.LastName || '').charAt(0) }}</span>
      <div><b>{{ empView.employee.Position || '—' }}</b> · {{ empView.employee.ContractType }} · {{ empView.employee.EmpCategory }}<br>
        <small style="color:var(--muted)">{{ empView.employee.Matricule }} · entré(e) le {{ fmtDate(empView.employee.HireDate) }}<template v-if="empView.employee.Status !== 'Active'"> · sorti(e) le {{ fmtDate(empView.employee.ExitDate) }} ({{ empView.employee.ExitReason }})</template></small></div>
      <span class="pill" :class="empView.employee.Status === 'Active' ? 'ok' : ''" style="margin-left:auto">{{ empView.employee.Status === 'Active' ? 'Actif' : 'Sorti' }}</span></div>
    <div class="evGrid">
      <div class="card"><div class="cardBody"><b>Identité</b>
        <div v-for="r0 in [['Sexe', { F: 'Femme', M: 'Homme' }[empView.employee.Gender] || '—'], ['Naissance', (empView.employee.BirthDate ? fmtDate(empView.employee.BirthDate) : '—') + (empView.employee.BirthPlace ? ' à ' + empView.employee.BirthPlace : '')], ['Nationalité', empView.employee.Nationality || '—'], ['CNI / passeport', empView.employee.IdNumber || '—'], ['Téléphone', empView.employee.Phone || '—'], ['Adresse', empView.employee.Address || '—'], ['Famille', (empView.employee.MaritalStatus || '') + ' · ' + (empView.employee.Children || 0) + ' enfant(s)'], ['Diplôme', empView.employee.Qualification || '—'], ['À prévenir', empView.employee.EmergencyContact || '—']]" :key="r0[0]" class="tRow"><span class="tl">{{ r0[0] }}</span><span>{{ r0[1] }}</span></div></div></div>
      <div class="card"><div class="cardBody"><b>Contrat et temps de travail</b>
        <div v-for="r0 in [['Contrat', empView.employee.ContractType + (empView.employee.ContractEnd ? ' jusqu\'au ' + fmtDate(empView.employee.ContractEnd) : '')], ['Essai', empView.employee.TrialEnd ? 'jusqu\'au ' + fmtDate(empView.employee.TrialEnd) : '—'], ['Heures / semaine', empView.employee.WorkHoursWeek], ['IPRES · CSS', (empView.employee.IpresNo || '—') + ' · ' + (empView.employee.CssNo || '—')], ['Compte IGS', empView.employee.Username || '—'], ['Solde de congés', (empView.employee.LeaveBalance ?? '—') + ' j'], ['Pointages ce mois', empView.punchesMonth]]" :key="r0[0]" class="tRow"><span class="tl">{{ r0[0] }}</span><span>{{ r0[1] }}</span></div>
        <template v-if="empView.employee.BaseSalary !== undefined"><div class="tRow"><span class="tl">Salaire de base</span><b>{{ m(empView.employee.BaseSalary) }}</b></div><div class="tRow"><span class="tl">Transport</span><span>{{ m(empView.employee.TransportAllowance) }}</span></div></template></div></div>
      <div class="card"><div class="cardBody"><b>Contrats</b><p v-if="!empView.contracts.length" class="fHint">Aucun contrat enregistré.</p>
        <div v-for="c in empView.contracts" :key="c.ContractID" class="tRow"><span class="tl">{{ c.Type }}{{ c.Kind !== 'initial' ? ' (' + (c.Kind === 'renewal' ? 'renouvellement' : 'prolongation') + ')' : '' }} · {{ fmtDate(c.StartDate) }}{{ c.EndDate ? ' → ' + fmtDate(c.EndDate) : '' }}</span><span class="pill">{{ c.Status }}</span></div></div></div>
      <div class="card"><div class="cardBody"><b>Congés récents</b><p v-if="!empView.leaves.length" class="fHint">Aucun.</p>
        <div v-for="l in empView.leaves" :key="l.DateFrom + l.Type" class="tRow"><span class="tl">{{ l.Type }} · {{ fmtDate(l.DateFrom) }} → {{ fmtDate(l.DateTo) }}</span><span>{{ l.Days }} j · {{ { Approved: 'accordé', Pending: 'demandé', Refused: 'refusé', Cancelled: 'annulé' }[l.Status] || l.Status }}</span></div></div></div>
      <div v-if="empView.slips.length" class="card"><div class="cardBody"><b>Derniers bulletins</b>
        <div v-for="x in empView.slips" :key="x.SlipID" class="tRow"><span class="tl">{{ periodLabel(x.Period) }}</span><span>brut {{ m(x.gross) }} · net à payer <b>{{ m(x.netToPay) }}</b></span></div></div></div>
      <div class="card"><div class="cardBody"><b>Prochains horaires</b><p v-if="!empView.nextShifts.length" class="fHint">Rien au planning.</p>
        <div v-for="x in empView.nextShifts" :key="x.Date + x.Start" class="tRow"><span class="tl">{{ fmtDate(x.Date) }}</span><span>{{ x.Start }}–{{ x.End }}{{ x.Guard === 'YES' ? ' · garde' : '' }}</span></div></div></div>
    </div>
    <template #footer>
      <button v-if="full && empView.employee.Status === 'Active'" class="btn ghost del" @click="delEmp(empView.employee)">Supprimer</button>
      <button class="btn ghost" @click="openContracts({ ...empView.employee, Name: empView.employee.FirstName + ' ' + empView.employee.LastName })">Contrats</button>
      <button v-if="W" class="btn primary" @click="editFromView">Modifier</button>
    </template>
  </AppModal>

  <!-- contrats d'une personne -->
  <AppModal v-if="ctrList" :title="'Contrats de ' + ctrList.name" icon="list" size="lg" @close="ctrList = null">
    <div class="rowFlex" style="gap:8px;margin-bottom:10px;flex-wrap:wrap"><button v-if="full && ctrList.active" class="btn primary sm" @click="newContractFor(ctrList.row)"><AppIcon name="plus" :size="14" />Nouveau contrat</button>
      <button v-if="!ctrList.active" class="btn secondary sm" @click="printCert(ctrList.row)"><AppIcon name="print" :size="14" />Certificat de travail</button></div>
    <p v-if="!ctrList.rows.length" class="fHint">Aucun contrat enregistré pour cette personne.</p>
    <div v-for="c in ctrList.rows" :key="c.ContractID" class="ctrRow" :style="{ opacity: c.Status === 'Annulé' ? .5 : 1 }">
      <div><b>{{ c.Kind === 'renewal' ? 'Renouvellement · ' : c.Kind === 'prolongation' ? 'Prolongation · ' : '' }}{{ c.Type }}</b> · {{ c.Position }} <span class="pill" :class="CTR_CLS[c.Status]">{{ c.Status }}</span>
        <small style="display:block;color:var(--muted)">{{ c.ContractID }} · du {{ fmtDate(c.StartDate) }}{{ c.EndDate ? ' au ' + fmtDate(c.EndDate) : '' }}{{ c.TrialEnd ? ' · essai jusqu\'au ' + fmtDate(c.TrialEnd) : '' }}{{ c.Motive ? ' · ' + c.Motive : '' }}{{ c.DepositDate ? ' · déposé le ' + fmtDate(c.DepositDate) + (c.DepositRef ? ' (' + c.DepositRef + ')' : '') : '' }}{{ c.VisaDate ? ' · visé le ' + fmtDate(c.VisaDate) : '' }}</small></div>
      <div class="rowFlex" style="gap:4px;flex-wrap:wrap;justify-content:flex-end">
        <button class="btn ghost sm" @click="printCtr(c)"><AppIcon name="print" :size="13" />Imprimer</button>
        <template v-if="full">
          <button v-if="c.Status === 'Brouillon'" class="btn ghost sm" @click="editContract(c)">Modifier</button>
          <button v-if="c.Status === 'Brouillon'" class="btn secondary sm" @click="ctrStatus(c, 'Signé')">Signé</button>
          <button v-if="c.Status === 'Signé'" class="btn secondary sm" @click="ctrStatus(c, 'Déposé')">Déposé à l'inspection</button>
          <button v-if="['Signé', 'Déposé'].includes(c.Status)" class="btn ghost sm" @click="ctrStatus(c, 'Visé')">Visé</button>
          <button v-if="c.Type === 'CDD' && c.Status !== 'Brouillon' && c.Status !== 'Annulé' && !c.ParentID && !ctrList.rows.some((x) => x.ParentID === c.ContractID && x.Status !== 'Annulé')" class="btn ghost sm" @click="extendCtr(c, 'renewal')">Renouveler</button>
          <button v-if="c.Type === 'CDD' && c.Status !== 'Brouillon' && c.Status !== 'Annulé' && !c.ParentID && !ctrList.rows.some((x) => x.ParentID === c.ContractID && x.Status !== 'Annulé')" class="btn ghost sm" @click="extendCtr(c, 'prolongation')">Prolonger</button>
          <button v-if="['Brouillon', 'Signé'].includes(c.Status)" class="btn ghost sm del" @click="ctrStatus(c, 'Annulé')">Annuler</button>
        </template>
      </div>
    </div>
    <p class="fHint">CDD et stage : contrat écrit déposé à l'inspection du travail avant le début. Travailleur étranger : visa du Directeur général du Travail. Un CDD ne se renouvelle ou ne se prolonge qu'une fois, dans la limite de quatre ans.</p>
  </AppModal>

  <!-- disponibilités (le responsable corrige pour la personne) -->
  <AppModal v-if="avail" :title="'Disponibilités de ' + avail.name" icon="calendar" size="lg" @close="avail = null">
    <p class="fHint" style="margin-top:0">Ce que la personne a indiqué dans « Mon espace » ; vous pouvez le corriger pour elle.</p>
    <table class="dt availT"><thead><tr><th>Jour</th><th>Repos</th><th v-for="sl in SLOTS" :key="sl[0]">{{ sl[1] }}</th></tr></thead>
      <tbody><tr v-for="(dn, i) in DAYS_FR" :key="dn"><td>{{ dn }}</td><td><input type="checkbox" :checked="(avail.a.off || []).includes(i + 1)" style="width:auto" @change="toggleOff(i + 1)"></td>
        <td v-for="sl in SLOTS" :key="sl[0]"><button class="avBtn" :class="slotPref(i + 1, sl[0])" :disabled="(avail.a.off || []).includes(i + 1)" @click="cycleSlot(i + 1, sl[0])">{{ { prefer: 'Préféré', avoid: 'À éviter' }[slotPref(i + 1, sl[0])] || '—' }}</button></td></tr></tbody></table>
    <p class="fHint">Un clic : préféré, deux clics : à éviter, trois : sans préférence. Le planning proposé en tient compte autant qu'il peut.</p>
    <div class="fGrid"><div class="field"><label>Dates où la personne ne peut pas travailler</label><div class="rowFlex" style="gap:6px"><input v-model="avail.newDate" type="date"><button class="btn secondary sm" :disabled="!avail.newDate" @click="addImpossible">Ajouter</button></div>
      <div style="margin-top:4px"><span v-for="d in (avail.a.impossible || [])" :key="d" class="pill" style="margin:2px">{{ fmtDate(d) }} <a href="#" @click.prevent="avail.a.impossible = avail.a.impossible.filter((x) => x !== d)">×</a></span><small v-if="!(avail.a.impossible || []).length" class="fHint">Aucune.</small></div></div>
      <div class="field"><label>Gardes par mois au plus</label><input v-model.number="avail.a.maxGuards" type="number" min="0" placeholder="Pas de limite"></div>
      <div class="field full"><label>Note pour le responsable</label><input v-model="avail.a.note" type="text"></div></div>
    <template #footer><button class="btn secondary" @click="avail = null">Annuler</button><button class="btn primary" @click="saveAvail">Enregistrer</button></template>
  </AppModal>

  <!-- accès du personnel : postes autorisés, horaires d'ouverture -->
  <AppModal v-if="access" title="Accès du personnel" icon="shield" size="lg" @close="access = null">
    <p class="fHint" style="margin-top:0">Empêchez les pharmaciens et les caissiers de travailler en dehors de la pharmacie. Le propriétaire n'est jamais concerné, ni le personnel qui ouvre « Mon espace » sur son téléphone. Une personne déjà connectée est déconnectée dès qu'un poste est retiré ou que la pharmacie ferme.</p>
    <b>Postes autorisés</b>
    <div class="rowFlex" style="gap:6px;margin:6px 0"><input v-model="access.newName" type="text" :placeholder="access.thisPost ? 'Ce poste est déjà autorisé' : 'Ce poste n\'est pas autorisé. Nom du poste (ex. Caisse 1)'" :disabled="!!access.thisPost"><button class="btn secondary sm" :disabled="!!access.thisPost || !access.newName" @click="authorizePost">Autoriser ce poste</button></div>
    <p class="fHint">Pour autoriser un ordinateur ou une tablette, connectez-vous dessus avec le compte propriétaire et cliquez « Autoriser ce poste ». Effacer les données du navigateur retire l'autorisation.</p>
    <table class="dt"><thead><tr><th>Poste</th><th>Autorisé</th><th>Dernière utilisation</th><th></th></tr></thead>
      <tbody><tr v-for="pp in access.posts" :key="pp.PostID"><td><b>{{ pp.Name }}</b><span v-if="pp.PostID === access.thisPost" class="pill ok" style="margin-left:5px">ce poste</span></td><td>{{ fmtDate(pp.CreatedAt) }} par {{ pp.CreatedBy }}</td><td>{{ pp.LastUsed ? fmtDate(pp.LastUsed) : '—' }}</td><td><button class="btn ghost sm del" @click="revokePost(pp)">Retirer</button></td></tr>
        <tr v-if="!access.posts.length"><td colspan="4"><div class="empty">Aucun poste autorisé.</div></td></tr></tbody></table>
    <label class="chk" style="margin-top:8px"><input v-model="access.postsOnly" type="checkbox"> Le personnel ne peut se connecter que depuis les postes autorisés</label>
    <b style="display:block;margin-top:12px">Horaires d'ouverture</b>
    <label class="chk"><input v-model="access.hoursOnly" type="checkbox"> Le personnel ne peut se connecter que pendant les horaires d'ouverture</label>
    <div v-for="(dn, i) in DAYS_FR" :key="dn" class="rowFlex hoursRow"><b style="width:90px">{{ dn }}</b><label class="chk"><input v-model="access.hours[i + 1].closed" type="checkbox"> Fermé</label>
      <input v-model="access.hours[i + 1].from" type="time" :disabled="access.hours[i + 1].closed" style="width:auto"> à <input v-model="access.hours[i + 1].to" type="time" :disabled="access.hours[i + 1].closed" style="width:auto"></div>
    <p class="fHint">Une fermeture plus tôt que l'ouverture (ex. 20:00 à 08:00, pharmacie de garde) continue après minuit ; 00:00 à 00:00 signifie ouvert toute la journée.</p>
    <template #footer><button class="btn secondary" @click="access = null">Annuler</button><button class="btn primary" @click="saveAccess">Enregistrer</button></template>
  </AppModal>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue';
import SeriesChart from '../components/charts/SeriesChart.vue';
import HBars from '../components/charts/HBars.vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import AppModal from '../components/AppModal.vue';
import PlanningPublishBar from '../components/hr/PlanningPublishBar.vue';
import PlanningRequestsCard from '../components/hr/PlanningRequestsCard.vue';
import StaffDeskPanel from '../components/hr/StaffDeskPanel.vue';
import ComboBox from '../components/ComboBox.vue';
import DataTable from '../components/DataTable.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api, getTenant } from '../api.js';
import { money, num, fmtNum, fmtDate, todayStr, addDays, assetUrl, fileToBase64 } from '../utils/format.js';
import { printPayslip, periodLabel, printDoc, numberToWords } from '../utils/print.js';
import { docHead } from '../utils/docDesign.js';
import { exportObjects } from '../utils/excel.js';
import { printContract, printCertificate } from '../utils/contractDoc.js';

const session = useSession();
const ui = useUi();
const route = useRoute();
const router = useRouter();
const m = (v) => money(v, session.settings);
const full = computed(() => session.has('hr'));
const W = computed(() => session.canWrite('hr') || session.canWrite('hrstaff'));
const staffOk = computed(() => session.has('hr') || session.has('hrstaff'));
const TABS = computed(() => ({ dash: 'Tableau de bord', ...(staffOk.value ? { emp: 'Employés', plan: 'Planning et gardes', att: 'Présences', leave: 'Congés et absences' } : {}), ...(full.value || session.has('payview') ? { pay: full.value ? 'Paie et avances' : 'Paie (lecture seule)' } : {}), ...(full.value ? { desk: 'Demandes et notes' } : {}) }));
const LTABS = { pending: 'Demandes à traiter', all: 'Tous les congés', bal: 'Soldes', hol: 'Jours fériés' };
const PTABS = computed(() => (full.value ? { month: 'Paie du mois', adv: 'Avances', sav: 'Épargne', decl: 'Déclarations', params: 'Réglages de la paie', sim: 'Simulateur' } : { month: 'Paie du mois', decl: 'Déclarations' }));
const MARITAL = ['Célibataire', 'Marié(e)', 'Divorcé(e)', 'Veuf(ve)'];
const DAYS = ['Lun', 'Mar', 'Mer', 'Jeu', 'Ven', 'Sam', 'Dim'];
const LS = { Pending: 'À traiter', Approved: 'Accordé', Rejected: 'Refusé', Cancelled: 'Annulé' };
const RS = { Draft: 'Brouillon', Validated: 'Validée', Paid: 'Payée' };
const AS = { Requested: 'Demandée', Paid: 'Versée', Refused: 'Refusée', Cancelled: 'Annulée' };
const tab = ref('dash'), ltab = ref('pending'), ptab = ref('month');
const alerts = ref([]);
const emps = ref(null), showLeft = ref(false), emp = ref(null), tpl = reactive({}), users = ref([]), staffCustomers = ref([]), contracts = ref(['CDI', 'CDD', 'Stage', 'Journalier / temporaire', 'Contrat de prestation']), docs = ref(null), docEl = ref(null);
const plan = ref(null), planDirty = ref(false), proposal = ref(null), needsOpen = ref(false);
const att = ref(null), attFrom = ref(todayStr().slice(0, 7) + '-01'), attTo = ref(todayStr()), onlyFlag = ref(false), clockOpen = ref(false), clock = ref({});
const leaves = ref(null), leaveTypes = ref([]), balances = ref(null), hols = ref(null), holYear = ref(new Date().getFullYear());
const runs = ref(null), run = ref(null), advances = ref(null), sav = ref(null), decl = ref(null), declRun = ref(''), params = ref(null);
const sim = ref({ ContractType: 'CDI', BaseSalary: 200000, TransportAllowance: 25000, MaritalStatus: 'Célibataire', Children: 0, IsCadre: 'NO', IpmMember: 'YES' }), simR = ref(null);
const fmtH = (min) => `${Math.floor(num(min) / 60)} h ${String(Math.round(num(min) % 60)).padStart(2, '0')}`;
const empCols = computed(() => [{ key: 'Name', label: 'Personne' }, { key: 'Position', label: 'Poste' }, { key: 'ContractType', label: 'Contrat' }, { key: 'HireDate', label: 'Entrée', format: fmtDate },
  ...(full.value ? [{ key: 'BaseSalary', label: 'Salaire de base', num: true }] : []), { key: 'LeaveBalance', label: 'Congés (j)', num: true }, { key: 'Username', label: 'Accès' }, { key: 'Status', label: 'Statut' }]);
const leaveCols = [{ key: 'Name', label: 'Personne' }, { key: 'Type', label: 'Type' }, { key: 'DateFrom', label: 'Du', format: fmtDate }, { key: 'DateTo', label: 'Au', format: fmtDate }, { key: 'Days', label: 'Jours', num: true }, { key: 'BalanceAfter', label: 'Solde après', num: true }, { key: 'Reason', label: 'Motif' }, { key: 'Status', label: 'État' }];
const runCols = [{ key: 'Period', label: 'Mois' }, { key: 'Status', label: 'État' }, { key: 'TotalGross', label: 'Brut', num: true }, { key: 'TotalNet', label: 'Net à payer', num: true }, { key: 'TotalEmployer', label: 'Coût employeur', num: true }];
const advCols = [{ key: 'Name', label: 'Personne' }, { key: 'Amount', label: 'Montant', num: true }, { key: 'Reason', label: 'Motif' }, { key: 'PaidDate', label: 'Versée le', format: fmtDate }, { key: 'Status', label: 'État' }];
const accOpts = ref([]);

async function loadAlerts() { try { alerts.value = (await api.get('/hr/alerts')).rows; } catch (e) { alerts.value = []; } }
function followAlert(a) { const u = new URL(a.to, location.origin); const t = u.searchParams.get('tab'); if (t === 'adv') { go('pay'); ptab.value = 'adv'; loadPayTab(); } else if (t) { if (u.searchParams.get('flag')) onlyFlag.value = true; go(t); } }
async function loadEmps() { const r = await ui.run('Chargement...', () => api.get('/hr/employees', { all: showLeft.value ? 1 : '' })); if (r) { emps.value = r.rows; contracts.value = r.contracts; } }
async function loadPlan(date) { const r = await ui.run('Planning...', () => api.get('/hr/planning', { date })); if (r) { plan.value = r; planDirty.value = false; proposal.value = null; } }
async function loadAtt() { const r = await ui.run('Présences...', () => api.get('/hr/attendance', { from: attFrom.value, to: attTo.value, onlyFlagged: onlyFlag.value ? 1 : '' })); if (r) { att.value = r; clock.value = { ...r.clock }; } }
async function loadLeaveTab() {
  if (ltab.value === 'pending' || ltab.value === 'all') { const r = await ui.run('Congés...', () => api.get('/hr/leaves')); if (r) { leaves.value = r.rows; leaveTypes.value = r.types; } const b = await api.get('/hr/leave-balances'); balances.value = b; }
  if (ltab.value === 'bal') balances.value = await ui.run('Soldes...', () => api.get('/hr/leave-balances'));
  if (ltab.value === 'hol') loadHol(holYear.value);
}
async function loadHol(y) { holYear.value = y; const r = await ui.run('Jours fériés...', () => api.get('/hr/holidays', { year: y })); if (r) hols.value = r.rows; }
async function loadRuns() { const r = await ui.run('Paie...', () => api.get('/hr/runs')); if (r) runs.value = r.rows; }
async function loadPayTab() {
  if (ptab.value === 'month') { run.value = null; loadRuns(); }
  if (ptab.value === 'adv') { const r = await ui.run('Avances...', () => api.get('/hr/advances')); if (r) advances.value = r.rows; }
  if (ptab.value === 'sav') sav.value = await ui.run('Épargne...', () => api.get('/hr/savings'));
  if (ptab.value === 'decl') { if (!runs.value) await loadRuns(); }
  if (ptab.value === 'params') { const r = await ui.run('Réglages...', () => api.get('/hr/params')); if (r) params.value = r.params; }
  if (ptab.value === 'sim') simulate();
}
function go(k) {
  tab.value = k;
  if (k === 'dash') loadDash();
  if (k === 'journal') loadJournal();
  if (k === 'emp') loadEmps();
  if (k === 'plan') loadPlan(plan.value ? plan.value.monday : todayStr());
  if (k === 'att') loadAtt();
  if (k === 'leave') loadLeaveTab();
  if (k === 'pay') loadPayTab();
}
// le menu « Espace RH » change d'onglet par l'adresse (?tab=)
watch(() => route.query.tab, (t) => { if (t && t !== tab.value && ['dash', 'emp', 'plan', 'att', 'leave', 'pay', 'journal', 'desk'].includes(t) && (['pay', 'dash'].includes(t) || staffOk.value)) go(t); });
onMounted(async () => {
  api.get('/assistant/info').then((r) => { aiOn.value = !!r.ai; }).catch(() => {});
  if (route.query.access && session.isAdmin) openAccess();
  if (staffOk.value) loadAlerts();
  const t = route.query.tab; if (route.query.flag) onlyFlag.value = true;
  go(t && ['dash', 'emp', 'plan', 'att', 'leave', 'pay', 'journal', 'desk'].includes(t) && (staffOk.value || ['dash', 'pay'].includes(t)) ? t : staffOk.value ? 'dash' : 'pay');
  if (full.value) { try { const u = await api.get('/hr/users'); users.value = u.rows; staffCustomers.value = u.staffCustomers; } catch (e) { users.value = []; } }
  try { accOpts.value = (await api.get('/hr/pay-accounts')).rows; } catch (e) { accOpts.value = []; }
});

/* tableau de bord, journal, présences en tableaux */
const dash = ref(null);
async function loadDash() { const r = await ui.run('Tableau de bord...', () => api.get('/hr/dashboard')); if (r) dash.value = r; if (W.value) { try { notif.value = await api.get('/hr/notification-settings'); } catch (e) { notif.value = null; } } }
const notif = ref(null);
async function saveNotif() { const r = await ui.run('Enregistrement...', () => api.post('/hr/notification-settings', notif.value)); if (r) { notif.value = r; ui.toast('Réglage des notifications enregistré.'); } }
const journal = ref([]), jq = ref(''), jUser = ref('');
const HR_ACTIONS = /employ|fiche|pointage|punch|clock|leave|cong|absence|advance|avance|saving|épargne|pay|paie|bulletin|slip|planning|schedule|holiday|férié|availability|dispon|phone|téléphone|staff|post|pin|code|exit|sortie|document|threshold|seuil/i;
async function loadJournal() {
  const r = await ui.run('Journal...', () => api.get('/modules/audit', { limit: 3000 })).catch(() => null);
  if (r) journal.value = r.rows.filter((x) => ['hr', 'clock', 'me', 'planning'].includes(String(x.Module || '').toLowerCase()) || HR_ACTIONS.test(String(x.Action || '')));
}
const journalUsers = computed(() => [...new Set(journal.value.map((x) => x.Username).filter(Boolean))].sort());
const journalShown = computed(() => journal.value.filter((x) => (!jUser.value || x.Username === jUser.value) && (!jq.value || [x.Action, x.Details, x.RecordID, x.Username].join(' ').toLowerCase().includes(jq.value.toLowerCase()))));
const jCols = [{ key: 'Timestamp', label: 'Date', format: fmtDate }, { key: 'Username', label: 'Par' }, { key: 'Action', label: 'Action' }, { key: 'RecordID', label: 'Fiche' }, { key: 'Details', label: 'Détail' }];
function exportJournal() { exportObjects('Journal_RH', ['Timestamp', 'Username', 'Action', 'RecordID', 'Details'], journalShown.value); }
const attPerson = ref('');
const attDays = computed(() => (att.value ? att.value.rows.filter((r) => !attPerson.value || r.EmployeeID === attPerson.value).flatMap((r) => r.days.map((d) => ({ r, d }))).sort((a, b) => b.d.date.localeCompare(a.d.date) || a.r.Name.localeCompare(b.r.Name)) : []));
function exportAtt() {
  exportObjects('Presences', ['Jour', 'Personne', 'Prévu', 'Pointages', 'Heures', 'État'], attDays.value.map((x) => ({ Jour: x.d.date, Personne: x.r.Name, Prévu: x.d.plan.join(', '), Pointages: x.d.punches.map((p) => (p.kind === 'in' ? 'arrivée ' : 'départ ') + p.time).join(' · '), Heures: Math.round(x.d.minutes / 6) / 10, État: x.d.state })));
}
/* jours fériés : calendrier de l'année */
const MONTHS_FR = ['Janvier', 'Février', 'Mars', 'Avril', 'Mai', 'Juin', 'Juillet', 'Août', 'Septembre', 'Octobre', 'Novembre', 'Décembre'];
const DAYS_FR = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi', 'Vendredi', 'Samedi', 'Dimanche'];
function monthCells(y, mo) {
  const first = new Date(Date.UTC(y, mo - 1, 1)), lead = (first.getUTCDay() + 6) % 7, nDays = new Date(Date.UTC(y, mo, 0)).getUTCDate();
  const out = [];
  for (let i = 0; i < lead; i++) out.push({ key: 'b' + i, day: '' });
  for (let d = 1; d <= nDays; d++) {
    const date = `${y}-${String(mo).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
    const h = (hols.value || []).find((x) => x.Date === date && x.Status !== 'discarded');
    out.push({ key: date, day: d, date, sun: (lead + d - 1) % 7 === 6, kind: h ? (h.Status === 'pending' ? 'pending' : h.Kind === 'legal' ? 'legal' : 'announced') : '', title: h ? h.Name : '' });
  }
  return out;
}
const daysTo = (d) => Math.round((Date.parse(d) - Date.parse(todayStr())) / 86400000);
const upcomingHols = computed(() => (hols.value || []).filter((h) => h.Status !== 'discarded' && h.Date >= todayStr()).sort((a, b) => a.Date.localeCompare(b.Date)).slice(0, 4));
/* disponibilités saisies par le responsable */
const SLOTS = [['morning', 'Matin'], ['afternoon', 'Après-midi'], ['evening', 'Soir'], ['night', 'Nuit']];
const avail = ref(null);
async function openAvail(row) { const r = await ui.run('Chargement...', () => api.get('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/availability')); if (r) avail.value = { name: r.name, id: r.employeeId, a: { slots: {}, ...r.availability }, newDate: '' }; }
const slotPref = (d, sl) => ((avail.value.a.slots || {})[d] || {})[sl] || '';
function cycleSlot(d, sl) {
  const a = avail.value.a; a.slots = a.slots || {}; a.slots[d] = { ...(a.slots[d] || {}) };
  const cur = a.slots[d][sl] || ''; a.slots[d][sl] = cur === '' ? 'prefer' : cur === 'prefer' ? 'avoid' : '';
  // résumé par jour attendu par le planning proposé : jours préférés / à éviter
  const prefs = (x) => Object.entries(a.slots).filter(([, v]) => Object.values(v).includes(x)).map(([k]) => Number(k));
  a.prefer = prefs('prefer'); a.avoid = prefs('avoid').filter((x) => !a.prefer.includes(x));
}
function toggleOff(d) { const a = avail.value.a; a.off = (a.off || []).includes(d) ? a.off.filter((x) => x !== d) : [...(a.off || []), d]; }
function addImpossible() { const a = avail.value.a; a.impossible = [...new Set([...(a.impossible || []), avail.value.newDate])].sort(); avail.value.newDate = ''; }
async function saveAvail() { const ok = await ui.run('Enregistrement...', async () => { await api.post('/hr/employees/' + encodeURIComponent(avail.value.id) + '/availability', { availability: avail.value.a }); return true; }); if (ok) { ui.toast('Disponibilités enregistrées.'); avail.value = null; } }
/* changement du planning proposé demandé en clair */
const changeReq = ref('');
const aiOn = ref(false);
async function askChange() {
  const r = await ui.run('Nouvelle proposition...', () => api.post('/hr/planning/request-change', { monday: plan.value.monday, request: changeReq.value, constraints: proposal.value && proposal.value.constraints }));
  if (!r) return;
  plan.value.rows = r.rows; plan.value.issues = r.issues; proposal.value = r; planDirty.value = true; changeReq.value = '';
}
/* accès du personnel */
const access = ref(null);
async function openAccess() { const r = await ui.run('Chargement...', () => api.get('/hr/staff-access')); if (r) access.value = { ...r, newName: '' }; }
async function authorizePost() {
  const r = await ui.run('Autorisation...', () => api.post('/hr/staff-access/posts', { name: access.value.newName }));
  if (r) { try { localStorage.setItem('igs-post-token', r.token); } catch (e) { /* stockage indisponible */ } ui.toast('Ce poste est autorisé.'); openAccess(); }
}
async function revokePost(pp) { if (!(await ui.confirm('Retirer le poste', `Retirer l'autorisation de « ${pp.Name} » ?`, 'Retirer', true))) return; if (await ui.run('...', async () => { await api.post('/hr/staff-access/posts/' + encodeURIComponent(pp.PostID) + '/revoke', {}); return true; })) openAccess(); }
async function saveAccess() {
  const a = access.value;
  const r = await ui.run('Enregistrement...', () => api.post('/hr/staff-access', { postsOnly: a.postsOnly, hoursOnly: a.hoursOnly, hours: a.hours }));
  if (r) { ui.toast('Accès du personnel enregistré.'); access.value = null; }
}

/* embauche et contrats de travail */
const HIRE_STEPS = ['Identité', 'Contrat', 'Rémunération et clauses'];
const CTR_CLS = { Brouillon: '', Signé: 'ok', Déposé: 'ok', Visé: 'ok', Terminé: '', Annulé: '' };
const ctrOpts = ref({ types: [], categories: [], motives: [], trial: {}, notice: {}, clauses: [], legal: '' });
const hireF = ref(null), ctrList = ref(null);
const words = (v) => (Number(v) > 0 ? numberToWords(v) + ' francs CFA' : '');
async function loadCtrOpts() { if (!ctrOpts.value.types.length) ctrOpts.value = await api.get('/hr/contracts/options'); }
const blankContract = (e = {}) => ({ Type: 'CDI', Position: e.Position || '', EmpCategory: e.EmpCategory || 'Employé', Classification: '', Convention: 'Convention collective nationale interprofessionnelle', StartDate: todayStr(), EndDate: '', Motive: '', MotiveDetail: '', ReplacedPerson: '',
  TrialValue: 1, TrialUnit: 'mois', TrialRenewable: 'YES', HoursWeek: e.WorkHoursWeek || 40, Guards: 'YES', WorkPlace: session.settings.Address || '', ScheduleText: '', NoticeText: '',
  BaseSalary: e.BaseSalary || '', Sursalaire: e.Sursalaire || 0, TransportAllowance: e.TransportAllowance ?? 26000, HousingAllowance: e.HousingAllowance || 0, PaymentMethod: e.PaymentMethod || 'Virement', OtherPay: '', Clauses: ['secret', 'pharma'], ExtraClauses: '' });
async function startHire() {
  await loadCtrOpts();
  hireF.value = { step: 0, existing: false, e: { FirstName: '', LastName: '', Gender: '', BirthDate: '', BirthPlace: '', Nationality: 'Sénégalaise', IdNumber: '', Phone: '', Address: '', MaritalStatus: 'Célibataire', Children: 0, Qualification: '', IsPharmacist: 'NO', OrdreNo: '', IpresNo: '', CssNo: '', EmergencyContact: '', PlanningPosts: ['Officine'] }, contract: blankContract(), check: null };
}
async function newContractFor(row) {
  await loadCtrOpts();
  const e = (await api.get('/hr/employees', { all: 1 })).rows.find((x) => x.EmployeeID === row.EmployeeID) || row;
  ctrList.value = null;
  hireF.value = { step: 1, existing: true, e: { ...e }, contract: { ...blankContract(e), EmployeeID: row.EmployeeID }, check: null };
  recheck();
}
async function editContract(c) {
  await loadCtrOpts();
  const row = ctrList.value.row;
  ctrList.value = null;
  hireF.value = { step: 1, existing: true, e: { ...row }, contract: { ...c, Clauses: JSON.parse(c.Clauses || '[]') }, check: null };
  recheck();
}
function catChanged() { const t = ctrOpts.value.trial[hireF.value.contract.EmpCategory]; if (t) { hireF.value.contract.TrialValue = t.value; hireF.value.contract.TrialUnit = t.unit; } hireF.value.contract.NoticeText = ''; recheck(); }
let checkTimer = null;
function recheck() {
  clearTimeout(checkTimer);
  checkTimer = setTimeout(async () => {
    const h = hireF.value; if (!h) return;
    try { const r = await api.post('/hr/contracts/check', { ...h.contract, EmployeeID: h.existing ? h.e.EmployeeID : '', employee: h.existing ? undefined : h.e }); h.check = { errors: r.errors, warnings: r.warnings, steps: r.steps }; } catch (e) { /* hors ligne */ }
  }, 250);
}
function nextStep() {
  const h = hireF.value;
  if (h.step === 0 && (!h.e.FirstName || !h.e.LastName)) { ui.toast('Le prénom et le nom sont obligatoires.', true); return; }
  if (h.step === 0 && h.e.IsPharmacist === 'YES' && !h.contract.Position) h.contract.Position = 'Pharmacien assistant';
  h.step++; recheck();
}
async function saveHire() {
  const h = hireF.value;
  const r = await ui.run('Enregistrement...', () => (h.existing ? api.post('/hr/contracts', { ...h.contract, EmployeeID: h.e.EmployeeID }) : api.post('/hr/hire', { employee: h.e, contract: h.contract })));
  if (!r) return;
  const id = r.contractId;
  hireF.value = null;
  loadEmps();
  const ch = await ui.ask({ title: h.existing ? 'Contrat enregistré' : 'Embauche enregistrée', icon: 'check', message: 'Le contrat est en brouillon. Imprimez-le en deux exemplaires, faites-le signer, puis notez-le « Signé » et « Déposé à l\'inspection » dans la liste des contrats.', buttons: [{ label: 'Plus tard', value: null, cls: 'secondary' }, { label: 'Imprimer le contrat', value: 'print', cls: 'primary' }] });
  if (ch === 'print') printCtr({ ContractID: id }, true);
}
async function openContracts(row) {
  const r = await ui.run('Contrats...', () => api.get('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/contracts'));
  if (r) ctrList.value = { row, name: row.Name || row.FirstName + ' ' + row.LastName, active: row.Status === 'Active', rows: r.rows };
}
async function printCtr(c, withChecks) { const d = await ui.run('Préparation...', () => api.get('/hr/contracts/' + encodeURIComponent(c.ContractID) + '/document')); if (d) printContract(d, { withChecks: withChecks !== false }); }
async function printCert(row) { const d = await ui.run('Préparation...', () => api.get('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/certificate')); if (d) printCertificate(d); }
async function ctrStatus(c, status) {
  const fields = [{ key: 'date', label: status === 'Signé' ? 'Date de signature' : status === 'Déposé' ? 'Date du dépôt à l\'inspection du travail' : status === 'Visé' ? 'Date du visa' : 'Date', type: 'date', value: todayStr() }];
  if (['Déposé', 'Visé'].includes(status)) fields.push({ key: 'ref', label: 'N° d\'enregistrement', type: 'text' });
  if (status === 'Annulé') fields.push({ key: 'reason', label: 'Motif *', type: 'text', required: true });
  const f = await ui.form({ title: 'Contrat ' + c.ContractID + ' : ' + status.toLowerCase(), icon: 'check', okLabel: 'Enregistrer', fields });
  if (!f) return;
  const r = await ui.run('Enregistrement...', () => api.post('/hr/contracts/' + encodeURIComponent(c.ContractID) + '/status', { status, ...f }));
  if (r) { if (r.warning) ui.toast(r.warning, true); openContracts(ctrList.value.row); }
}
async function extendCtr(c, kind) {
  const fields = [{ key: 'endDate', label: 'Nouvelle date de fin *', type: 'date', required: true }];
  if (kind === 'prolongation') fields.push({ key: 'reason', label: 'Motif objectif de la prolongation *', type: 'text', required: true, placeholder: 'absence prolongée du titulaire, retard imprévu…' });
  const f = await ui.form({ title: (kind === 'renewal' ? 'Renouveler' : 'Prolonger') + ' le CDD ' + c.ContractID, icon: 'list', okLabel: 'Créer l\'acte', message: kind === 'renewal' ? 'Nouveau CDD par accord écrit à l\'échéance (art. 103). Une seule fois, 2 ans au plus, 4 ans de CDD au total.' : 'Avenant pour un motif objectif, sans dépasser la durée initiale (art. 102). Une seule fois.', fields });
  if (!f) return;
  const r = await ui.run('Création...', () => api.post('/hr/contracts/' + encodeURIComponent(c.ContractID) + '/extend', { kind, ...f }));
  if (r) { ui.toast('Acte ' + r.contractId + ' créé en brouillon.'); openContracts(ctrList.value.row); }
}

/* fiches */
function openEmp(row) {
  const base = { FirstName: '', LastName: '', Position: '', IsPharmacist: 'NO', PlanningPosts: ['Officine'], Phone: '', MaritalStatus: 'Célibataire', Children: 0, SpouseWorks: 'NO', Foreign: 'NO', ContractType: 'CDI', EmpCategory: 'Employé',
    HireDate: todayStr(), TrialEnd: '', ContractEnd: '', WorkHoursWeek: 40, IpresNo: '', CssNo: '', UserID: '', StaffCustomerID: '', LeaveDaysTaken0: 0, BaseSalary: '', MinCategorySalary: '', Sursalaire: 0, HousingAllowance: 0,
    TransportAllowance: 25000, Parts: '', PaymentMethod: 'Espèces', PaymentAccount: '', IpmMember: 'YES', SavingsMonthly: 0, OtherAllowances: [], WeekTemplate: {} };
  emp.value = row ? { ...base, ...JSON.parse(JSON.stringify(row)), Parts: num(row.Parts) || '', MinCategorySalary: num(row.MinCategorySalary) || '' } : base;
  for (let d = 1; d <= 7; d++) { const w = (emp.value.WeekTemplate || {})[d]; tpl[d] = { s: w && w[0] ? w[0][0] : '', e: w && w[0] ? w[0][1] : '' }; }
}
async function saveEmp() {
  const e = emp.value;
  if (!e.FirstName && !e.LastName) { ui.toast('Le nom est obligatoire.', true); return; }
  if (full.value && !(num(e.BaseSalary) >= 0)) { ui.toast('Salaire invalide.', true); return; }
  const wt = {}; for (let d = 1; d <= 7; d++) if (tpl[d].s && tpl[d].e) wt[d] = [[tpl[d].s, tpl[d].e]];
  const r = await ui.run('Enregistrement...', () => api.post('/hr/employees', { ...e, WeekTemplate: wt, Parts: num(e.Parts), MinCategorySalary: num(e.MinCategorySalary) }));
  if (r) { ui.toast('Fiche enregistrée.'); emp.value = null; loadEmps(); if (staffOk.value) loadAlerts(); window.dispatchEvent(new Event('hr-todo')); }
}
/**
 * Accès à Mon espace : la personne se connecte avec le code de la pharmacie, son identifiant et son mot de passe
 * (onglet « Personnel » de la connexion). Sans compte : créez-le dans Administration › Équipe et droits, la fiche s'y relie.
 */
async function meAccess(row) {
  const code = getTenant();
  const url = location.origin + '/login?espace=personnel' + (code ? '&pharmacie=' + encodeURIComponent(code) : '');
  if (!row.Username) {
    const ch = await ui.ask({ title: 'Mon espace · ' + row.Name, icon: 'pos', message: 'Cette fiche n\'est reliée à aucun compte IGS Pharma.<br><br>Créez le compte de la personne dans <b>Administration › Équipe et droits</b> (même numéro de téléphone ou même nom) : la fiche s\'y relie toute seule. Ou choisissez un compte existant dans la fiche, champ « Compte IGS Pharma ».',
      buttons: [{ label: 'Fermer', value: null, cls: 'secondary' }, ...(session.has('users') ? [{ label: 'Créer le compte', value: 'team', cls: 'primary' }] : [])] });
    if (ch === 'team') router.push({ path: '/admin', query: { tab: 'team' } });
    return;
  }
  const ch = await ui.ask({ title: 'Mon espace · ' + row.Name, icon: 'pos', message: `Sur son téléphone : <b>${location.origin}</b>, onglet <b>« Personnel »</b>.<br><br>Code pharmacie : <b>${code || '(celui de la pharmacie)'}</b><br>Identifiant : <b>${row.Username}</b><br>Mot de passe : le sien (mot de passe oublié : le réinitialiser dans Administration › Équipe et droits).<br><br>Dans Mon espace : pointer son arrivée et son départ (QR de la caisse principale ou sa position, à ${(clock.value && clock.value.radius) || 300} m au plus de la pharmacie), son planning, ses congés, ses bulletins, ses avances.`,
    buttons: [{ label: 'Fermer', value: null, cls: 'secondary' }, { label: 'Imprimer la fiche', value: 'print', cls: 'primary' }] });
  if (ch === 'print') printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Mon espace</title><style>body{font-family:Arial;padding:30px;max-width:640px;margin:auto}h1{color:#1B475D}.box{border:2px solid #1B475D;border-radius:12px;padding:16px;margin:16px 0;font-size:16px;line-height:1.8}li{margin:6px 0}</style></head><body>
    ${docHead(session.settings, 'report', 'Mon espace')}<p>Pour <b>${row.Name}</b></p><div class="box">Site : <b>${location.origin}</b><br>Onglet : <b>Personnel</b><br>Code pharmacie : <b>${code}</b><br>Identifiant : <b>${row.Username}</b><br>Mot de passe : le vôtre</div>
    <ol><li>Ouvrez le site sur votre téléphone (lien direct : ${url}), onglet « Personnel ».</li><li>Tapez le code de la pharmacie, votre identifiant et votre mot de passe.</li><li>Dans Mon espace : « Pointer mon arrivée / mon départ » en scannant le QR code de la caisse principale, ou « avec ma position » (autorisez la localisation ; à ${(clock.value && clock.value.radius) || 300} m au plus de la pharmacie). Puis votre planning, vos congés, vos bulletins, vos avances et votre épargne.</li></ol><p style="color:#777">Gardez votre mot de passe pour vous. Mot de passe oublié : demandez-en un nouveau au responsable.</p></body></html>`);
}
/* planning du mois */
const planView = ref('week');
const pm = ref(null), pmDirty = ref(false), pmPerson = ref(''), pmAllIssues = ref(false), pmCell = ref(null);
const MONTHS_LONG = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
const monthTitle = (m) => MONTHS_LONG[Number(m.slice(5, 7)) - 1] + ' ' + m.slice(0, 4);
const shiftMonth = (m, k) => { const d = new Date(Date.UTC(Number(m.slice(0, 4)), Number(m.slice(5, 7)) - 1 + k, 1)); return d.toISOString().slice(0, 7); };
const shortH = (t) => String(t || '').replace(':00', '').replace(/^0/, '');
const hmn = (t) => { const [h, mi] = String(t || '0:0').split(':').map(Number); return (h || 0) * 60 + (mi || 0); };
const slotMin = (r) => { const d = (hmn(r.End) - hmn(r.Start) + 1440) % 1440; return d === 0 ? 1440 : d; };
const pmRows = (eid, d) => pm.value.rows.filter((r) => r.EmployeeID === eid && r.Date === d).sort((a, b) => a.Start.localeCompare(b.Start));
const pmLeave = (eid, d) => pm.value.leaves.find((l) => l.EmployeeID === eid && l.DateFrom <= d && l.DateTo >= d);
const leaveAbbr = (l) => (/maladie/i.test(l.Type) ? 'M' : /sans solde|absence/i.test(l.Type) ? 'A' : /maternit|paternit/i.test(l.Type) ? 'Mat' : 'CP') + (l.Status === 'Pending' ? '?' : '');
const pmIssue = (eid, d) => { const is = pm.value.issues.filter((i) => i.EmployeeID === eid && i.Date === d); return is.some((i) => i.level === 'red') ? 'red' : is.length ? 'ocre' : ''; };
const pmMinutes = (eid) => pm.value.rows.filter((r) => r.EmployeeID === eid).reduce((a, r) => a + slotMin(r), 0);
const mondayOfD = (d) => { const x = new Date(d + 'T12:00:00Z'); return addDays(d, -((x.getUTCDay() + 6) % 7)); };
const pmWeeks = computed(() => (pm.value ? [...new Set(pm.value.days.map((d) => mondayOfD(d.date)))] : []));
const weekMin = (eid, w) => pm.value.rows.filter((r) => r.EmployeeID === eid && mondayOfD(r.Date) === w).reduce((a, r) => a + slotMin(r), 0);
async function openMonth(m) {
  planView.value = 'month';
  const r = await ui.run('Planning du mois...', () => api.get('/hr/planning/month', { month: m || (pm.value ? pm.value.month : (plan.value ? plan.value.monday.slice(0, 7) : todayStr().slice(0, 7))) }));
  if (r) { pm.value = r; pmDirty.value = false; }
}
function localMonthIssues() {
  const issues = [];
  const by = {};
  pm.value.rows.forEach((r) => { (by[r.EmployeeID] = by[r.EmployeeID] || []).push(r); });
  Object.entries(by).forEach(([eid, list]) => {
    const e = pm.value.employees.find((x) => x.EmployeeID === eid) || {};
    const sorted = list.slice().sort((a, b) => (a.Date + a.Start < b.Date + b.Start ? -1 : 1));
    sorted.forEach((r, i) => {
      const st = Date.parse(r.Date + 'T' + r.Start), en = st + slotMin(r) * 60000, nx = sorted[i + 1];
      if (nx) { const ns = Date.parse(nx.Date + 'T' + nx.Start); if (ns < en) issues.push({ level: 'red', EmployeeID: eid, Date: nx.Date, msg: `${e.Name} : deux horaires se chevauchent le ${fmtDate(nx.Date)}` }); else if (ns - en < 11 * 3600000) issues.push({ level: 'ocre', EmployeeID: eid, Date: nx.Date, msg: `${e.Name} : moins de 11 h de repos avant le ${fmtDate(nx.Date)}` }); }
      const lv = pmLeave(eid, r.Date); if (lv && lv.Status === 'Approved') issues.push({ level: 'red', EmployeeID: eid, Date: r.Date, msg: `${e.Name} : horaire un jour de congé accordé (${fmtDate(r.Date)})` });
    });
    pmWeeks.value.forEach((w) => { const mi = weekMin(eid, w); if (mi > 48 * 60) issues.push({ level: 'ocre', EmployeeID: eid, Date: '', msg: `${e.Name} : ${fmtH(mi)} la semaine du ${fmtDate(w)} (48 h au plus)` }); else if (mi > e.WorkHoursWeek * 60) issues.push({ level: 'ocre', EmployeeID: eid, Date: '', msg: `${e.Name} : ${fmtH(mi)} la semaine du ${fmtDate(w)} pour un contrat de ${e.WorkHoursWeek} h` }); });
  });
  pm.value.issues = issues;
}
function editMonthCell(e, d) {
  pmCell.value = { eid: e.EmployeeID, name: e.Name, date: d, post: e.PlanningPosts[0] || 'Officine', repeat: false, rows: pmRows(e.EmployeeID, d).map((r) => ({ Start: r.Start, End: r.End, g: r.Guard === 'YES', Post: r.Post })) };
  if (!pmCell.value.rows.length) { const t = (e.WeekTemplate || {})[pm.value.days.find((x) => x.date === d).dow] || []; pmCell.value.rows = (t.length ? t : [['08:00', '16:00']]).map(([a, b]) => ({ Start: a, End: b, g: false, Post: pmCell.value.post })); }
}
function applyMonthCell() {
  const c = pmCell.value;
  const dowOf = (x) => pm.value.days.find((y) => y.date === x).dow;
  const targets = c.repeat ? pm.value.days.filter((x) => x.dow === dowOf(c.date) && !pmLeave(c.eid, x.date)).map((x) => x.date) : [c.date];
  pm.value.rows = pm.value.rows.filter((r) => !(r.EmployeeID === c.eid && targets.includes(r.Date)));
  targets.forEach((d) => c.rows.filter((r) => r.Start && r.End).forEach((r) => pm.value.rows.push({ EmployeeID: c.eid, Date: d, Start: r.Start, End: r.End, Guard: r.g ? 'YES' : 'NO', Post: r.Post })));
  pmCell.value = null; pmDirty.value = true; localMonthIssues();
}
async function fillMonth(mode) {
  let monday = '';
  if (mode === 'week') {
    const opts = pmWeeks.value.map((w) => ({ value: w, label: 'Semaine du ' + fmtDate(w) }));
    const f = await ui.form({ title: 'Répéter une semaine sur le mois', icon: 'clock', okLabel: 'Répéter', message: 'Chaque jour du mois reprend les horaires du même jour de la semaine choisie (enregistrée). Les congés accordés et les jours fériés (hors gardes) sont laissés libres.', fields: [{ key: 'monday', label: 'Semaine modèle', type: 'select', options: [...opts, { value: addDays(pmWeeks.value[0], -7), label: 'Semaine du ' + fmtDate(addDays(pmWeeks.value[0], -7)) + ' (mois précédent)' }], value: opts[0] && opts[0].value }, { key: 'overwrite', label: 'Jours déjà remplis', type: 'select', options: [{ value: '', label: 'Les garder' }, { value: '1', label: 'Les remplacer' }], value: '' }] });
    if (!f) return; monday = f.monday; mode = f.overwrite ? 'week!' : 'week';
  }
  const overwrite = mode === 'week!';
  const r = await ui.run('Préparation du mois...', () => api.post('/hr/planning/month/fill', { month: pm.value.month, mode: mode.replace('!', ''), monday, overwrite }));
  if (r) { pm.value.rows = r.rows; pm.value.issues = r.issues; pmDirty.value = true; ui.toast('Mois prérempli : vérifiez puis « Enregistrer le mois ».'); }
}
async function clearMonth() { if (!(await ui.confirm('Vider le mois', 'Retirer tous les horaires du mois (brouillon, rien n\'est enregistré avant « Enregistrer le mois ») ?', 'Vider', true))) return; pm.value.rows = []; pm.value.issues = []; pmDirty.value = true; }
async function saveMonth() { const r = await ui.run('Enregistrement du mois...', () => api.post('/hr/planning/month', { month: pm.value.month, rows: pm.value.rows })); if (r) { pm.value = r; pmDirty.value = false; ui.toast('Planning de ' + monthTitle(r.month) + ' enregistré.'); } }
function exportMonth() {
  const head = ['Personne', 'Poste', ...pm.value.days.map((d) => d.date.slice(8) + '/' + d.date.slice(5, 7)), 'Heures', 'Attendu', 'Gardes'];
  const rows = pm.value.employees.map((e) => ({ Personne: e.Name, Poste: e.Position, ...Object.fromEntries(pm.value.days.map((d) => [d.date.slice(8) + '/' + d.date.slice(5, 7), pmLeave(e.EmployeeID, d.date) ? leaveAbbr(pmLeave(e.EmployeeID, d.date)) : pmRows(e.EmployeeID, d.date).map((r) => r.Start + '-' + r.End + (r.Guard === 'YES' ? ' G' : '')).join(' / ')])), Heures: Math.round(pmMinutes(e.EmployeeID) / 6) / 10, Attendu: Math.round(e.expected / 6) / 10, Gardes: pm.value.rows.filter((r) => r.EmployeeID === e.EmployeeID && r.Guard === 'YES').length }));
  exportObjects('Planning_' + pm.value.month, head, rows);
}
function printMonth() {
  const p = pm.value, esc = (x) => String(x ?? '').replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
  const list = p.employees.filter((x) => !pmPerson.value || x.EmployeeID === pmPerson.value);
  printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Planning ${esc(monthTitle(p.month))}</title><style>@page{size:A4 landscape;margin:8mm}body{font-family:Arial;font-size:8.5px}h2{font-size:14px;margin:0 0 6px}table{width:100%;border-collapse:collapse;table-layout:fixed}th,td{border:1px solid #bbb;padding:2px;text-align:center;vertical-align:top;overflow:hidden}th.n,td.n{width:110px;text-align:left}td.t{width:46px}.g{background:#FBE7C6}.h{background:#EEF3F1}.s{background:#F6F6F6}.l{color:#7A5200;font-weight:bold}</style></head><body>
    ${docHead(session.settings, 'report', 'Planning de ' + monthTitle(p.month))}
    <table><thead><tr><th class="n">Personne</th>${p.days.map((d) => `<th class="${d.holiday ? 'h' : d.dow === 7 ? 's' : ''}">${'LMMJVSD'[d.dow - 1]}<br>${Number(d.date.slice(8))}</th>`).join('')}<th class="t">Heures</th></tr></thead><tbody>
    ${list.map((e) => `<tr><td class="n"><b>${esc(e.Name)}</b><br>${esc(e.Position || '')}</td>${p.days.map((d) => { const lv = pmLeave(e.EmployeeID, d.date); const rs = pmRows(e.EmployeeID, d.date); return `<td class="${rs.some((r) => r.Guard === 'YES') ? 'g' : d.holiday ? 'h' : d.dow === 7 ? 's' : ''}">${lv ? `<span class="l">${leaveAbbr(lv)}</span>` : rs.map((r) => shortH(r.Start) + '<br>' + shortH(r.End)).join('<hr style="margin:1px 0">')}</td>`; }).join('')}<td class="t"><b>${fmtH(pmMinutes(e.EmployeeID))}</b></td></tr>`).join('')}
    </tbody></table><p>Ocre : garde · CP : congé payé · M : maladie · A : absence · Imprimé le ${new Date().toLocaleString('fr-FR')}</p></body></html>`);
}

/* employés : filtres, voir, dupliquer, supprimer, réintégrer */
const fContract = ref(''), fCategory = ref(''), fPost = ref(''), fTodo = ref(route.query.todo === '1');
watch(() => route.query.todo, (v) => { fTodo.value = v === '1'; });
const todoCount = computed(() => (emps.value || []).filter((e) => e.ToComplete && e.Status === 'Active').length);
const empShown = computed(() => (emps.value || []).filter((e) => (!fTodo.value || (e.ToComplete && e.Status === 'Active')) && (!fContract.value || e.ContractType === fContract.value) && (!fCategory.value || e.EmpCategory === fCategory.value) && (!fPost.value || e.Position === fPost.value)));
const empView = ref(null);
function editFromView() { const r0 = (emps.value || []).find((x) => x.EmployeeID === empView.value.employee.EmployeeID) || empView.value.employee; empView.value = null; openEmp(r0); }
async function viewEmp(row) { const r = await ui.run('Fiche...', () => api.get('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/detail')); if (r) empView.value = r; }
async function dupEmp(row) {
  if (!(await ui.confirm('Dupliquer', `Créer une nouvelle fiche avec le poste, le contrat, la semaine type et le salaire de <b>${row.Name}</b> ? Vous saisirez ensuite l'identité.`, 'Dupliquer'))) return;
  const r = await ui.run('Duplication...', () => api.post('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/duplicate', {}));
  if (r) { await loadEmps(); const e = (emps.value || []).find((x) => x.EmployeeID === r.id); if (e) openEmp(e); }
}
async function delEmp(row) {
  const nm = row.Name || [row.FirstName, row.LastName].join(' ');
  const d = await api.get('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/detail').catch(() => null);
  if (d && !d.canDelete) {
    const ch = await ui.ask({ title: 'Suppression impossible', icon: 'alert', message: `La fiche de <b>${nm}</b> a de l'historique (bulletins, pointages, congés, avances ou contrats signés) : elle doit rester au registre du personnel. Enregistrez plutôt une sortie.`, buttons: [{ label: 'Fermer', value: null, cls: 'secondary' }, { label: 'Enregistrer une sortie', value: 'exit', cls: 'primary' }] });
    if (ch === 'exit') { empView.value = null; exitEmp({ ...row, Name: nm }); }
    return;
  }
  const reason = await ui.prompt('Supprimer la fiche de ' + nm, 'Motif * (fiche créée par erreur, doublon…) — la suppression est définitive', '', { required: true });
  if (!reason) return;
  const ok = await ui.run('Suppression...', async () => { await api.post('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/delete', { reason }); return true; });
  if (ok) { ui.toast('Fiche supprimée.'); empView.value = null; loadEmps(); }
}
async function reinstate(row) {
  const reason = await ui.prompt('Réintégrer ' + row.Name, 'Motif * (sortie enregistrée par erreur, retour dans l\'équipe…)', '', { required: true });
  if (!reason) return;
  const ok = await ui.run('Enregistrement...', async () => { await api.post('/hr/employees/' + encodeURIComponent(row.EmployeeID) + '/reinstate', { reason }); return true; });
  if (ok) { ui.toast(row.Name + ' est de nouveau active dans l\'équipe. Pensez à son planning et à son contrat.'); loadEmps(); }
}

async function exitEmp(row) {
  const f = await ui.form({ title: 'Sortie · ' + row.Name, icon: 'out', message: 'La fiche reste au registre ; le planning après ce jour est retiré. Pensez à retirer aussi son compte et son accès.', fields: [{ key: 'date', label: 'Dernier jour', type: 'date', value: todayStr() }, { key: 'reason', label: 'Motif', required: true }] });
  if (!f) return;
  if (await ui.run('Enregistrement...', () => api.post('/hr/employees/' + row.EmployeeID + '/exit', f))) { ui.toast('Sortie enregistrée.'); loadEmps(); }
}
async function uploadDoc(e) {
  const f = e.target.files[0]; if (!f) return;
  if (f.size > 3 * 1024 * 1024) { ui.toast('3 Mo au plus.', true); return; }
  const b = await fileToBase64(f);
  const r = await ui.run('Envoi...', async () => { const up = await api.post('/uploads', { name: b.name, type: b.type, base64: b.base64 }); return api.post('/hr/employees/' + docs.value.EmployeeID + '/documents', { name: f.name, url: up.url }); });
  if (r) docs.value.Documents = r.documents;
}
async function delDoc(i) { const r = await ui.run('Suppression...', () => api.del('/hr/employees/' + docs.value.EmployeeID + '/documents/' + i)); if (r) docs.value.Documents = r.documents; }
async function printRegister() {
  const r = await api.get('/hr/register');
  printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Registre du personnel</title><style>@page{size:A4 landscape;margin:12mm}body{font-family:Arial;font-size:11px}table{width:100%;border-collapse:collapse}th,td{border:1px solid #bbb;padding:4px 6px;text-align:left}th{background:#EAF0EF}</style></head><body>${docHead(session.settings, 'report', 'Registre du personnel')}
    <table><thead><tr>${Object.keys(r.rows[0] || { Matricule: 1 }).map((k) => `<th>${k}</th>`).join('')}</tr></thead><tbody>${r.rows.map((x) => `<tr>${Object.values(x).map((v) => `<td>${v || ''}</td>`).join('')}</tr>`).join('')}</tbody></table></body></html>`);
}

/* planning */
const planIssues = computed(() => (plan.value ? plan.value.issues : []));
const dayName = (d) => DAYS[(new Date(d + 'T00:00:00').getDay() + 6) % 7];
const cellRows = (eid, d) => (plan.value ? plan.value.rows.filter((r) => r.EmployeeID === eid && r.Date === d) : []);
const leaveOf = (eid, d) => (plan.value ? plan.value.leaves.find((l) => l.EmployeeID === eid && l.DateFrom <= d && l.DateTo >= d) : null);
const cellIssue = (eid, d) => { const is = planIssues.value.filter((i) => i.EmployeeID === eid && i.Date === d); return is.some((i) => i.level === 'red') ? 'red' : is.length ? 'ocre' : ''; };
const durH = (s, e) => { const [a, b] = s.split(':').map(Number), [c, d2] = e.split(':').map(Number); let x = (c * 60 + d2) - (a * 60 + b); if (x <= 0) x += 1440; return x; };
const weekHours = (eid) => Math.round((plan.value ? plan.value.rows.filter((r) => r.EmployeeID === eid).reduce((a, r) => a + durH(r.Start, r.End), 0) : 0) / 6) / 10;
function localIssues() {
  // contrôle rapide côté navigateur : chevauchements
  const out = [];
  plan.value.employees.forEach((e) => {
    const rows = plan.value.rows.filter((r) => r.EmployeeID === e.EmployeeID).sort((a, b) => (a.Date + a.Start < b.Date + b.Start ? -1 : 1));
    rows.forEach((r, i) => { const n = rows[i + 1]; if (!n) return; const end = Date.parse(r.Date + 'T' + r.Start) + durH(r.Start, r.End) * 60000; if (Date.parse(n.Date + 'T' + n.Start) < end) out.push({ level: 'red', EmployeeID: e.EmployeeID, Date: n.Date, msg: `${e.Name} : deux horaires se chevauchent le ${n.Date}` }); });
    if (rows.some((r) => leaveOf(e.EmployeeID, r.Date) && leaveOf(e.EmployeeID, r.Date).Status === 'Approved')) out.push({ level: 'red', EmployeeID: e.EmployeeID, Date: '', msg: `${e.Name} : horaire un jour de congé accordé` });
  });
  plan.value.issues = out;
}
async function editCell(e, d) {
  const rows = cellRows(e.EmployeeID, d);
  const s = rows[0] || {};
  const f = await ui.form({ title: `${e.Name} · ${fmtDate(d)}`, icon: 'clock', message: 'Vider les heures pour retirer l\'horaire. Une fin plus tôt que le début se termine le lendemain.', fields: [
    { key: 'start', label: 'Début', type: 'time', value: s.Start || '08:00' }, { key: 'end', label: 'Fin', type: 'time', value: s.End || '16:00' },
    { key: 'guard', label: 'Garde', type: 'select', value: s.Guard || 'NO', options: [{ value: 'NO', label: 'Non' }, { value: 'YES', label: 'Oui' }] },
    { key: 'start2', label: 'Deuxième service : début (facultatif)', type: 'time', value: rows[1] ? rows[1].Start : '' }, { key: 'end2', label: 'Deuxième service : fin', type: 'time', value: rows[1] ? rows[1].End : '' }] });
  if (!f) return;
  plan.value.rows = plan.value.rows.filter((r) => !(r.EmployeeID === e.EmployeeID && r.Date === d));
  if (f.start && f.end) plan.value.rows.push({ EmployeeID: e.EmployeeID, Date: d, Start: f.start, End: f.end, Guard: f.guard, Post: e.PlanningPosts[0] || 'Officine' });
  if (f.start2 && f.end2) plan.value.rows.push({ EmployeeID: e.EmployeeID, Date: d, Start: f.start2, End: f.end2, Guard: f.guard, Post: e.PlanningPosts[0] || 'Officine' });
  planDirty.value = true; localIssues();
}
async function planAction(kind) {
  const r = await ui.run('Calcul...', () => api.post('/hr/planning/' + kind, { monday: plan.value.monday }));
  if (!r) return;
  plan.value.rows = r.rows; planDirty.value = true; localIssues();
  ui.toast(r.rows.length + ' horaire(s) posé(s) : vérifiez puis « Enregistrer la semaine ».');
}
async function proposePlan() {
  const r = await ui.run('Proposition...', () => api.post('/hr/planning/propose', { monday: plan.value.monday }));
  if (!r) return;
  plan.value.rows = r.rows; plan.value.issues = r.issues; proposal.value = r; planDirty.value = true;
}
async function savePlan() { const r = await ui.run('Enregistrement...', () => api.post('/hr/planning', { monday: plan.value.monday, rows: plan.value.rows })); if (r) { plan.value = r; planDirty.value = false; proposal.value = null; ui.toast('Semaine enregistrée.'); } }
async function saveNeeds() { const r = await ui.run('Enregistrement...', () => api.post('/hr/planning/needs', { rows: plan.value.needs })); if (r) { plan.value.needs = r.rows; needsOpen.value = false; ui.toast('Besoins enregistrés.'); } }
function printPlan() {
  const p = plan.value;
  printDoc(`<!DOCTYPE html><html><head><meta charset="utf-8"><title>Planning</title><style>@page{size:A4 landscape;margin:10mm}body{font-family:Arial;font-size:11px}table{width:100%;border-collapse:collapse}th,td{border:1px solid #bbb;padding:5px;vertical-align:top}th{background:#EAF0EF}.g{background:#FBE7C6}</style></head><body>${docHead(session.settings, 'report', 'Planning de la semaine du ' + fmtDate(p.monday))}
    <table><thead><tr><th>Personne</th>${p.days.map((d) => `<th>${dayName(d.date)} ${d.date.slice(8)}/${d.date.slice(5, 7)}${d.holiday ? '<br>' + d.holiday : ''}</th>`).join('')}</tr></thead><tbody>
    ${p.employees.map((e) => `<tr><td><b>${e.Name}</b><br>${e.Position || ''}</td>${p.days.map((d) => { const l = leaveOf(e.EmployeeID, d.date); return `<td>${l ? l.Type : ''}${cellRows(e.EmployeeID, d.date).map((s) => `<div class="${s.Guard === 'YES' ? 'g' : ''}">${s.Start}–${s.End}</div>`).join('')}</td>`; }).join('')}</tr>`).join('')}</tbody></table></body></html>`);
}

/* présences */
function attPreset(k) { const t = todayStr(); if (k === 'month') { attFrom.value = t.slice(0, 7) + '-01'; attTo.value = t; } else { const d = new Date(); d.setDate(d.getDate() - ((d.getDay() + 6) % 7)); attFrom.value = todayStr(d); attTo.value = t; } loadAtt(); }
const stateCls = (s) => (s === 'Présent' ? 'ok' : /retard|non pointée|hors planning/i.test(s) ? 'warn' : s === 'Absent' ? 'bad' : '');
async function addPunch() {
  const list = (await api.get('/hr/employees')).rows;
  const f = await ui.form({ title: 'Ajouter un pointage', icon: 'clock', fields: [
    { key: 'employeeId', label: 'Personne', type: 'select', value: (list[0] || {}).EmployeeID, options: list.map((x) => ({ value: x.EmployeeID, label: x.Name })) },
    { key: 'date', label: 'Jour', type: 'date', value: todayStr() }, { key: 'time', label: 'Heure', type: 'time', value: '08:00' },
    { key: 'kind', label: 'Arrivée ou départ', type: 'select', value: 'in', options: [{ value: 'in', label: 'Arrivée' }, { value: 'out', label: 'Départ' }] }, { key: 'reason', label: 'Motif', required: true }] });
  if (!f) return;
  if (await ui.run('Enregistrement...', () => api.post('/hr/punches', { employeeId: f.employeeId, dateTime: f.date + ' ' + f.time, kind: f.kind, reason: f.reason }))) { ui.toast('Pointage ajouté.'); loadAtt(); }
}
async function punchDlg(p) {
  const ch = await ui.ask({ title: `Pointage de ${p.time}`, icon: 'clock', message: `${p.kind === 'in' ? 'Arrivée' : 'Départ'} · ${p.source}${p.flag ? '<br><b style="color:#b45309">' + p.flag + '</b>' : ''}${p.edit ? '<br>Corrigé : ' + p.edit : ''}`,
    buttons: [{ label: 'Fermer', value: null, cls: 'secondary' }, { label: 'Supprimer ce pointage', value: 'del', cls: 'danger' }, { label: 'Corriger', value: 'edit', cls: 'secondary' }, ...(p.flag && !p.verified ? [{ label: 'Marquer vérifié (en règle)', value: 'ok', cls: 'primary' }] : [])] });
  if (ch === 'ok') return verify(p);
  if (ch === 'edit') { const f = await ui.form({ title: 'Corriger le pointage', fields: [{ key: 'time', label: 'Heure', type: 'time', value: p.time }, { key: 'reason', label: 'Motif de la correction', required: true }] }); if (f && await ui.run('Correction...', () => api.put('/hr/punches/' + p.id, f))) loadAtt(); }
  if (ch === 'del') { const why = await ui.prompt('Supprimer le pointage', 'Motif', ''); if (why && await ui.run('Suppression...', () => api.post('/hr/punches/' + p.id + '/delete', { reason: why }))) loadAtt(); }
}
async function verify(p) { if (await ui.run('Vérification...', () => api.post('/hr/punches/' + p.id + '/verify'))) { loadAtt(); loadAlerts(); } }
function here() {
  if (!navigator.geolocation) { ui.toast('Ce navigateur ne donne pas la position.', true); return; }
  navigator.geolocation.getCurrentPosition((pos) => {
    if (pos.coords.accuracy > 100) { ui.toast(`Position trop imprécise (${Math.round(pos.coords.accuracy)} m) : rapprochez-vous d'une fenêtre ou activez le GPS, puis recommencez.`, true); return; }
    clock.value = { ...clock.value, lat: pos.coords.latitude, lng: pos.coords.longitude, moved: true };
    ui.toast(`Position relevée (précision ${Math.round(pos.coords.accuracy)} m) : enregistrez.`);
  }, () => ui.toast('Position refusée ou introuvable.', true), { enableHighAccuracy: true, timeout: 15000, maximumAge: 0 });
}
async function saveClock() { const r = await ui.run('Enregistrement...', () => api.post('/hr/clock-settings', clock.value)); if (r) { clock.value = r.clock; clockOpen.value = false; ui.toast('Cadre du pointage enregistré.'); loadAtt(); } }

/* congés */
async function newLeave() {
  const list = (await api.get('/hr/employees')).rows;
  if (!leaveTypes.value.length) await loadLeaveTab();
  const f = await ui.form({ title: 'Enregistrer un congé ou une absence', icon: 'clock', fields: [
    { key: 'employeeId', label: 'Personne', type: 'select', value: (list[0] || {}).EmployeeID, options: list.map((x) => ({ value: x.EmployeeID, label: x.Name })) },
    { key: 'type', label: 'Type', type: 'select', value: 'Congé payé', options: leaveTypes.value }, { key: 'from', label: 'Du', type: 'date', value: todayStr() }, { key: 'to', label: 'Au (inclus)', type: 'date', value: todayStr() },
    { key: 'reason', label: 'Note' }, { key: 'approve', label: 'Accordé tout de suite', type: 'select', value: 'YES', options: [{ value: 'YES', label: 'Oui' }, { value: 'NO', label: 'Non (demande à traiter)' }] }] });
  if (!f) return;
  const body = { ...f, approve: f.approve === 'YES' };
  let r = await ui.run('Enregistrement...', () => api.post('/hr/leaves', body));
  if (r && r.needForce) { if (!(await ui.confirm('Au-delà du solde', `${r.days} jour(s) demandés pour un solde de ${r.balance} : le solde deviendra négatif.`, 'Accorder quand même'))) return; r = await ui.run('Enregistrement...', () => api.post('/hr/leaves', { ...body, force: true })); }
  if (r && !r.needForce) { ui.toast(`${r.days} jour(s) ouvrable(s)${r.removed ? ' · ' + r.removed + ' horaire(s) retiré(s) du planning' : ''}.`); loadLeaveTab(); loadAlerts(); }
}
async function decide(l, approve) {
  const note = approve ? '' : await ui.prompt('Refuser', 'Note (vue par la personne dans Mon espace)', '');
  if (note === null) return;
  let r = await ui.run('Enregistrement...', () => api.post(`/hr/leaves/${l.LeaveID}/decide`, { approve, note }));
  if (r && r.needForce) { if (!(await ui.confirm('Au-delà du solde', `${r.days} jour(s) pour un solde de ${r.balance}.`, 'Accorder quand même'))) return; r = await ui.run('Enregistrement...', () => api.post(`/hr/leaves/${l.LeaveID}/decide`, { approve, note, force: true })); }
  if (r && !r.needForce) { if (r.removed) ui.toast(r.removed + ' horaire(s) retiré(s) du planning.'); loadLeaveTab(); loadAlerts(); }
}
async function cancelLeave(l) { const why = await ui.prompt('Annuler l\'absence', 'Motif', ''); if (why !== null && await ui.run('Annulation...', () => api.post(`/hr/leaves/${l.LeaveID}/cancel`, { reason: why }))) loadLeaveTab(); }
async function saveThreshold() { balances.value = await ui.run('Enregistrement...', () => api.post('/hr/leave-threshold', { threshold: balances.value.threshold })); }
async function addHoliday() { const f = await ui.form({ title: 'Ajouter un jour férié', fields: [{ key: 'date', label: 'Date', type: 'date', value: todayStr() }, { key: 'name', label: 'Nom', required: true }] }); if (f) { const r = await ui.run('Enregistrement...', () => api.post('/hr/holidays', f)); if (r) loadHol(holYear.value); } }
async function holAction(h, a) {
  if (a === 'confirm') { if (await ui.run('...', () => api.post('/hr/holidays', { date: h.Date, name: h.Name }))) loadHol(holYear.value); return; }
  if (a === 'other') { const v = await ui.prompt(h.Name, 'Date annoncée', h.Date, { type: 'date' }); if (v && await ui.run('...', () => api.post('/hr/holidays', { date: v, name: h.Name }))) loadHol(holYear.value); return; }
  if (await ui.run('...', () => api.post('/hr/holidays', { date: h.Date, name: h.Name, action: a }))) loadHol(holYear.value);
}

/* WhatsApp : lien prêt à envoyer (aucun mail n'est renvoyé) */
async function waInform(path) {
  const d = await ui.run('Préparation du message...', () => api.get(path));
  if (!d) return;
  if (!d.WhatsAppURL) { ui.toast(d.Phone ? 'WhatsApp désactivé pour cette personne ou la pharmacie.' : 'Pas de numéro de téléphone sur la fiche.', true); return; }
  window.open(d.WhatsAppURL, '_blank', 'noopener');
}

/* paie */
const accField = (kindHint) => ({ key: 'accountId', label: 'Compte d\'où part l\'argent', type: 'select', value: ((accOpts.value.find((a) => a.Kind === kindHint && a.IsMain === 'YES') || accOpts.value[0]) || {}).AccountID, options: accOpts.value.map((a) => ({ value: a.AccountID, label: `${a.Name} (${a.Kind})` })) });
async function newRun() {
  const d = new Date();
  const v = await ui.prompt('Préparer la paie du mois', 'Mois', `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`, { type: 'month', required: true });
  if (!v) return;
  const r = await ui.run('Calcul des bulletins...', () => api.post('/hr/runs', { period: v }));
  if (r) openRun(r.id);
}
async function openRun(id) { const r = await ui.run('Chargement...', () => api.get('/hr/runs/' + id)); if (r) run.value = r; }
async function act(what, msg) { if (await ui.run('Traitement...', () => api.post(`/hr/runs/${run.value.run.RunID}/${what}`))) { ui.toast(msg); openRun(run.value.run.RunID); } }
async function validateRun() {
  if (!(await ui.confirm('Valider la paie', `La charge de ${periodLabel(run.value.run.Period)} (coût employeur ${m(run.value.run.TotalEmployer)}) entre dans Finances ; les avances sont rattachées, l'épargne mise de côté, le crédit du personnel soldé, les bulletins visibles dans Mon espace.`, 'Valider la paie'))) return;
  act('validate', 'Paie validée.');
}
async function reopenRun() {
  const why = await ui.prompt('Rouvrir la paie', 'Motif (la paie redevient un brouillon ; annulez d\'abord les paiements du mois)', '', { required: true });
  if (!why) return;
  if (await ui.run('Réouverture...', () => api.post(`/hr/runs/${run.value.run.RunID}/reopen`, { reason: why }))) { ui.toast('Paie rouverte.'); openRun(run.value.run.RunID); }
}
async function delRun() { if (await ui.confirm('Supprimer', 'Supprimer ce brouillon et ses bulletins ?', 'Supprimer', true) && await ui.run('Suppression...', () => api.del('/hr/runs/' + run.value.run.RunID))) { run.value = null; loadRuns(); } }
async function paySalaries(slip) {
  const f = await ui.form({ title: slip ? 'Enregistrer le paiement · ' + slip.EmployeeName : 'Payer les salaires', icon: 'wallet', message: slip ? `Net à payer : <b>${m(slip.NetToPay - slip.Paid)}</b>` : 'Tous les salaires pas encore payés. Les espèces sortent du Coffre, jamais du tiroir de la caisse.',
    fields: [accField(slip && slip.result.employee && slip.result.employee.PaymentMethod === 'Espèces' ? 'Coffre' : 'Banque'), { key: 'date', label: 'Date', type: 'date', value: todayStr() }, { key: 'reference', label: 'Référence (virement, chèque)' }], okLabel: 'Payer' });
  if (!f) return;
  if (await ui.run('Paiement...', () => api.post(`/hr/runs/${run.value.run.RunID}/pay`, { ...f, slipIds: slip ? [slip.SlipID] : [] }))) { ui.toast('Paiement enregistré.'); openRun(run.value.run.RunID); }
}
async function payOrg(o) {
  const f = await ui.form({ title: 'Paiement · ' + o.organism, icon: 'wallet', fields: [{ key: 'amount', label: 'Montant', type: 'number', value: o.rest }, accField('Banque'), { key: 'date', label: 'Date', type: 'date', value: todayStr() }, { key: 'reference', label: 'Référence du reçu' }] });
  if (f && await ui.run('Paiement...', () => api.post(`/hr/runs/${run.value.run.RunID}/organisms`, { ...f, organism: o.organism }))) openRun(run.value.run.RunID);
}
async function cancelPay(p) { const why = await ui.prompt('Annuler le paiement', 'Motif', ''); if (why && await ui.run('Annulation...', () => api.post('/hr/payments/' + p.PayID + '/cancel', { reason: why }))) openRun(run.value.run.RunID); }
async function editVars(s) {
  const v = s.vars;
  const f = await ui.form({ title: 'Éléments du mois · ' + s.EmployeeName, icon: 'edit', message: `${v.advance ? 'Avances versées retenues : ' + m(v.advance) + '. ' : ''}${v.staffCreditDue ? 'Crédit du personnel dû : ' + m(v.staffCreditDue) + '. ' : ''}${(v.guardBonuses || []).length ? 'Primes de garde du planning : ' + v.guardBonuses.map((g) => g.label).join(', ') + '.' : ''}`, fields: [
    { key: 'h15', label: 'Heures sup. 41e à 48e (+15 %)', type: 'number', value: v.h15 || 0 }, { key: 'h40', label: 'Heures sup. au-delà (+40 %)', type: 'number', value: v.h40 || 0 },
    { key: 'h60', label: 'Nuit, dimanche ou férié de jour (+60 %)', type: 'number', value: v.h60 || 0 }, { key: 'h100', label: 'Nuit du dimanche et des fériés (+100 %)', type: 'number', value: v.h100 || 0 },
    { key: 'absenceDays', label: 'Jours d\'absence non payés (proposés depuis les congés)', type: 'number', value: v.absenceDays || 0 },
    { key: 'staffCredit', label: 'Retenue crédit personnel', type: 'number', value: v.staffCredit || 0 },
    { key: 'bonus', label: 'Prime du mois', type: 'number', value: v.bonus || 0 }, { key: 'bonusLabel', label: 'Libellé de la prime', value: v.bonusLabel || '' },
    { key: 'bonusTaxable', label: 'Prime imposable', type: 'select', value: v.bonusTaxable || 'YES', options: [{ value: 'YES', label: 'Oui' }, { value: 'NO', label: 'Non' }] },
    { key: 'otherDeduction', label: 'Autre retenue sur le net (casse, trop-perçu...)', type: 'number', value: v.otherDeduction || 0 }, { key: 'otherDeductionLabel', label: 'Libellé', value: v.otherDeductionLabel || '' },
    { key: 'note', label: 'Note (gardée, non imprimée)', value: s.Note || '' }], okLabel: 'Recalculer le bulletin' });
  if (f && await ui.run('Calcul...', () => api.put('/hr/slips/' + s.SlipID, f))) openRun(run.value.run.RunID);
}
function printSlip(s) { printPayslip({ ...s, result: s.result }, session.settings, { draft: run.value.run.Status === 'Draft' }); }
function printAll() { run.value.slips.forEach((s, i) => setTimeout(() => printSlip(s), i * 1500)); }
async function newAdvance() {
  const list = (await api.get('/hr/employees')).rows;
  const f = await ui.form({ title: 'Verser une avance', icon: 'wallet', message: 'Ce n\'est pas une dépense : de l\'argent prêté, retenu sur le prochain bulletin.', fields: [
    { key: 'employeeId', label: 'Personne', type: 'select', value: (list[0] || {}).EmployeeID, options: list.map((x) => ({ value: x.EmployeeID, label: x.Name })) },
    { key: 'amount', label: 'Montant', type: 'number' }, { key: 'reason', label: 'Motif' }, accField('Coffre'), { key: 'date', label: 'Date', type: 'date', value: todayStr() }] });
  if (f && await ui.run('Versement...', () => api.post('/hr/advances', f))) loadPayTab();
}
async function payAdv(a) {
  const f = await ui.form({ title: 'Verser · ' + a.Name, icon: 'wallet', fields: [{ key: 'amount', label: 'Montant', type: 'number', value: a.Amount }, accField('Coffre'), { key: 'date', label: 'Date', type: 'date', value: todayStr() }] });
  if (f && await ui.run('Versement...', () => api.post('/hr/advances/' + a.AdvID + '/pay', f))) { loadPayTab(); loadAlerts(); }
}
async function refuseAdv(a) { const note = await ui.prompt('Refuser', 'Note', ''); if (note !== null && await ui.run('...', () => api.post('/hr/advances/' + a.AdvID + '/refuse', { note }))) { loadPayTab(); loadAlerts(); } }
async function cancelAdv(a) { const why = await ui.prompt('Annuler l\'avance', 'Motif', ''); if (why && await ui.run('...', () => api.post('/hr/advances/' + a.AdvID + '/cancel', { reason: why }))) loadPayTab(); }
async function giveSav(x) {
  const f = await ui.form({ title: 'Remettre l\'épargne · ' + x.Name, icon: 'wallet', fields: [{ key: 'amount', label: 'Montant (au plus ' + x.Balance + ')', type: 'number', value: x.Balance }, accField('Coffre'), { key: 'date', label: 'Date', type: 'date', value: todayStr() }] });
  if (f && await ui.run('...', () => api.post('/hr/savings/give', { ...f, employeeId: x.EmployeeID }))) loadPayTab();
}
async function cancelSav(x) { const why = await ui.prompt('Annuler la remise', 'Motif', ''); if (why && await ui.run('...', () => api.post('/hr/savings/' + x.SavID + '/cancel', { reason: why }))) loadPayTab(); }
async function loadDecl() { decl.value = declRun.value ? await ui.run('Déclarations...', () => api.get(`/hr/runs/${declRun.value}/declarations`)) : null; }
async function saveParams() { const r = await ui.run('Enregistrement...', () => api.post('/hr/params', { params: params.value })); if (r) { params.value = r.params; ui.toast('Réglages enregistrés : valent pour les prochaines paies et les brouillons recalculés.'); } }
async function resetParams() { if (await ui.confirm('Valeurs par défaut', 'Remplacer vos réglages par les valeurs par défaut ?', 'Remplacer', true)) params.value = JSON.parse(JSON.stringify((await api.get('/hr/params/default')).params)); }
let simT = null;
function simulate() { clearTimeout(simT); simT = setTimeout(async () => { try { simR.value = (await api.post('/hr/simulate', sim.value)).result; } catch (e) { ui.error(e); } }, 250); }
</script>

<style scoped>
.todoBanner { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin: 0 0 10px; padding: 10px 14px; border-radius: 12px; background: var(--warn-bg); color: var(--warn-ink); font-size: 13.5px; }
.todoBanner span { flex: 1 1 320px; }
.viewSwitch { display: inline-flex; gap: 4px; padding: 4px; border-radius: 12px; background: var(--softer); border: 1px solid var(--line); margin-bottom: 10px; }
.viewSwitch button { border: none; background: transparent; padding: 6px 16px; border-radius: 9px; font-weight: 700; cursor: pointer; color: var(--ink); }
.viewSwitch button.on { background: var(--brand); color: #fff; }
.planM { border-collapse: separate; border-spacing: 0; font-size: 11px; min-width: 100%; }
.planM th, .planM td { border-bottom: 1px solid var(--line); border-right: 1px solid var(--line); padding: 3px 2px; text-align: center; }
.planM th { position: sticky; top: 0; background: var(--card); font-size: 10.5px; color: var(--muted); z-index: 1; }
.planM .pmName { position: sticky; left: 0; background: var(--card); text-align: left; min-width: 150px; padding: 4px 8px; z-index: 2; }
.planM .hol { background: #EEF3F1; } .planM .sun { background: var(--softer); }
.planM .wkStart { border-left: 2px solid var(--line2); }
.pmCell { min-width: 34px; height: 40px; cursor: pointer; vertical-align: top; }
.pmCell:hover { outline: 2px solid var(--brand); outline-offset: -2px; }
.pmCell.red { box-shadow: inset 0 0 0 2px var(--danger); } .pmCell.ocre { box-shadow: inset 0 0 0 2px #E9B449; }
.pmSlot { display: block; font-size: 10px; line-height: 1.15; background: #E6F4EC; color: #1F5E3A; border-radius: 4px; padding: 1px 0; margin: 1px 0; font-weight: 700; }
.pmSlot.guard { background: #FBE7C6; color: #7A5200; }
.pmLeave { display: block; font-size: 10px; font-weight: 800; color: #7A5200; }
.slotRow { gap: 8px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }

.empBar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 10px; }
.evHead { display: flex; gap: 12px; align-items: center; margin-bottom: 12px; }
.evAv { width: 46px; height: 46px; border-radius: 50%; background: linear-gradient(135deg, #8EBD9D, #FAD564); color: #14262E; display: flex; align-items: center; justify-content: center; font-weight: 800; flex: none; }
.evGrid { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 10px; }

.steps { display: flex; gap: 6px; margin-bottom: 12px; flex-wrap: wrap; }
.steps button { border: 1px solid var(--line2); background: var(--card); color: var(--muted); border-radius: 99px; padding: 6px 14px; font-weight: 700; cursor: pointer; }
.steps button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.steps button.done { color: var(--price); border-color: var(--price); }
.legal { margin-top: 12px; padding: 10px 12px; border-radius: 12px; background: var(--softer); border: 1px solid var(--line); display: grid; gap: 4px; font-size: 12.5px; }
.lErr { color: var(--danger); font-weight: 700; } .lWarn { color: var(--warn-ink); } .lStep { color: var(--ink); margin-left: 4px; }
.clauses { display: grid; gap: 4px; }
.paySim { margin-top: 8px; font-size: 12.5px; color: var(--muted); }
.ctrRow { display: flex; justify-content: space-between; gap: 10px; padding: 10px 0; border-bottom: 1px solid var(--line); align-items: flex-start; flex-wrap: wrap; }

.chartGrid { display: grid; grid-template-columns: repeat(auto-fit, minmax(380px, 1fr)); gap: 12px; margin-top: 12px; }
@media (max-width: 600px) { .chartGrid { grid-template-columns: 1fr; } }
.stack { display: grid; gap: 18px; }
.aiAsk { margin-top: 10px; padding: 10px; border-radius: 12px; background: var(--softer); border: 1px dashed var(--brand); display: grid; gap: 6px; }
.aiAsk label { font-weight: 700; font-size: 12.5px; display: flex; align-items: center; gap: 6px; }
.availT td, .availT th { text-align: center; }
.availT td:first-child { text-align: left; }
.avBtn { min-width: 84px; border: 1px solid var(--line2); background: var(--card); border-radius: 8px; padding: 4px 8px; font-size: 12px; font-weight: 700; cursor: pointer; color: var(--muted); }
.avBtn.prefer { background: #E6F4EC; border-color: #8EBD9D; color: #1F5E3A; }
.avBtn.avoid { background: #FDF0D5; border-color: #E9B449; color: #7A5200; }
.avBtn:disabled { opacity: .35; }
.hoursRow { gap: 8px; align-items: center; margin: 4px 0; flex-wrap: wrap; }
.holWrap { display: grid; grid-template-columns: 1fr 260px; gap: 14px; margin-bottom: 12px; }
@media (max-width: 1000px) { .holWrap { grid-template-columns: 1fr; } }
.calYear { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 12px; }
.calMonth b { font-size: 12.5px; }
.calGrid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 2px; margin-top: 4px; font-size: 11px; text-align: center; }
.calGrid .dn { color: var(--muted); font-weight: 700; }
.cd { padding: 2px 0; border-radius: 5px; }
.cd.sun { color: var(--muted); }
.cd.legal { background: #E6F4EC; color: #1F5E3A; font-weight: 800; }
.cd.announced { background: #FDF0D5; color: #7A5200; font-weight: 800; }
.cd.pending { border: 1px dashed #E9B449; color: #7A5200; }
.cd.today { outline: 2px solid var(--brand); }
.calLeg { font-size: 11.5px; color: var(--muted); margin-bottom: 8px; display: flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.calLeg .cd { display: inline-block; width: 18px; text-align: center; }

/* sur grand écran, les rubriques RH sont dans le menu (bascule Officine / RH) */
@media (min-width: 901px) { .tabs.hrTopTabs { display: none; } }
.sec { margin: 16px 0 8px; font-size: 13px; color: var(--brand); text-transform: uppercase; letter-spacing: .5px; }
.hrBell { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 10px; color: var(--warn-ink); }
.tabs.sub { align-items: center; }
.tabs.sub button { padding: 5px 11px; font-size: 13px; }
.chk { display: inline-flex; align-items: center; gap: 6px; font-weight: 600; font-size: 13px; }
.planDraft { margin-top: 10px; padding: 9px 12px; border-radius: 10px; background: var(--warn-bg); color: var(--warn-ink); font-size: 13px; display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.planT { width: 100%; border-collapse: collapse; font-size: 12.5px; }
.planT th, .planT td { border: 1px solid var(--line); padding: 5px 6px; vertical-align: top; }
.planT th { background: var(--softer); font-size: 11.5px; }
.planT th.hol { background: var(--ok-bg); }
.holTag { font-size: 10px; color: var(--ok-ink); font-weight: 700; }
.planT .cell { min-width: 92px; cursor: pointer; }
.planT .cell:hover { background: var(--softer); }
.planT .cell.red { outline: 2px solid var(--danger); outline-offset: -2px; }
.planT .cell.ocre { outline: 2px solid #D97706; outline-offset: -2px; }
.slot { background: var(--soft); border-radius: 6px; padding: 2px 5px; margin-bottom: 2px; font-weight: 700; }
.slot.guard { background: #FBE7C6; color: #8A5A00; }
.leaveTag { font-size: 11px; color: var(--ok-ink); font-weight: 700; }
.wkGrid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 6px; }
.wkDay { display: grid; gap: 3px; text-align: center; font-size: 12px; }
.wkDay input { padding: 4px; font-size: 12px; }
.stGrid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
@media (max-width: 900px) { .stGrid, .wkGrid { grid-template-columns: 1fr; } }
h4 { margin: 14px 0 6px; font-size: 13px; }
</style>
