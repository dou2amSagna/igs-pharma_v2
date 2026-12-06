// Documents du contrat de travail (Sénégal, loi n° 2026-18 portant Code du travail) : contrat, avenant de renouvellement
// ou de prolongation, certificat de travail (art. 140). Modèles à relire et adapter ; ils ne remplacent pas un conseil juridique.
import { printHtml, numberToWords } from './print.js';

const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const d = (x) => (x ? x.slice(0, 10).split('-').reverse().join('/') : '…………');
const money = (v) => Math.round(Number(v) || 0).toLocaleString('fr-FR').replace(/ | /g, ' ') + ' FCFA';
const words = (v) => (Number(v) > 0 ? ' (' + numberToWords(v) + ' francs CFA)' : '');
const name = (e) => [e.FirstName, e.LastName].filter(Boolean).join(' ');
const civ = (e) => (e.Gender === 'F' ? 'Madame' : e.Gender === 'M' ? 'Monsieur' : 'M./Mme');

const CSS = `@page{size:A4;margin:18mm 18mm 16mm}body{font-family:Georgia,'Times New Roman',serif;font-size:12.2px;line-height:1.55;color:#111}
h1{font-size:18px;text-align:center;letter-spacing:.5px;margin:6px 0 2px}h2{font-size:12.6px;margin:14px 0 4px;text-transform:uppercase;letter-spacing:.3px}
.sub{text-align:center;font-size:11px;color:#444;margin-bottom:14px}.parties{border:1px solid #999;padding:10px 12px;margin:10px 0}.parties p{margin:3px 0}
.sign{display:flex;justify-content:space-between;gap:30px;margin-top:34px}.sign div{flex:1;text-align:center}.sign .box{height:70px;border-bottom:1px dashed #555;margin-top:6px}
.small{font-size:10.5px;color:#444}.head{display:flex;justify-content:space-between;align-items:flex-start;font-size:11px;border-bottom:2px solid #1B475D;padding-bottom:6px}
.check{font-size:10.5px;border-left:3px solid #E9B449;padding:6px 10px;background:#FFF9EC;margin-top:14px}ul{margin:4px 0 4px 18px;padding:0}`;

function header(er) {
  return `<div class="head"><div><b style="font-size:14px">${esc(er.name)}</b><br>${esc(er.address || '')}<br>${er.phone ? 'Tél. ' + esc(er.phone) : ''}</div>
    <div style="text-align:right">${er.ninea ? 'NINEA ' + esc(er.ninea) + '<br>' : ''}${er.rccm ? 'RCCM ' + esc(er.rccm) : ''}</div></div>`;
}
function parties(er, e) {
  return `<div class="parties"><p><b>ENTRE LES SOUSSIGNÉS :</b></p>
    <p><b>${esc(er.name)}</b>, pharmacie d'officine${er.address ? ', sise ' + esc(er.address) : ''}${er.ninea ? ', NINEA ' + esc(er.ninea) : ''}${er.rccm ? ', RCCM ' + esc(er.rccm) : ''}, représentée par ${er.owner ? esc(er.owner) : '……………………………………'}, ci-après dénommée « l'Employeur »,</p>
    <p style="text-align:center"><b>D'UNE PART,</b></p>
    <p><b>ET</b> ${civ(e)} <b>${esc(name(e))}</b>, né(e) le ${d(e.BirthDate)} à ${esc(e.BirthPlace || '…………')}, de nationalité ${esc(e.Nationality || '…………')}, titulaire de la pièce d'identité n° ${esc(e.IdNumber || '…………………')}, demeurant à ${esc(e.Address || '…………………')}, ${e.Phone ? 'téléphone ' + esc(e.Phone) + ', ' : ''}situation de famille : ${esc(e.MaritalStatus || '…………')}, ci-après dénommé(e) « le Travailleur »,</p>
    <p style="text-align:center"><b>D'AUTRE PART,</b></p></div>`;
}
const signBlock = (er, e, minor) => `<p>Fait à ${esc(er.city || 'Dakar')}, le ${d(new Date().toISOString())}, en deux exemplaires originaux, dont un remis à chaque partie.</p>
  <div class="sign"><div>L'Employeur<br><span class="small">(nom, qualité, cachet et signature,<br>précédés de « Lu et approuvé »)</span><div class="box"></div></div>
  <div>Le Travailleur<br><span class="small">(signature précédée de la mention<br>manuscrite « Lu et approuvé »)</span><div class="box"></div></div>
  ${minor ? '<div>Le représentant légal<br><span class="small">(art. 106)</span><div class="box"></div></div>' : ''}</div>
  <p class="small" style="margin-top:18px">Cadre réservé à l'inspection du travail : déposé / visé le ……………… sous le n° ……………… · Signature et cachet :</p>`;

const ageAt = (birth, at) => (birth ? Math.floor((Date.parse(at) - Date.parse(birth)) / (365.25 * 86400000)) : 99);

/** Contrat de travail (CDI, CDD, stage, journalier) ou contrat de prestation de services. */
export function printContract(doc, opts = {}) {
  const c = doc.contract, e = doc.employee, er = doc.employer;
  if (c.Kind === 'renewal' || c.Kind === 'prolongation') return printAmendment(doc);
  if (c.Type === 'Contrat de prestation') return printService(doc);
  const minor = ageAt(e.BirthDate, c.StartDate) < 18;
  const foreign = e.Foreign === 'YES' || (e.Nationality && !/s[ée]n[ée]galais/i.test(e.Nationality));
  const title = { CDI: 'CONTRAT DE TRAVAIL À DURÉE INDÉTERMINÉE', CDD: 'CONTRAT DE TRAVAIL À DURÉE DÉTERMINÉE', Stage: 'CONTRAT DE STAGE', 'Journalier / temporaire': 'CONTRAT DE TRAVAIL JOURNALIER (TRAVAIL OCCASIONNEL)' }[c.Type] || 'CONTRAT DE TRAVAIL';
  let n = 0;
  const art = (t, body) => `<h2>Article ${++n} — ${t}</h2>${body}`;
  const clauses = (c.Clauses || []).map((k) => (doc.clauses.find((x) => x.key === k) || {}).label).filter(Boolean);
  const gross = Number(c.BaseSalary) + Number(c.Sursalaire) + Number(c.HousingAllowance);
  const body = [
    art('Engagement', `<p>L'Employeur engage le Travailleur, qui l'accepte, en qualité de <b>${esc(c.Position)}</b>, catégorie <b>${esc(c.EmpCategory)}</b>${c.Classification ? ', classification ' + esc(c.Classification) : ''}, conformément à la ${esc(c.Convention || 'convention collective applicable')}.${e.Qualification ? ' Le Travailleur déclare être titulaire de : ' + esc(e.Qualification) + '.' : ''}${e.OrdreNo ? ' Inscription à l\'Ordre des pharmaciens n° ' + esc(e.OrdreNo) + '.' : ''}</p>
      <p>Le présent contrat est régi par la ${esc(doc.legal)}, ses textes d'application et la convention collective citée. Le Travailleur déclare être libre de tout engagement.</p>`),
    c.Type === 'CDI'
      ? art('Durée', `<p>Le présent contrat est conclu pour une <b>durée indéterminée</b> à compter du <b>${d(c.StartDate)}</b>.</p>`)
      : c.Type === 'CDD'
        ? art('Durée et motif', `<p>Le présent contrat est conclu pour une <b>durée déterminée</b> du <b>${d(c.StartDate)}</b> au <b>${d(c.EndDate)}</b> inclus. Il prend fin de plein droit à son terme, sans préavis. Le Travailleur perçoit, le cas échéant, l'indemnité de fin de contrat prévue par la réglementation et la convention collective.</p>
            <p>Motif du recours : <b>${esc(c.Motive)}</b>${c.ReplacedPerson ? ' de ' + esc(c.ReplacedPerson) : ''}${c.MotiveDetail ? ' — ' + esc(c.MotiveDetail) : ''}. Ce contrat ne pourvoit pas durablement un emploi lié à l'activité normale et permanente de l'Employeur (art. 97).</p>
            <p>Il ne peut être renouvelé ou prolongé qu'une seule fois, par écrit, dans la limite de quatre ans de contrats à durée déterminée avec l'Employeur (art. 100 à 103). La poursuite des relations après le terme hors de ces cas vaut contrat à durée indéterminée (art. 101).</p>`)
        : c.Type === 'Stage'
          ? art('Objet et durée du stage', `<p>Le présent contrat a pour objet de permettre au stagiaire, diplômé n'ayant pas encore exercé d'activité en rapport avec sa formation, d'acquérir une expérience et des aptitudes professionnelles facilitant son accès à l'emploi (art. 3 et 183). Il court du <b>${d(c.StartDate)}</b> au <b>${d(c.EndDate)}</b>.</p>`)
          : art('Durée', `<p>Le Travailleur est engagé à la journée pour un travail occasionnel, à compter du <b>${d(c.StartDate)}</b>${c.EndDate ? ' et jusqu\'au <b>' + d(c.EndDate) + '</b> au plus tard' : ''}. Chaque journée de travail est rémunérée à la fin de la journée ou selon l'usage convenu.</p>`),
    Number(c.TrialValue) > 0 ? art('Période d\'essai', `<p>Le présent engagement ne devient définitif qu'à l'issue d'une période d'essai de <b>${Number(c.TrialValue)} ${esc(c.TrialUnit)}</b>, soit jusqu'au <b>${d(c.TrialEnd)}</b>${c.TrialRenewable === 'YES' ? ', renouvelable une fois par écrit pour une durée au plus égale, avant son terme' : ''}, dans la limite de six mois renouvellement compris (art. 94). Pendant l'essai, chacune des parties peut rompre le contrat sans préavis ni indemnité, sauf stipulation contraire (art. 96).</p>`) : '',
    c.Type !== 'Journalier / temporaire' || c.HoursWeek ? art('Lieu et durée du travail', `<p>Le Travailleur exerce ses fonctions à ${esc(c.WorkPlace || er.address || 'la pharmacie')}. La durée du travail est de <b>${Number(c.HoursWeek) || 40} heures par semaine</b>, dans la limite de la durée légale de quarante heures (art. 241), selon le planning établi par l'Employeur${c.ScheduleText ? ' : ' + esc(c.ScheduleText) : ''}. Les heures effectuées au-delà sont des heures supplémentaires majorées (art. 244).</p>
      <p>Le Travailleur bénéficie d'un repos hebdomadaire d'au moins vingt-quatre heures consécutives (art. 246) et d'un repos journalier d'au moins onze heures consécutives (art. 274).${c.Guards === 'YES' ? ' Il participe aux gardes et permanences de la pharmacie selon le tableau de service ; les heures de garde sont rémunérées selon la convention collective et les usages de la pharmacie.' : ''}</p>`) : '',
    art(c.Type === 'Stage' ? 'Gratification' : 'Rémunération', `<p>${c.Type === 'Stage' ? 'Le stagiaire perçoit une gratification mensuelle de' : 'Le Travailleur perçoit un salaire mensuel de base de'} <b>${money(c.BaseSalary)}</b>${words(c.BaseSalary)}${c.Type === 'Journalier / temporaire' ? ' (ou son équivalent journalier convenu)' : ''}.</p>
      ${Number(c.Sursalaire) ? `<p>Sursalaire : ${money(c.Sursalaire)} par mois.</p>` : ''}${Number(c.HousingAllowance) ? `<p>Indemnité de logement : ${money(c.HousingAllowance)} par mois.</p>` : ''}
      ${Number(c.TransportAllowance) ? `<p>Indemnité de transport : ${money(c.TransportAllowance)} par mois, non imposable dans la limite du plafond réglementaire.</p>` : ''}
      ${c.OtherPay ? `<p>${esc(c.OtherPay)}</p>` : ''}
      <p>S'y ajoutent, le cas échéant, la prime d'ancienneté et les accessoires prévus par la convention collective. Le salaire est payé mensuellement par ${esc(String(c.PaymentMethod || 'virement').toLowerCase())}, contre remise d'un bulletin de paie. Il supporte les retenues légales (IPRES, IPM, impôt sur le revenu, TRIMF).${gross ? '' : ''}</p>`),
    c.Type !== 'Stage' ? art('Congés', `<p>Le Travailleur acquiert un congé payé de <b>deux jours ouvrables par mois</b> de service effectif (art. 248), augmenté le cas échéant selon l'ancienneté et la convention collective. Les dates sont fixées d'un commun accord, en tenant compte des nécessités du service.</p>`) : '',
    art('Protection sociale', `<p>Le Travailleur est déclaré à l'Institution de Prévoyance Retraite du Sénégal (IPRES) et à la Caisse de Sécurité sociale (CSS)${c.Type !== 'Journalier / temporaire' ? ', et affilié à l\'institution de prévoyance maladie (IPM) de l\'Employeur' : ''}, conformément à la réglementation en vigueur.</p>`),
    art('Obligations professionnelles', `<p>Le Travailleur s'engage à exécuter avec soin les tâches qui lui sont confiées, à respecter le règlement intérieur, les horaires et les règles d'hygiène et de sécurité, et à se conformer aux instructions du pharmacien titulaire.</p>${clauses.length ? '<ul>' + clauses.map((x) => '<li>' + esc(x) + '</li>').join('') + '</ul>' : ''}${c.ExtraClauses ? '<p>' + esc(c.ExtraClauses).replace(/\n/g, '<br>') + '</p>' : ''}`),
    c.Type === 'CDI' ? art('Rupture du contrat', `<p>Après la période d'essai, chacune des parties peut mettre fin au contrat dans les conditions prévues par le Code du travail : notification écrite, motif légitime pour l'Employeur, et respect d'un préavis de <b>${esc(c.NoticeText || 'la durée prévue par la convention collective')}</b>, sauf faute lourde (art. 143 à 146). Une rupture d'un commun accord est possible par convention écrite déposée à l'inspection du travail (art. 127 à 129). À la fin du contrat, un certificat de travail est remis au Travailleur (art. 140).</p>`)
      : art('Fin du contrat', `<p>Avant son terme, le contrat ne peut être rompu qu'en cas de faute lourde, de force majeure ou d'accord des parties constaté par écrit, ou dans les autres cas prévus par la loi. À la fin du contrat, un certificat de travail est remis au Travailleur (art. 140).</p>`),
    art('Formalités et litiges', `<p>${c.Type === 'CDD' ? 'Le présent contrat est établi par écrit et déposé à l\'inspection du travail avant tout début d\'exécution (art. 99). ' : c.Type === 'Stage' ? 'Le présent contrat est établi par écrit et déposé à l\'inspection du travail (art. 183). ' : ''}${foreign ? 'Le Travailleur étant de nationalité étrangère, le présent contrat est soumis au visa du Directeur général du Travail avant l\'embauche (art. 105). ' : ''}${minor ? 'Le Travailleur ayant moins de dix-huit ans, le contrat est signé par son représentant légal et visé par l\'inspecteur du travail avant exécution (art. 106). ' : ''}Tout différend relatif au présent contrat est soumis à la tentative de conciliation de l'inspection du travail territorialement compétente puis, à défaut, au tribunal du travail.</p>`)
  ].join('');
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${esc(title)} · ${esc(name(e))}</title><style>${CSS}</style></head><body>${header(er)}
    <h1>${title}</h1><div class="sub">Régi par la ${esc(doc.legal)}${c.Convention ? ' et la ' + esc(c.Convention) : ''} · Réf. ${esc(c.ContractID)}</div>
    ${parties(er, e)}<p><b>IL A ÉTÉ CONVENU ET ARRÊTÉ CE QUI SUIT :</b></p>${body}${signBlock(er, e, minor)}
    ${opts.withChecks && doc.checks && (doc.checks.warnings.length || doc.checks.steps.length) ? `<div class="check"><b>Aide-mémoire (à retirer avant signature)</b><ul>${[...doc.checks.warnings, ...doc.checks.steps].map((x) => '<li>' + esc(x) + '</li>').join('')}</ul></div>` : ''}
    </body></html>`;
  printHtml(html);
}

function printAmendment(doc) {
  const c = doc.contract, e = doc.employee, er = doc.employer, p = doc.parent || {};
  const ren = c.Kind === 'renewal';
  const title = ren ? 'RENOUVELLEMENT DU CONTRAT À DURÉE DÉTERMINÉE' : 'AVENANT DE PROLONGATION DU CONTRAT À DURÉE DÉTERMINÉE';
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${title}</title><style>${CSS}</style></head><body>${header(er)}
    <h1>${title}</h1><div class="sub">${ren ? 'Article 103' : 'Article 102'} de la ${esc(doc.legal)} · Réf. ${esc(c.ContractID)} · contrat initial ${esc(p.ContractID || c.ParentID)}</div>
    ${parties(er, e)}<p><b>IL A ÉTÉ CONVENU CE QUI SUIT :</b></p>
    <h2>Article 1 — Objet</h2><p>Les parties sont liées par un contrat à durée déterminée conclu le ${d(p.StartDate)} pour un emploi de ${esc(c.Position)}, venant à échéance le ${d(p.EndDate)}, pour le motif suivant : ${esc(p.Motive || c.Motive)}${p.ReplacedPerson ? ' de ' + esc(p.ReplacedPerson) : ''}.</p>
    <h2>Article 2 — ${ren ? 'Renouvellement' : 'Prolongation'}</h2>
    <p>${ren ? `D'un commun accord, à l'échéance, les parties conviennent de conclure un nouveau contrat à durée déterminée du <b>${d(c.StartDate)}</b> au <b>${d(c.EndDate)}</b> inclus, aux mêmes conditions que le contrat initial sauf stipulation contraire ci-dessous.` : `Pour le motif objectif suivant : <b>${esc(c.MotiveDetail)}</b>, le contrat est prolongé du <b>${d(c.StartDate)}</b> au <b>${d(c.EndDate)}</b> inclus. La prolongation n'excède pas la durée initialement prévue.`}</p>
    <p>Ce ${ren ? 'renouvellement' : 'cette prolongation'} est unique : le contrat ne pourra plus être ni renouvelé ni prolongé (art. 100). La durée totale des contrats à durée déterminée conclus avec l'Employeur ne dépasse pas quatre ans.</p>
    <h2>Article 3 — Rémunération et autres conditions</h2><p>Salaire mensuel de base : <b>${money(c.BaseSalary)}</b>${words(c.BaseSalary)}. Les autres clauses du contrat initial demeurent inchangées.</p>
    <h2>Article 4 — Formalités</h2><p>Le présent acte est établi par écrit et déposé à l'inspection du travail avant son exécution.</p>
    ${signBlock(er, e, false)}</body></html>`;
  printHtml(html);
}

function printService(doc) {
  const c = doc.contract, e = doc.employee, er = doc.employer;
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Contrat de prestation de services</title><style>${CSS}</style></head><body>${header(er)}
    <h1>CONTRAT DE PRESTATION DE SERVICES</h1><div class="sub">Contrat civil — ce n'est pas un contrat de travail · Réf. ${esc(c.ContractID)}</div>
    ${parties(er, e).replace('« le Travailleur »', '« le Prestataire »').replace('« l\'Employeur »', '« le Client »')}
    <h2>Article 1 — Objet</h2><p>Le Prestataire réalise pour le Client la prestation suivante : <b>${esc(c.Position)}</b>${c.ExtraClauses ? ' — ' + esc(c.ExtraClauses) : ''}.</p>
    <h2>Article 2 — Durée</h2><p>Du <b>${d(c.StartDate)}</b>${c.EndDate ? ' au <b>' + d(c.EndDate) + '</b>' : ', pour une durée indéterminée, résiliable par chaque partie moyennant un préavis de quinze jours par écrit'}.</p>
    <h2>Article 3 — Indépendance</h2><p>Le Prestataire organise librement son travail et les moyens à mettre en œuvre ; il n'est soumis à aucun horaire ni lien de subordination. Il reste libre de travailler pour d'autres clients.</p>
    <h2>Article 4 — Prix</h2><p>Le Client verse au Prestataire <b>${money(c.BaseSalary)}</b>${words(c.BaseSalary)} par mois, sur présentation d'un état de paiement, sous déduction de la retenue à la source (BRS) déclarée et versée par le Client à l'administration fiscale.</p>
    <h2>Article 5 — Responsabilité et confidentialité</h2><p>Le Prestataire est responsable de la bonne exécution de sa prestation et garde confidentielles les informations dont il a connaissance chez le Client.</p>
    <h2>Article 6 — Litiges</h2><p>À défaut d'accord amiable, tout litige relève des juridictions compétentes de ${esc(er.city || 'Dakar')}.</p>
    ${signBlock(er, e, false).replace("L'Employeur", 'Le Client').replace('Le Travailleur', 'Le Prestataire').replace(/<p class="small" style="margin-top:18px">[\s\S]*<\/p>/, '')}</body></html>`;
  printHtml(html);
}

/** Certificat de travail (art. 140) : dates d'entrée et de sortie, emplois occupés, catégorie ; rien d'autre. */
export function printCertificate(data) {
  const e = data.employee, er = data.employer;
  const jobs = data.contracts.length ? data.contracts.map((c) => `<li>${esc(c.Position || e.Position)} — catégorie ${esc(c.EmpCategory || e.EmpCategory || '')}${c.Classification ? ' (' + esc(c.Classification) + ')' : ''}, du ${d(c.StartDate)}${c.EndDate || c.EndedDate ? ' au ' + d(c.EndedDate || c.EndDate) : ''}</li>`).join('') : `<li>${esc(e.Position)} — catégorie ${esc(e.EmpCategory || '')}</li>`;
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Certificat de travail · ${esc(name(e))}</title><style>${CSS}</style></head><body>${header(er)}
    <h1 style="margin-top:30px">CERTIFICAT DE TRAVAIL</h1><div class="sub">Article 140 de la loi n° 2026-18 portant Code du travail</div>
    <p style="margin-top:24px">Je soussigné(e), ${esc(er.owner || '……………………')}, agissant pour le compte de <b>${esc(er.name)}</b>${er.address ? ', ' + esc(er.address) : ''}, certifie que ${civ(e)} <b>${esc(name(e))}</b>, né(e) le ${d(e.BirthDate)}${e.BirthPlace ? ' à ' + esc(e.BirthPlace) : ''}, a été employé(e) dans notre établissement</p>
    <p>du <b>${d(e.HireDate)}</b> au <b>${d(e.ExitDate)}</b>,</p><p>en qualité de :</p><ul>${jobs}</ul>
    <p>En foi de quoi, le présent certificat lui est délivré pour servir et valoir ce que de droit.</p>
    <p style="margin-top:20px">Fait à ${esc(er.city || 'Dakar')}, le ${d(new Date().toISOString())}.</p>
    <div class="sign"><div></div><div>Pour l'Employeur<br><span class="small">(nom, qualité, cachet et signature)</span><div class="box"></div></div></div>
    <p class="small" style="margin-top:26px">Certificat exempt de droits de timbre et d'enregistrement (art. 140).</p></body></html>`;
  printHtml(html);
}
