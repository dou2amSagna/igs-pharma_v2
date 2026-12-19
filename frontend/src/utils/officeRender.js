/** Rendu A4 de l'assistance administrative (repris d'IGS en ligne, lib/core.js) : modèles de lettres, papier à en-tête
 *  (300 dpi, PDF, Word), bibliothèques PDF pour le cachet et la signature. */
import { SIGNATURE } from './brand.js';
const LT_SAL = 'Nous vous prions d\'agréer, Madame, Monsieur, l\'expression de nos salutations distinguées.';
const LT_TPLS = [
  { k: 'ouvCompte', cat: 'Grossistes et fournisseurs', t: 'Demande d\'ouverture de compte', to: 'Monsieur le Directeur commercial\n{grossiste}\nDakar', subj: 'Demande d\'ouverture de compte client', f: [{ k: 'grossiste', l: 'Grossiste', list: 'sup', d: 'Laborex Sénégal' }, { k: 'autorisation', l: 'N° d\'autorisation d\'exploitation', d: '[n°]' }],
    body: `Monsieur le Directeur,

Nous avons l'honneur de solliciter l'ouverture d'un compte client au nom de la {pharmacie}, sise {adresse}.

Titulaire de l'autorisation d'exploitation n° {autorisation}, notre officine souhaite s'approvisionner régulièrement auprès de vos services en spécialités pharmaceutiques, médicaments génériques et produits de parapharmacie.

Vous trouverez ci-joint les pièces nécessaires à l'étude de notre dossier : copie de l'autorisation d'exploitation, NINEA, registre du commerce et relevé d'identité bancaire. Nous restons à votre disposition pour convenir des conditions de livraison et de paiement.

Dans l'attente d'une suite favorable, nous vous prions d'agréer, Monsieur le Directeur, l'expression de nos salutations distinguées.` },
  { k: 'reclam', cat: 'Grossistes et fournisseurs', t: 'Réclamation sur une livraison', to: 'Service clients\n{grossiste}', subj: 'Réclamation · livraison du {dateLiv}, facture n° {facture}', f: [{ k: 'grossiste', l: 'Grossiste', list: 'sup', d: 'Laborex Sénégal' }, { k: 'facture', l: 'N° de facture ou de bon de livraison', d: '[n°]' }, { k: 'dateLiv', l: 'Date de livraison', type: 'date' }, { k: 'probleme', l: 'Anomalies constatées', type: 'area', d: '- [quantité] boîte(s) manquante(s) de [produit]\n- [quantité] boîte(s) endommagée(s) de [produit]' }],
    body: `Madame, Monsieur,

Nous accusons réception de votre livraison du {dateLiv} correspondant à la facture n° {facture}.

À la vérification, nous avons constaté les anomalies suivantes :
{probleme}

Nous vous prions de bien vouloir procéder au remplacement des produits concernés ou, à défaut, de nous adresser un avoir du montant correspondant. Les produits litigieux sont tenus à la disposition de votre livreur.

Nous vous remercions de votre diligence. ${LT_SAL}` },
  { k: 'perimes', cat: 'Grossistes et fournisseurs', t: 'Demande de reprise de produits périmés', to: 'Service commercial\n{grossiste}', subj: 'Demande de reprise de produits périmés ou proches de la péremption', f: [{ k: 'grossiste', l: 'Grossiste', list: 'sup', d: 'Laborex Sénégal' }, { k: 'liste', l: 'Produits concernés', type: 'area', d: '- [produit] · lot [n°] · [quantité] boîte(s) · péremption [mois/année]' }, { k: 'montant', l: 'Valeur totale (FCFA)', type: 'money' }],
    body: `Madame, Monsieur,

Dans le cadre de la gestion de notre stock, nous avons identifié des produits acquis auprès de vos services, périmés ou arrivant prochainement à péremption :
{liste}

La valeur de ces produits s'élève à {montant}. Nous sollicitons leur reprise contre un avoir à valoir sur nos prochaines commandes, conformément à nos conditions commerciales.

Les produits sont conditionnés et tenus à la disposition de votre représentant. ${LT_SAL}` },
  { k: 'resil', cat: 'Grossistes et fournisseurs', t: 'Résiliation d\'un contrat', to: '{prestataire}', subj: 'Résiliation du contrat de {objetContrat}', f: [{ k: 'prestataire', l: 'Prestataire', d: '[Nom du prestataire]' }, { k: 'objetContrat', l: 'Objet du contrat', d: 'maintenance' }, { k: 'dateContrat', l: 'Date du contrat', type: 'date' }, { k: 'dateFin', l: 'Date d\'effet de la résiliation', type: 'date' }],
    body: `Madame, Monsieur,

Par la présente, nous vous informons de notre décision de résilier le contrat de {objetContrat} conclu le {dateContrat} entre votre société et la {pharmacie}.

Conformément aux dispositions contractuelles relatives au préavis, cette résiliation prendra effet le {dateFin}. Nous vous remercions de bien vouloir nous adresser le solde de tout compte et de procéder, le cas échéant, à la récupération de votre matériel.

${LT_SAL}` },
  { k: 'convIPM', cat: 'IPM, assurances et clients', t: 'Demande de convention tiers payant', to: 'Monsieur le Gérant\n{organisme}', subj: 'Demande de convention de tiers payant', f: [{ k: 'organisme', l: 'IPM ou assurance', list: 'ins', d: '[IPM]' }],
    body: `Monsieur le Gérant,

La {pharmacie}, située {adresse}, sollicite la signature d'une convention de tiers payant avec votre institution, afin de permettre à vos adhérents et à leurs ayants droit de bénéficier de la délivrance de leurs médicaments sans avance de frais.

Notre officine est ouverte {horaires} et assure les gardes selon le planning de la zone. Nous nous engageons à respecter les taux de prise en charge, les procédures de contrôle et les délais de facturation que vous fixerez.

Nous restons à votre disposition pour toute rencontre. Veuillez agréer, Monsieur le Gérant, l'expression de nos salutations distinguées.` },
  { k: 'relanceIPM', cat: 'IPM, assurances et clients', t: 'Relance de factures tiers payant', to: 'Monsieur le Gérant\n{organisme}', subj: 'Relance · factures tiers payant impayées ({periode})', f: [{ k: 'organisme', l: 'IPM ou assurance', list: 'ins', d: '[IPM]' }, { k: 'periode', l: 'Période', d: '[mois] ' + new Date().getFullYear() }, { k: 'montant', l: 'Montant dû (FCFA)', type: 'money' }, { k: 'factures', l: 'Références des factures', type: 'area', d: '- Facture n° [n°] du [date] : [montant]' }],
    body: `Monsieur le Gérant,

Sauf erreur de notre part, les factures de tiers payant ci-dessous, relatives à la période {periode}, restent impayées à ce jour :
{factures}

Le montant total dû s'élève à {montant}. Les bordereaux et les ordonnances correspondants vous ont été transmis dans les délais.

Nous vous saurions gré de bien vouloir procéder au règlement dans les meilleurs délais, par virement ou par chèque à l'ordre de la {pharmacie}. Si ce règlement a été effectué entre-temps, nous vous prions de ne pas tenir compte de la présente.

Veuillez agréer, Monsieur le Gérant, l'expression de nos salutations distinguées.` },
  { k: 'relanceCli', cat: 'IPM, assurances et clients', t: 'Relance d\'un client (crédit)', to: '{civ} {client}', subj: 'Rappel de solde à régler', f: [{ k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'client', l: 'Client', list: 'cli', d: '[Nom du client]' }, { k: 'montant', l: 'Solde dû (FCFA)', type: 'money' }, { k: 'depuis', l: 'Depuis le', type: 'date' }],
    body: `{civ},

Nous nous permettons de vous rappeler qu'un solde de {montant} reste dû à notre officine depuis le {depuis}, au titre de délivrances effectuées à crédit.

Nous vous remercions de bien vouloir passer le régler à la pharmacie, ou par Wave ou Orange Money au {tel}. Si vous avez déjà effectué ce règlement, nous vous prions de ne pas tenir compte de ce rappel.

Nous vous remercions de votre confiance et vous prions d'agréer, {civ}, nos salutations distinguées.` },
  { k: 'fermeture', cat: 'Administration et autorités', t: 'Information de fermeture temporaire', to: 'Monsieur le Président\nConseil de l\'Ordre des Pharmaciens du Sénégal\nDakar', subj: 'Information de fermeture temporaire de l\'officine', f: [{ k: 'du', l: 'Du', type: 'date' }, { k: 'au', l: 'Au', type: 'date' }, { k: 'motif', l: 'Motif', d: 'travaux de réaménagement' }, { k: 'remplacant', l: 'Pharmacie assurant la continuité', d: '[Pharmacie voisine]' }],
    body: `Monsieur le Président,

J'ai l'honneur de porter à votre connaissance que la {pharmacie}, sise {adresse}, sera exceptionnellement fermée du {du} au {au}, pour cause de {motif}.

Pendant cette période, la continuité du service aux patients sera assurée par la {remplacant}. Une affiche d'information sera apposée à l'entrée de l'officine, et nos obligations de garde seront reprises dès la réouverture.

Je reste à votre disposition pour tout complément d'information et vous prie d'agréer, Monsieur le Président, l'expression de ma haute considération.` },
  { k: 'perteVol', cat: 'Administration et autorités', t: 'Déclaration de perte ou de vol de produits', to: 'Monsieur le Directeur général\nAgence sénégalaise de Réglementation Pharmaceutique (ARP)\nDakar', subj: 'Déclaration de {nature} de produits pharmaceutiques', f: [{ k: 'nature', l: 'Nature', d: 'vol' }, { k: 'dateFait', l: 'Date des faits', type: 'date' }, { k: 'produits', l: 'Produits concernés', type: 'area', d: '- [produit] · lot [n°] · [quantité]' }, { k: 'plainte', l: 'Plainte (commissariat, n°)', d: '[commissariat], récépissé n° [n°]' }],
    body: `Monsieur le Directeur général,

Je vous informe qu'un {nature} de produits pharmaceutiques a été constaté le {dateFait} à la {pharmacie}, sise {adresse}.

Les produits concernés sont les suivants :
{produits}

Une plainte a été déposée auprès du {plainte}. Le registre des stupéfiants et les stocks ont été vérifiés et mis à jour ; les mesures nécessaires ont été prises pour renforcer la sécurité de l'officine.

Je tiens à votre disposition tout document utile et vous prie d'agréer, Monsieur le Directeur général, l'expression de ma haute considération.` },
  { k: 'banque', cat: 'Administration et autorités', t: 'Demande de facilité de caisse', to: 'Monsieur le Directeur d\'agence\n{banque}', subj: 'Demande de facilité de caisse', f: [{ k: 'banque', l: 'Banque', d: '[Banque]' }, { k: 'montant', l: 'Montant (FCFA)', type: 'money' }, { k: 'duree', l: 'Durée', d: '12 mois' }],
    body: `Monsieur le Directeur,

Cliente de votre agence, la {pharmacie} sollicite la mise en place d'une facilité de caisse d'un montant de {montant} pour une durée de {duree}.

Cette facilité est destinée à financer le décalage de trésorerie lié aux délais de règlement des organismes de tiers payant (IPM et assurances) et à constituer les stocks nécessaires pendant les périodes de forte demande.

Nous joignons nos derniers états financiers et le relevé de nos encaissements, et restons à votre disposition pour un entretien. Veuillez agréer, Monsieur le Directeur, l'expression de nos salutations distinguées.` },
  { k: 'procuration', cat: 'Administration et autorités', kind: 'attest', t: 'Procuration', subj: 'PROCURATION', f: [{ k: 'mandataire', l: 'Mandataire (nom complet)', d: '[Prénom Nom]' }, { k: 'piece', l: 'Pièce d\'identité du mandataire', d: 'CNI n° [n°]' }, { k: 'objet', l: 'Objet de la procuration', d: 'retirer en mon nom les commandes et le courrier de l\'officine' }, { k: 'validite', l: 'Valable jusqu\'au', type: 'date' }],
    body: `Je soussigné(e), {signataire}, {qualite} de la {pharmacie}, sise {adresse},

donne par la présente procuration à {mandataire}, titulaire de la pièce d'identité {piece}, pour {objet}.

La présente procuration est valable jusqu'au {validite}.` },
  { k: 'remerciement', cat: 'Administration et autorités', t: 'Lettre de remerciement', to: '{destinataire}', subj: 'Remerciements', f: [{ k: 'destinataire', l: 'Destinataire', d: '[Nom, fonction, structure]' }, { k: 'occasion', l: 'Pour', d: 'votre soutien lors de notre journée de sensibilisation' }],
    body: `Madame, Monsieur,

Au nom de toute l'équipe de la {pharmacie}, je tiens à vous adresser mes sincères remerciements pour {occasion}.

Votre engagement contribue directement à la qualité du service que nous rendons chaque jour à nos patients. Nous serons heureux de poursuivre cette collaboration.

Je vous prie d'agréer, Madame, Monsieur, l'expression de ma considération distinguée.` },
  { k: 'attTravail', cat: 'Personnel', kind: 'attest', t: 'Attestation de travail', subj: 'ATTESTATION DE TRAVAIL', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }],
    body: `Je soussigné(e), {signataire}, {qualite} de la {pharmacie}, sise {adresse}, atteste que {civ} {employe}, matricule {matricule}, est employé(e) au sein de notre officine depuis le {embauche} en qualité de {poste}, sous contrat {contrat}.

En foi de quoi, la présente attestation lui est délivrée, sur sa demande, pour servir et valoir ce que de droit.` },
  { k: 'certTravail', cat: 'Personnel', kind: 'attest', t: 'Certificat de travail', subj: 'CERTIFICAT DE TRAVAIL', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'dateFin', l: 'Date de fin de contrat', type: 'date' }],
    body: `Je soussigné(e), {signataire}, {qualite} de la {pharmacie}, sise {adresse}, certifie que {civ} {employe}, matricule {matricule}, a été employé(e) dans notre officine du {embauche} au {dateFin}, en qualité de {poste}.

{civ} {employe} nous quitte libre de tout engagement.

Le présent certificat lui est délivré pour servir et valoir ce que de droit.` },
  { k: 'conge', cat: 'Personnel', t: 'Autorisation de congé', to: '{civ} {employe}\n{poste}', subj: 'Autorisation de congé', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'du', l: 'Du', type: 'date' }, { k: 'au', l: 'Au', type: 'date' }, { k: 'jours', l: 'Nombre de jours', d: '[nombre]' }, { k: 'reprise', l: 'Date de reprise', type: 'date' }],
    body: `{civ},

Faisant suite à votre demande, nous avons le plaisir de vous informer que votre congé annuel est accordé du {du} au {au} inclus, soit {jours} jours ouvrables.

Vous êtes attendu(e) à votre poste le {reprise} à l'heure habituelle. Nous vous remercions de bien vouloir organiser la passation de vos tâches en cours avant votre départ.

Nous vous souhaitons un excellent congé.` },
  { k: 'explication', cat: 'Personnel', t: 'Demande d\'explication', to: '{civ} {employe}\n{poste}', subj: 'Demande d\'explication', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'dateFait', l: 'Date des faits', type: 'date' }, { k: 'faits', l: 'Faits reprochés', type: 'area', d: '[description précise des faits]' }, { k: 'delai', l: 'Délai de réponse', d: '48 heures' }],
    body: `{civ},

Il nous a été rapporté que le {dateFait}, les faits suivants se sont produits :
{faits}

Nous vous demandons de bien vouloir nous fournir, par écrit et dans un délai de {delai} à compter de la réception de la présente, toutes les explications que vous jugerez utiles sur ces faits.

Veuillez agréer, {civ}, nos salutations.` },
  { k: 'avertissement', cat: 'Personnel', t: 'Avertissement', to: '{civ} {employe}\n{poste}', subj: 'Avertissement', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'dateFait', l: 'Date des faits', type: 'date' }, { k: 'faits', l: 'Faits reprochés', type: 'area', d: '[description précise des faits]' }],
    body: `{civ},

Malgré la demande d'explication qui vous a été adressée, les faits survenus le {dateFait} restent établis :
{faits}

Un tel comportement est contraire au règlement intérieur et aux règles de fonctionnement de l'officine. Nous vous notifions par la présente un avertissement, qui sera versé à votre dossier.

Nous comptons sur vous pour que de tels faits ne se reproduisent pas ; à défaut, nous serions amenés à envisager une sanction plus sévère.

Veuillez agréer, {civ}, nos salutations.` },
  { k: 'convocation', cat: 'Personnel', t: 'Convocation à un entretien', to: '{civ} {employe}\n{poste}', subj: 'Convocation à un entretien', f: [{ k: 'emp', l: 'Employé', type: 'emp' }, { k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'dateRdv', l: 'Date', type: 'date' }, { k: 'heure', l: 'Heure', d: '10 h 00' }, { k: 'objet', l: 'Objet de l\'entretien', d: 'faire le point sur votre activité' }],
    body: `{civ},

Nous vous prions de bien vouloir vous présenter le {dateRdv} à {heure}, au bureau du pharmacien titulaire, pour un entretien ayant pour objet de {objet}.

Vous pouvez vous faire assister, lors de cet entretien, par une personne de votre choix appartenant au personnel de l'officine ou par un délégué du personnel.

Veuillez agréer, {civ}, nos salutations.` },
  { k: 'noteService', cat: 'Personnel', t: 'Note de service', to: 'À l\'attention de tout le personnel', subj: '{objet}', f: [{ k: 'objet', l: 'Objet', d: 'Organisation des gardes' }, { k: 'texte', l: 'Contenu', type: 'area', d: 'À compter du [date], [décision ou consigne].' }],
    body: `NOTE DE SERVICE

{texte}

Chacun est tenu de respecter strictement la présente note, qui prend effet dès sa diffusion. Je compte sur l'engagement de tous.` },
  { k: 'stage', cat: 'Personnel', kind: 'attest', t: 'Attestation de stage', subj: 'ATTESTATION DE STAGE', f: [{ k: 'civ', l: 'Civilité', type: 'civ', d: 'Madame' }, { k: 'stagiaire', l: 'Stagiaire', d: '[Prénom Nom]' }, { k: 'ecole', l: 'Établissement', d: '[École ou faculté]' }, { k: 'du', l: 'Du', type: 'date' }, { k: 'au', l: 'Au', type: 'date' }],
    body: `Je soussigné(e), {signataire}, {qualite} de la {pharmacie}, atteste que {civ} {stagiaire}, étudiant(e) à {ecole}, a effectué un stage pratique au sein de notre officine du {du} au {au}.

Durant ce stage, {civ} {stagiaire} a participé à la réception des commandes, à la gestion du stock, à la délivrance des médicaments sous la supervision d'un pharmacien et au conseil aux patients. Nous avons apprécié son sérieux et sa ponctualité.

La présente attestation est délivrée pour servir et valoir ce que de droit.` },
  { k: 'promesse', cat: 'Personnel', t: 'Promesse d\'embauche', to: '{civ} {candidat}', subj: 'Promesse d\'embauche', f: [{ k: 'civ', l: 'Civilité', type: 'civ', d: 'Monsieur' }, { k: 'candidat', l: 'Candidat', d: '[Prénom Nom]' }, { k: 'poste', l: 'Poste', d: 'Vendeur en pharmacie' }, { k: 'contrat', l: 'Type de contrat', d: 'CDD de 12 mois' }, { k: 'debut', l: 'Date de prise de fonction', type: 'date' }, { k: 'salaire', l: 'Salaire brut mensuel (FCFA)', type: 'money' }],
    body: `{civ},

Suite à nos entretiens, nous avons le plaisir de vous confirmer notre intention de vous engager au sein de la {pharmacie} en qualité de {poste}, dans le cadre d'un {contrat}.

Votre prise de fonction est prévue le {debut}, moyennant un salaire brut mensuel de {salaire}, auquel s'ajouteront les indemnités prévues par la convention collective applicable. Un contrat de travail précisant l'ensemble des conditions vous sera remis le jour de votre arrivée.

Nous vous prions de nous retourner un exemplaire de la présente, daté et signé, pour accord. Veuillez agréer, {civ}, nos salutations distinguées.` },
];
/** Mise en page d'une lettre (mm) : liste d'opérations par page, partagée par l'aperçu et le PDF. */
function ltLayout(pdf, L, Lt) {
  const clean = (t) => String(t || '').replace(/[\u202f\u2009\u00a0]/g, ' ').replace(/[\u2018\u2019]/g, "'");
  Lt = Object.assign({}, Lt, { to: clean(Lt.to), subj: clean(Lt.subj), body: clean(Lt.body), place: clean(Lt.place), signer: clean(Lt.signer), signTitle: clean(Lt.signTitle) });
  const top = L.hH + 12, bot = 297 - L.fH - 10, X0 = 22, X1 = 190, W = X1 - X0, lh = 5.3, pages = [[]]; let y = top, pg = pages[0];
  const fits = (h) => { if (y + h > bot) { pg = []; pages.push(pg); y = top; } };
  const txt = (t, x, o) => { pdf.setFont('helvetica', o && o.bold ? 'bold' : 'normal'); pdf.setFontSize((o && o.size) || 11); return pdf.splitTextToSize(t, (o && o.w) || W); };
  const line = (t, x, o) => { fits(lh); pg.push(Object.assign({ t, x, y }, o || {})); y += (o && o.lh) || lh; };
  if (Lt.kind !== 'attest') {
    line(Lt.place, X1, { align: 'right' }); y += 4;
    String(Lt.to || '').split('\n').forEach((l) => txt(l, 0, { w: X1 - 110 }).forEach((s) => line(s, 110))); y += 8;
    if (Lt.subj) txt('Objet : ' + Lt.subj, 0, { bold: true }).forEach((s) => line(s, X0, { bold: true })); y += 6;
  } else { y += 6; txt(Lt.subj || '', 0, { bold: true, size: 15 }).forEach((s) => line(s, 105, { bold: true, size: 15, align: 'center', lh: 8, underline: true })); y += 10; }
  String(Lt.body || '').replace(/\r/g, '').split('\n').forEach((p) => {
    if (!p.trim()) { y += lh * 0.7; return; }
    const bullet = /^\s*[-•]\s+/.test(p), t = p.replace(/^\s*[-•]\s+/, ''), parts = txt(t, 0, { w: bullet ? W - 6 : W });
    parts.forEach((s, i) => line(s, bullet ? X0 + 6 : X0, { bul: bullet && i === 0 ? X0 + 1.5 : 0, just: !bullet && i < parts.length - 1, w: bullet ? W - 6 : W }));
  });
  y += 6; if (Lt.kind === 'attest') { line(Lt.place, X1, { align: 'right' }); y += 4; }
  const sigH = Lt.sigC ? 44 : 14; fits(sigH + 12);
  line(Lt.signTitle || '', 150, { bold: true, align: 'center' }); if (Lt.signer) line(Lt.signer, 150, { align: 'center' });
  if (Lt.sigC) { pg.push({ img: Lt.sigC, x: 150 - 26, y: y, w: 52, h: 38.5 }); y += 40; }
  return pages;
}
/* ===== Papier à en-tête : rendu en 300 dpi (aperçu, PDF, Word et impression identiques) ===== */
const LH_MODELS = [{ k: 'classique', l: 'Classique' }, { k: 'moderne', l: 'Moderne' }, { k: 'elegant', l: 'Élégant' }, { k: 'vague', l: 'Vague' }];
const LH_COLORS = [['#14B8A6', '#1B3A5C', 'Turquoise et bleu nuit'], ['#17A673', '#0B4A3A', 'Vert pharmacie'], ['#2E8B8B', '#1B475D', 'Bleu pétrole'], ['#E76F51', '#5B2333', 'Corail et bordeaux'], ['#C9A227', '#1B1E33', 'Or et nuit'], ['#3B82F6', '#1E3A8A', 'Bleu']];
const LH_K = 300 / 25.4; // pixels par millimètre
function lhImg(src) { return new Promise((ok) => { if (!src) return ok(null); const im = new Image(); im.onload = () => ok(im); im.onerror = () => ok(null); im.src = src; }); }
function lhCross(g, cx, cy, s, col) { const a = s / 3; g.fillStyle = col; g.beginPath(); g.moveTo(cx - a / 2, cy - s / 2); g.lineTo(cx + a / 2, cy - s / 2); g.lineTo(cx + a / 2, cy - a / 2); g.lineTo(cx + s / 2, cy - a / 2); g.lineTo(cx + s / 2, cy + a / 2); g.lineTo(cx + a / 2, cy + a / 2); g.lineTo(cx + a / 2, cy + s / 2); g.lineTo(cx - a / 2, cy + s / 2); g.lineTo(cx - a / 2, cy + a / 2); g.lineTo(cx - s / 2, cy + a / 2); g.lineTo(cx - s / 2, cy - a / 2); g.lineTo(cx - a / 2, cy - a / 2); g.closePath(); g.fill(); }
function lhRR(g, x, y, w, h, r) { g.beginPath(); g.moveTo(x + r, y); g.arcTo(x + w, y, x + w, y + h, r); g.arcTo(x + w, y + h, x, y + h, r); g.arcTo(x, y + h, x, y, r); g.arcTo(x, y, x + w, y, r); g.closePath(); }
/** Texte en mm ; réduit la police si le texte dépasse maxW (mm). */
function lhText(g, t, x, y, mm, o) {
  if (!t) return; o = o || {}; const K = LH_K; let size = mm * K; const fam = o.serif ? 'Georgia, "Times New Roman", serif' : 'Arial, Helvetica, sans-serif', st = (o.italic ? 'italic ' : '') + (o.bold ? 'bold ' : '');
  g.font = st + size + 'px ' + fam; if (o.max) while (g.measureText(t).width > o.max * K && size > 8) { size *= 0.95; g.font = st + size + 'px ' + fam; }
  g.fillStyle = o.color || '#1d2733'; g.textAlign = o.align || 'left'; g.textBaseline = 'alphabetic'; if (o.spacing) g.letterSpacing = o.spacing + 'px'; g.fillText(t, x * K, y * K); if (o.spacing) g.letterSpacing = '0px';
}
function lhLogo(g, im, x, y, w, h, col) { const K = LH_K; if (im) { const r = Math.min(w / im.naturalWidth, h / im.naturalHeight), dw = im.naturalWidth * r, dh = im.naturalHeight * r; g.drawImage(im, (x + (w - dw) / 2) * K, (y + (h - dh) / 2) * K, dw * K, dh * K); } else lhCross(g, (x + w / 2) * K, (y + h / 2) * K, Math.min(w, h) * 0.82 * K, col); }
function lhCanvas(wmm, hmm) { const c = document.createElement('canvas'); c.width = Math.round(wmm * LH_K); c.height = Math.round(hmm * LH_K); return c; }
/** Calques de la page : en-tête, pied, filigrane, cachet (canevas + position en mm). */
async function lhLayers(o) {
  const logo = o.logo ? await lhImg(o.logoSrc) : null, c1 = o.c1 || '#14B8A6', c2 = o.c2 || '#1B3A5C', K = LH_K, W = 210;
  const contacts = [o.phone && 'Tél. ' + o.phone, o.wa && 'WhatsApp ' + o.wa, o.email].filter(Boolean), foot1 = [o.address, o.hours].filter(Boolean).join('  ·  '), foot2 = [o.ids].filter(Boolean).join('  ·  ');
  let head, foot, hH, fH;
  if (o.model === 'moderne') {
    hH = 36; head = lhCanvas(W, hH); let g = head.getContext('2d');
    g.fillStyle = c2; g.fillRect(0, 0, W * K, 30 * K); g.fillStyle = c1; g.beginPath(); g.moveTo(150 * K, 0); g.lineTo(W * K, 0); g.lineTo(W * K, 30 * K); g.lineTo(122 * K, 30 * K); g.closePath(); g.fill();
    g.globalAlpha = 0.18; g.fillStyle = '#fff'; g.beginPath(); g.moveTo(166 * K, 0); g.lineTo(W * K, 0); g.lineTo(W * K, 30 * K); g.lineTo(140 * K, 30 * K); g.closePath(); g.fill(); g.globalAlpha = 1;
    g.fillStyle = c1; g.fillRect(0, 30 * K, W * K, 1.4 * K);
    let x = 14; if (o.logo) { g.fillStyle = '#fff'; lhRR(g, 12 * K, 4 * K, 22 * K, 22 * K, 3 * K); g.fill(); lhLogo(g, logo, 13.5, 5.5, 19, 19, c1); x = 40; }
    lhText(g, o.name, x, 13.5, 7, { bold: true, color: '#fff', max: 116 - x }); lhText(g, o.title, x, 19.5, 3.7, { color: '#fff', max: 112 - x }); lhText(g, o.tagline, x, 25, 3.2, { italic: true, color: 'rgba(255,255,255,.85)', max: 112 - x });
    contacts.forEach((t, i) => lhText(g, t, 198, 10 + i * 5.6, 3.3, { color: '#fff', align: 'right', bold: i === 0, max: 70 }));
    fH = 16; foot = lhCanvas(W, fH); g = foot.getContext('2d'); g.fillStyle = c1; g.fillRect(0, 5 * K, W * K, 1 * K); g.fillStyle = c2; g.fillRect(0, 6 * K, W * K, 10 * K);
    lhText(g, foot1, 105, 10.4, 2.9, { color: '#fff', align: 'center', max: 186 }); lhText(g, foot2, 105, 14, 2.6, { color: 'rgba(255,255,255,.8)', align: 'center', max: 186 });
  } else if (o.model === 'elegant') {
    hH = 47; head = lhCanvas(W, hH); let g = head.getContext('2d');
    if (o.logo) lhLogo(g, logo, 92, 5, 26, 20, c1);
    lhText(g, (o.name || '').toUpperCase(), 105, o.logo ? 33 : 20, 6.4, { serif: true, bold: true, color: c2, align: 'center', max: 180, spacing: 4 });
    lhText(g, o.title, 105, o.logo ? 38.6 : 26, 3.6, { serif: true, italic: true, color: c1, align: 'center', max: 170 });
    const ly = o.logo ? 42.5 : 30; g.fillStyle = c2; g.fillRect(30 * K, ly * K, 150 * K, 0.35 * K); g.fillRect(30 * K, (ly + 1.1) * K, 150 * K, 0.18 * K);
    g.fillStyle = '#fff'; g.fillRect(98 * K, (ly - 2.6) * K, 14 * K, 6.4 * K); lhCross(g, 105 * K, (ly + 0.6) * K, 4.6 * K, c1);
    if (!o.logo) hH = 36;
    if (!o.logo) { const h2 = lhCanvas(W, hH); h2.getContext('2d').drawImage(head, 0, 0); head = h2; }
    fH = 23; foot = lhCanvas(W, fH); g = foot.getContext('2d'); g.fillStyle = c2; g.fillRect(30 * K, 4 * K, 150 * K, 0.18 * K); g.fillRect(30 * K, 5.1 * K, 150 * K, 0.35 * K);
    lhText(g, o.tagline, 105, 10.4, 3.2, { serif: true, italic: true, color: c1, align: 'center', max: 170 }); lhText(g, foot1, 105, 15, 2.9, { serif: true, color: '#3a4550', align: 'center', max: 180 }); lhText(g, [contacts.join('  ·  '), foot2].filter(Boolean).join('  ·  '), 105, 19.4, 2.7, { serif: true, color: '#5a6570', align: 'center', max: 186 });
  } else if (o.model === 'vague') {
    hH = 44; head = lhCanvas(W, hH); let g = head.getContext('2d'); let gr = g.createLinearGradient(0, 0, W * K, 0); gr.addColorStop(0, c2); gr.addColorStop(1, c1);
    g.fillStyle = c1; g.globalAlpha = 0.25; g.beginPath(); g.moveTo(0, 0); g.lineTo(W * K, 0); g.lineTo(W * K, 34 * K); g.bezierCurveTo(150 * K, 44 * K, 70 * K, 22 * K, 0, 40 * K); g.closePath(); g.fill(); g.globalAlpha = 1;
    g.fillStyle = gr; g.beginPath(); g.moveTo(0, 0); g.lineTo(W * K, 0); g.lineTo(W * K, 26 * K); g.bezierCurveTo(140 * K, 40 * K, 80 * K, 16 * K, 0, 34 * K); g.closePath(); g.fill();
    let x = 14; if (o.logo) { g.fillStyle = '#fff'; g.beginPath(); g.arc(26 * K, 15 * K, 11.5 * K, 0, 7); g.fill(); lhLogo(g, logo, 18, 7, 16, 16, c1); x = 42; }
    lhText(g, o.name, x, 14, 7, { bold: true, color: '#fff', max: 128 - x }); lhText(g, o.title, x, 20, 3.6, { color: '#fff', max: 124 - x });
    contacts.forEach((t, i) => lhText(g, t, 198, 8.5 + i * 5.2, 3.2, { color: '#fff', align: 'right', bold: i === 0, max: 64 }));
    lhText(g, o.tagline, 198, 41.5, 3.2, { italic: true, color: c2, align: 'right', max: 120 });
    fH = 26; foot = lhCanvas(W, fH); g = foot.getContext('2d'); gr = g.createLinearGradient(0, 0, W * K, 0); gr.addColorStop(0, c1); gr.addColorStop(1, c2);
    g.fillStyle = c1; g.globalAlpha = 0.25; g.beginPath(); g.moveTo(0, 4 * K); g.bezierCurveTo(70 * K, 14 * K, 140 * K, -4 * K, W * K, 8 * K); g.lineTo(W * K, fH * K); g.lineTo(0, fH * K); g.closePath(); g.fill(); g.globalAlpha = 1;
    g.fillStyle = gr; g.beginPath(); g.moveTo(0, 10 * K); g.bezierCurveTo(70 * K, 18 * K, 140 * K, 2 * K, W * K, 12 * K); g.lineTo(W * K, fH * K); g.lineTo(0, fH * K); g.closePath(); g.fill();
    lhText(g, foot1, 105, 20, 2.9, { color: '#fff', align: 'center', max: 186 }); lhText(g, foot2, 105, 23.8, 2.6, { color: 'rgba(255,255,255,.85)', align: 'center', max: 186 });
  } else { // classique
    hH = 42; head = lhCanvas(W, hH); let g = head.getContext('2d'); let x = 14;
    if (o.logo) { lhLogo(g, logo, 14, 8, 26, 26, c1); x = 45; }
    lhText(g, o.name, x, 18, 7.6, { bold: true, color: c2, max: 128 - x }); lhText(g, o.title, x, 25, 3.9, { color: '#3a4550', max: 124 - x }); lhText(g, o.tagline, x, 31, 3.4, { italic: true, color: c1, max: 124 - x });
    contacts.forEach((t, i) => lhText(g, t, 196, 16 + i * 5.3, 3.3, { color: '#3a4550', align: 'right', bold: i === 0, max: 64 }));
    g.fillStyle = c2; g.fillRect(14 * K, 37.4 * K, 182 * K, 0.45 * K); g.fillStyle = c1; g.fillRect(14 * K, 36.6 * K, 58 * K, 2 * K);
    fH = 19; foot = lhCanvas(W, fH); g = foot.getContext('2d'); g.fillStyle = c1; g.fillRect(14 * K, 4 * K, 182 * K, 0.35 * K); lhCross(g, 105 * K, 4.2 * K, 3.4 * K, c1);
    lhText(g, foot1, 105, 10, 2.9, { color: '#4a5560', align: 'center', max: 182 }); lhText(g, foot2, 105, 14.2, 2.7, { color: '#6a7580', align: 'center', max: 182 });
  }
  // filigrane
  let wm = null; const ws = o.wmSize || 120, op = Math.max(0.02, Math.min(0.3, (o.wmOp || 8) / 100));
  if (o.wm) { wm = { c: lhCanvas(ws, ws), x: (W - ws) / 2, y: (297 - ws) / 2 + 6, w: ws, h: ws }; const g = wm.c.getContext('2d'); g.globalAlpha = op;
    if (o.wm === 'logo' && logo) lhLogo(g, logo, 0, 0, ws, ws, c1);
    else if (o.wm === 'text') { g.translate(ws / 2 * K, ws / 2 * K); g.rotate(-Math.PI / 4); lhText(g, o.wmText || o.name, 0, 4, ws / 9, { bold: true, color: c2, align: 'center', max: ws * 1.35 }); }
    else lhCross(g, ws / 2 * K, ws / 2 * K, ws * 0.8 * K, c1); }
  // cachet et signature
  let stamp = null;
  if (o.stamp || (o.sign && o.signSrc)) { const sw = 62, sh = 46, sc = lhCanvas(sw, sh), g = sc.getContext('2d'); lhText(g, o.stampLabel, sw / 2, 4.2, 3.3, { bold: true, color: c2, align: 'center', max: sw });
    if (o.stamp) { const im = await lhImg(o.stampSrc); if (im) { g.globalAlpha = 0.9; lhLogo(g, im, sw / 2 - 2, 7, 34, 34, c1); g.globalAlpha = 1; } }
    if (o.sign && o.signSrc) { const im = await lhImg(o.signSrc); if (im) lhLogo(g, im, 4, 18, 40, 22, c2); }
    stamp = { c: sc, x: 210 - 14 - sw, y: 297 - fH - 6 - sh, w: sw, h: sh }; }
  return { head, foot, hH, fH, wm, stamp };
}
/** Fichier .zip minimal (sans compression) pour le .docx. */
function zipStore(files) {
  const T = zipStore.T || (zipStore.T = Array.from({ length: 256 }, (_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; }));
  const crc = (b) => { let c = 0xFFFFFFFF; for (let i = 0; i < b.length; i++) c = T[(c ^ b[i]) & 255] ^ (c >>> 8); return (c ^ 0xFFFFFFFF) >>> 0; };
  const enc = new TextEncoder(), parts = [], cen = []; let off = 0;
  for (const [name, data] of files) { const nb = enc.encode(name), b = typeof data === 'string' ? enc.encode(data) : data, c = crc(b);
    const h = new DataView(new ArrayBuffer(30)); h.setUint32(0, 0x04034b50, true); h.setUint16(4, 20, true); h.setUint16(6, 0x0800, true); h.setUint32(14, c, true); h.setUint32(18, b.length, true); h.setUint32(22, b.length, true); h.setUint16(26, nb.length, true);
    parts.push(new Uint8Array(h.buffer), nb, b);
    const d = new DataView(new ArrayBuffer(46)); d.setUint32(0, 0x02014b50, true); d.setUint16(4, 20, true); d.setUint16(6, 20, true); d.setUint16(8, 0x0800, true); d.setUint32(16, c, true); d.setUint32(20, b.length, true); d.setUint32(24, b.length, true); d.setUint16(28, nb.length, true); d.setUint32(42, off, true);
    cen.push(new Uint8Array(d.buffer), nb); off += 30 + nb.length + b.length; }
  const cs = cen.reduce((a, x) => a + x.length, 0), e = new DataView(new ArrayBuffer(22)); e.setUint32(0, 0x06054b50, true); e.setUint16(8, files.length, true); e.setUint16(10, files.length, true); e.setUint32(12, cs, true); e.setUint32(16, off, true);
  return new Blob([...parts, ...cen, new Uint8Array(e.buffer)], { type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' });
}
function lhPng(c) { const u = c.toDataURL('image/png'), b = atob(u.split(',')[1]), a = new Uint8Array(b.length); for (let i = 0; i < b.length; i++) a[i] = b.charCodeAt(i); return a; }
/** Document Word : en-tête et pied de page répétés, filigrane et cachet ancrés à la page, derrière le texte. */
function lhDocxBlob(L, o) {
  const E = 36000, NS = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"';
  const esc = (t) => String(t || '').replace(/[<>&"]/g, (m) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', '"': '&quot;' }[m]));
  let id = 1; const pic = (rid, x, y, w, h, nm) => { const n = id++, cx = Math.round(w * E), cy = Math.round(h * E);
    return '<w:r><w:drawing><wp:anchor distT="0" distB="0" distL="0" distR="0" simplePos="0" relativeHeight="' + (251658240 + n) + '" behindDoc="1" locked="1" layoutInCell="1" allowOverlap="1"><wp:simplePos x="0" y="0"/><wp:positionH relativeFrom="page"><wp:posOffset>' + Math.round(x * E) + '</wp:posOffset></wp:positionH><wp:positionV relativeFrom="page"><wp:posOffset>' + Math.round(y * E) + '</wp:posOffset></wp:positionV><wp:extent cx="' + cx + '" cy="' + cy + '"/><wp:effectExtent l="0" t="0" r="0" b="0"/><wp:wrapNone/><wp:docPr id="' + n + '" name="' + nm + '"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="' + n + '" name="' + nm + '"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="' + rid + '"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="' + cx + '" cy="' + cy + '"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:anchor></w:drawing></w:r>'; };
  const rel = (list) => '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' + list.map((r) => '<Relationship Id="' + r[0] + '" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/' + r[1] + '" Target="' + r[2] + '"/>').join('') + '</Relationships>';
  const files = [], hRel = [], fRel = [], dRel = [['rStyles', 'styles', 'styles.xml'], ['rHdr', 'header', 'header1.xml'], ['rFtr', 'footer', 'footer1.xml']];
  let hdr = '', ftr = '';
  if (L.head) { hRel.push(['rH', 'image', 'media/entete.png']); fRel.push(['rF', 'image', 'media/pied.png']); hdr = pic('rH', 0, 0, 210, L.hH, 'En-tête'); ftr = pic('rF', 0, 297 - L.fH, 210, L.fH, 'Pied de page'); files.push(['word/media/entete.png', lhPng(L.head)], ['word/media/pied.png', lhPng(L.foot)]); }
  if (L.wm) { hRel.push(['rW', 'image', 'media/filigrane.png']); hdr += pic('rW', L.wm.x, L.wm.y, L.wm.w, L.wm.h, 'Filigrane'); files.push(['word/media/filigrane.png', lhPng(L.wm.c)]); }
  if (L.stamp) { fRel.push(['rS', 'image', 'media/cachet.png']); ftr += pic('rS', L.stamp.x, L.stamp.y, L.stamp.w, L.stamp.h, 'Cachet'); files.push(['word/media/cachet.png', lhPng(L.stamp.c)]); }
  const P = (t, x) => '<w:p>' + (x || '') + (t ? '<w:r><w:t xml:space="preserve">' + esc(t) + '</w:t></w:r>' : '') + '</w:p>';
  let body = '';
  if (o.body) body = P(o.city + ', le ' + o.dateLong, '<w:pPr><w:jc w:val="right"/></w:pPr>') + P('') + P('À l\'attention de :', '<w:pPr><w:ind w:left="4820"/></w:pPr>') + P('', '<w:pPr><w:ind w:left="4820"/></w:pPr>') + P('') + '<w:p><w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve">Objet : </w:t></w:r></w:p>' + P('') + P('Madame, Monsieur,') + P('');
  else body = P('');
  if (o.bodyXml) { body = o.bodyXml; if (o.sigC) { dRel.push(['rSig', 'image', 'media/signature.png']); files.push(['word/media/signature.png', lhPng(o.sigC)]); const n = id++, cx = Math.round(52 * E), cy = Math.round(38.5 * E);
    body = body.replace('%%SIG%%', '<w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="' + cx + '" cy="' + cy + '"/><wp:effectExtent l="0" t="0" r="0" b="0"/><wp:docPr id="' + n + '" name="Cachet et signature"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="' + n + '" name="Cachet et signature"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rSig"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="' + cx + '" cy="' + cy + '"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>'); } else body = body.replace('%%SIG%%', ''); }
  const tw = (mm) => Math.round(mm * 56.6929);
  // signature IGS Pharma, petite et grise, juste au-dessus du pied de page de la pharmacie (comme sur le PDF)
  const sig = '<w:p><w:pPr><w:framePr w:w="' + tw(150) + '" w:h="' + tw(3.6) + '" w:hRule="exact" w:wrap="none" w:hAnchor="page" w:vAnchor="page" w:x="' + tw(20) + '" w:y="' + tw(297 - (L.head ? L.fH : 0) - 4.4) + '"/><w:spacing w:after="0"/></w:pPr><w:r><w:rPr><w:color w:val="8A94A0"/><w:sz w:val="13"/><w:szCs w:val="13"/></w:rPr><w:t xml:space="preserve">' + esc(SIGNATURE) + '</w:t></w:r></w:p>';
  const mb = L.stamp ? Math.max(L.fH + 8, 297 - L.stamp.y + 4) : L.fH + 8;
  files.unshift(
    ['[Content_Types].xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/header1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"/><Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>'],
    ['_rels/.rels', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>'],
    ['docProps/core.xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>' + esc('Papier à en-tête · ' + o.name) + '</dc:title><dc:creator>' + esc(o.name) + '</dc:creator><cp:lastModifiedBy>IGS Pharma</cp:lastModifiedBy><dcterms:created xsi:type="dcterms:W3CDTF">' + new Date().toISOString().slice(0, 19) + 'Z</dcterms:created></cp:coreProperties>'],
    ['word/_rels/document.xml.rels', rel(dRel)],
    ['word/_rels/header1.xml.rels', rel(hRel)], ['word/_rels/footer1.xml.rels', rel(fRel)],
    ['word/styles.xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Arial" w:hAnsi="Arial" w:eastAsia="Arial" w:cs="Arial"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="fr-FR"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="80" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style></w:styles>'],
    ['word/header1.xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:hdr ' + NS + '><w:p><w:pPr><w:spacing w:after="0"/></w:pPr>' + hdr + '</w:p></w:hdr>'],
    ['word/footer1.xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:ftr ' + NS + '><w:p><w:pPr><w:spacing w:after="0"/></w:pPr>' + ftr + '</w:p>' + sig + '</w:ftr>'],
    ['word/document.xml', '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document ' + NS + '><w:body>' + body + '<w:sectPr><w:headerReference w:type="default" r:id="rHdr"/><w:footerReference w:type="default" r:id="rFtr"/><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="' + tw(L.hH + 10) + '" w:right="' + tw(20) + '" w:bottom="' + tw(mb) + '" w:left="' + tw(22) + '" w:header="' + tw(4) + '" w:footer="' + tw(4) + '" w:gutter="0"/></w:sectPr></w:body></w:document>']);
  return zipStore(files);
}
/** Bibliothèques PDF (lecture : pdf.js 3.11 ; écriture : pdf-lib 1.17), chargées seulement à l'ouverture d'un document.
 *  Ordre : copie servie par le logiciel installé (window.IGS_VENDOR), copie intégrée au fichier unique, sinon CDN. */

function pdfLibs() {
  if (window.__pdfLibsP) return window.__pdfLibsP;
  const CDN = { 'pdf-lib.min.js': 'https://cdnjs.cloudflare.com/ajax/libs/pdf-lib/1.17.1/pdf-lib.min.js', 'pdf.min.js': 'https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.min.js', 'pdf.worker.min.js': 'https://cdnjs.cloudflare.com/ajax/libs/pdf.js/3.11.174/pdf.worker.min.js' };
  const src = (f) => { const inl = document.getElementById('igsLib-' + f); if (inl) return URL.createObjectURL(new Blob([inl.textContent], { type: 'text/javascript' })); return window.IGS_VENDOR ? window.IGS_VENDOR + f : CDN[f]; };
  const load = (f) => new Promise((ok, ko) => { const sc = document.createElement('script'); sc.src = src(f); sc.onload = ok; sc.onerror = () => ko(new Error('bibliothèque PDF introuvable (' + f + ')')); document.head.appendChild(sc); });
  window.__pdfLibsP = (async () => {
    if (!window.PDFLib) await load('pdf-lib.min.js');
    if (!window.pdfjsLib) { await load('pdf.min.js'); window.pdfjsLib.GlobalWorkerOptions.workerSrc = src('pdf.worker.min.js'); }
    return { PDFLib: window.PDFLib, pdfjs: window.pdfjsLib };
  })().catch((e) => { window.__pdfLibsP = null; throw e; });
  return window.__pdfLibsP;
}
/** Texte rendu en image PNG (accents et polices garantis dans le PDF). */
function psTextImg(text, color) {
  const c = document.createElement('canvas'), g = c.getContext('2d'), F = 'bold 64px Arial, Helvetica, sans-serif'; g.font = F;
  const w = Math.max(40, Math.ceil(g.measureText(text || ' ').width) + 16); c.width = w; c.height = 92; g.font = F; g.fillStyle = color || '#16203A'; g.textBaseline = 'middle'; g.fillText(text || ' ', 8, 48);
  return { src: c.toDataURL('image/png'), ratio: w / 92 };
}

export { LT_SAL, LT_TPLS, ltLayout, LH_MODELS, LH_COLORS, LH_K, lhImg, lhCross, lhRR, lhText, lhLogo, lhCanvas, lhLayers, zipStore, lhPng, lhDocxBlob, pdfLibs, psTextImg };

/** Page A4 entière sur un canevas (z pixels par mm) : filigrane, en-tête, pied, cachet, et en option les mentions de courrier. */
export function lhPage(L, o, z, withBody) {
  const c = document.createElement('canvas'); c.width = 210 * z; c.height = 297 * z;
  const g = c.getContext('2d'), s = z / LH_K; g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
  const put = (cv, x, y, w, h) => g.drawImage(cv, x * z, y * z, w * z, h * z);
  if (L.wm) put(L.wm.c, L.wm.x, L.wm.y, L.wm.w, L.wm.h);
  put(L.head, 0, 0, 210, L.hH); put(L.foot, 0, 297 - L.fH, 210, L.fH);
  if (L.stamp) put(L.stamp.c, L.stamp.x, L.stamp.y, L.stamp.w, L.stamp.h);
  if (withBody && o.body) {
    g.save(); g.scale(s, s); const y0 = L.hH + 14;
    lhText(g, o.city + ', le ' + o.dateLong, 188, y0, 3.9, { align: 'right', color: '#222' });
    lhText(g, 'À l\'attention de :', 107, y0 + 12, 3.9, { color: '#222' });
    lhText(g, 'Objet :', 22, y0 + 30, 3.9, { bold: true, color: '#222' });
    lhText(g, 'Madame, Monsieur,', 22, y0 + 42, 3.9, { color: '#222' });
    g.restore();
  }
  return c;
}

/** Image servie par IGS (logo, cachet : /uploads/…) en data URL, pour la dessiner sur un canevas sans le « salir ». */
const imgCache = new Map();
export async function imgDataUrl(url) {
  if (!url) return '';
  if (url.startsWith('data:')) return url;
  if (imgCache.has(url)) return imgCache.get(url);
  let out = '';
  try {
    const r = await fetch(url.startsWith('/') ? location.origin + url : url);
    if (r.ok) { const b = await r.blob(); out = await new Promise((ok) => { const f = new FileReader(); f.onload = () => ok(f.result); f.onerror = () => ok(''); f.readAsDataURL(b); }); }
  } catch (e) { out = ''; }
  imgCache.set(url, out);
  return out;
}

const fmtPhone = (p) => { const d = String(p || '').replace(/\D/g, ''); return d.length === 9 ? d.replace(/(\d{2})(\d{3})(\d{2})(\d{2})/, '$1 $2 $3 $4') : String(p || ''); };
/** Papier à en-tête par défaut, tiré des paramètres de la pharmacie (et de sa position si elle est renseignée). */
export function lhDefaults(S = {}, pos = {}) {
  const ids = [S.Ninea && 'NINEA ' + S.Ninea, S.RCCM && 'RCCM ' + S.RCCM].filter(Boolean).join('  ·  ');
  return { model: 'classique', c1: '#14B8A6', c2: '#1B3A5C', name: S.BusinessName || 'Pharmacie',
    title: S.OwnerName ? 'Dr ' + S.OwnerName + ' · Docteur en pharmacie' : 'Docteur en pharmacie', tagline: '',
    address: [pos.landmark, pos.address || S.Address].filter(Boolean).join(', '), phone: fmtPhone(pos.phone || S.Phone), wa: pos.wa ? '+221 ' + fmtPhone(pos.wa) : '',
    email: pos.email || S.Email || '', hours: pos.hours || 'Lun. – sam. 8 h – 22 h', ids, logo: true, wm: 'cross', wmText: S.BusinessName || '', wmOp: 6, wmSize: 110,
    stamp: true, sign: !!S.SignatureImageURL, stampLabel: S.SignatureLabel || 'Le Pharmacien', body: true };
}
/** Options de rendu : papier enregistré + logo, cachet (Paramètres) et signature manuscrite (Cachet et signature PDF). */
export async function lhOptions(lh, S = {}, signSrc = '', over = {}) {
  // signature : celle tracée pour ce document, sinon celle de la pharmacie (Administration › Organisation)
  const [logoSrc, stampSrc, orgSign] = await Promise.all([imgDataUrl(S.LogoImageURL), imgDataUrl(S.StampImageURL), signSrc ? '' : imgDataUrl(S.SignatureImageURL)]);
  const city = (S.City || String(S.Address || 'Dakar').split(/\s+-\s+|,/)[0] || 'Dakar').trim();
  // NINEA / RCCM : ceux du papier enregistré, sinon ceux de la pharmacie
  const ids = lh.ids || [S.Ninea && 'NINEA ' + S.Ninea, S.RCCM && 'RCCM ' + S.RCCM].filter(Boolean).join('  ·  ');
  return Object.assign({}, lh, { logoSrc, stampSrc, signSrc: signSrc || orgSign, ids, city, dateLong: new Date().toLocaleDateString('fr-FR', { day: 'numeric', month: 'long', year: 'numeric' }) }, over);
}
