<template>
  <PageHead title="Mode d'emploi" :sub="'Guides rapides pour ' + roleLabel(session.user.role) + ' et toute l\'équipe.'">
    <router-link class="btn primary" to="/support"><AppIcon name="whatsapp" :size="15" />Aide et support (chat, WhatsApp)</router-link>
  </PageHead>
  <details v-for="(sec, i) in sections" :key="i" class="helpSec" :open="i === 0">
    <summary><AppIcon name="chevr" :size="15" />{{ sec.title }}</summary>
    <div class="helpBody" v-html="sec.body"></div>
  </details>
  <div class="card" style="margin-top:14px"><div class="cardBody">
    <b>Mon mot de passe</b>
    <div class="rowFlex" style="margin-top:8px"><button class="btn secondary sm" @click="changePw"><AppIcon name="lock" :size="14" />Changer mon mot de passe</button>
      <span class="hint">Raccourcis : F2 = caisse, F4 = encaisser, Échap = fermer une fenêtre.</span></div>
  </div></div>
</template>

<script setup>
import { computed } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { roleLabel } from '../utils/format.js';

const session = useSession();
const ui = useUi();

const sections = computed(() => {
  const out = [];
  if (['Admin', 'Manager'].includes(session.user.role)) {
    out.push({ title: 'Mise en route (administrateur)', body: `<ol>
      <li>Ouvrez <code>Paramètres</code> : nom de la pharmacie, logo, adresse, téléphone, monnaie (FCFA par défaut, sans décimale) et taxe.</li>
      <li>Vérifiez les <code>Listes</code> : catégories, unités, modes de paiement (Espèces, Wave, Orange Money...), motifs. Ajoutez vos valeurs.</li>
      <li>Saisissez vos <code>Produits</code> ou importez votre catalogue via <code>Import / Export</code> (lot, péremption, Rx, rayon).</li>
      <li>Créez les comptes de l'équipe dans <code>Utilisateurs</code> et <b>changez le mot de passe admin par défaut</b>.</li>
      <li>Supprimez les produits d'exemple quand vous êtes prêt.</li></ol>` });
  }
  out.push(
    { title: 'Vendre à la caisse', body: `<ol>
      <li>Ouvrez d'abord une session : <code>Caisse &amp; sessions</code> → Ouvrir une session, saisissez le fond de caisse.</li>
      <li>Sur la <code>Caisse</code>, touchez les produits pour les ajouter. La recherche accepte nom, DCI, code ou code-barres (douchette : scan = ajout direct).</li>
      <li>+ / - pour la quantité, la corbeille pour retirer. <b>Touchez le montant d'une ligne</b> pour une remise sur cette ligne.</li>
      <li><b>Encaisser</b> : choisissez le mode (ajoutez une ligne pour un paiement fractionné espèces + Wave par ex.), les boutons de billets calculent la monnaie.</li>
      <li><b>Mettre en attente</b> enregistre le panier pour plus tard ; reprenez-le depuis « En attente ».</li></ol>` },
    { title: 'Caisse hors ligne (coupure d\'internet)', body: `<ol>
      <li>Une fois, en ligne : <code>Caisse hors ligne</code> → le propriétaire active l'option et autorise les postes ; chaque vendeur choisit son <b>code PIN</b> puis clique <b>Préparer ce poste</b>.</li>
      <li>Pendant la coupure : rien à faire, le poste bascule tout seul (indicateur jaune en haut du menu). Vendez comme d'habitude : le ticket porte un numéro provisoire <code>HL-…</code>.</li>
      <li>Poste éteint pendant la coupure : page « Connexion hors ligne », choisissez votre nom et tapez votre code PIN.</li>
      <li>Au retour du réseau, le journal part tout seul et chaque vente reçoit son numéro définitif. Le propriétaire vérifie les points signalés.</li>
      <li><b>Ne videz jamais les données du navigateur</b> d'une caisse hors ligne.</li></ol>` },
    { title: 'Ordonnances (Rx)', body: `<ul>
      <li>Les produits marqués « Sur ordonnance » affichent le badge <b>Rx</b>.</li>
      <li>À l'encaissement, cochez « ordonnance vérifiée » et notez la référence et le prescripteur : ces informations sont <b>enregistrées sur la facture</b> et imprimées sur le reçu.</li>
      <li>Le serveur refuse la vente si la vérification n'est pas confirmée (option dans Paramètres).</li></ul>` },
    { title: 'Lots et péremption', body: `<ul>
      <li>Chaque fiche produit porte un n° de lot et une date de péremption, mis à jour à chaque achat fournisseur si vous les saisissez sur la ligne.</li>
      <li>Les produits proches de la péremption sont signalés (badge « Exp. X j », tableau de bord, rapport Péremptions). <b>Un produit périmé ne peut pas être vendu.</b></li>
      <li>Le lot et la date sont copiés sur chaque ligne de facture pour la traçabilité.</li></ul>` },
    { title: 'Comptoirs et file de dispensation', body: `<ul>
      <li>Un comptoir = un client en cours de service. Sur la page de vente, la barre « Comptoirs » montre chaque comptoir : libre, ou occupé avec son panier, son montant et le vendeur.</li>
      <li>Touchez un comptoir libre pour servir un nouveau client, un comptoir occupé pour reprendre son panier. Le panier que vous quittez reste sur son comptoir. « + Comptoir » en ajoute un.</li>
      <li>« Vente directe » : un seul client, sans comptoir. N'importe quel vendeur peut encaisser un panier préparé par un autre.</li>
      <li><b>Liste par produit</b> (File de dispensation, et ventes d'une caisse) : une ligne par produit et par vente, avec le PPU, l'heure, la quantité et le stock du logiciel avant et après.</li>
      <li>Un ticket de dispensation est créé à chaque vente (option) ou lors d'une mise en attente « + ticket ».</li>
      <li>Le pharmacien fait avancer les tickets : À préparer → En préparation → Prêt → Délivré. La page s'actualise toutes les 30 s.</li></ul>` },
    { title: 'Stock et achats', body: `<ul>
      <li>Le stock baisse à chaque vente et remonte lors d'une annulation ou d'un remboursement avec remise en stock.</li>
      <li>Enregistrez les livraisons dans <code>Achats</code> : quantité en unité d'achat × facteur de conversion = unités ajoutées au stock.</li>
      <li><code>Inventaire → Ajuster le stock</code> pour la casse, les périmés retirés ou les corrections d'inventaire (motif obligatoire, tracé).</li></ul>` },
    { title: 'Caisse commune', body: `<ul>
      <li>Une seule caisse est ouverte à la fois pour la pharmacie. Il faut la clôturer avant d'en ouvrir une nouvelle.</li>
      <li>Tant qu'elle est ouverte, tout vendeur y encaisse : la vente s'ajoute à la caisse en cours et porte le nom de celui qui l'a faite.</li>
      <li>La clôture revient à la personne qui a ouvert la caisse ou au titulaire. Chacun corrige ses propres ventes tant qu'elle est ouverte.</li></ul>` },
    { title: 'Clôture de caisse', body: `<ol>
      <li><code>Caisse &amp; sessions</code> → Clôturer : l'application totalise les ventes par mode, les entrées/sorties et dépenses en espèces.</li>
      <li>Fond de caisse : cochez « Mon comptage inclut le fond de caisse » si vous comptez tout l'argent du tiroir ; décochez-la si vous avez mis le fond de départ de côté et ne comptez que la recette (le fond mis de côté, prérempli, est ajouté au comptage). Le choix est gardé sur le poste.</li>
      <li>Comptez le tiroir et saisissez le montant : l'écart s'affiche immédiatement.</li>
      <li>Le résumé et le ticket de clôture rappellent le fond de départ, le fond de clôture, la recette nette des ventes en espèces et l'écart. Imprimez-le, ou envoyez-le au pharmacien titulaire par WhatsApp (numéro dans Paramètres).</li></ol>` },
    { title: 'Import / export', body: `<ul>
      <li>Téléchargez le modèle Excel du module, remplissez-le (sans ID = création, avec ID = mise à jour), puis importez-le.</li>
      <li>Un rapport indique les lignes ajoutées, modifiées et rejetées avec la raison. Codes produits et codes-barres en double sont refusés.</li>
      <li>Chaque tableau possède aussi son bouton Excel.</li></ul>` }
  );
  return out;
});

async function changePw() {
  const f = await ui.form({
    title: 'Changer mon mot de passe', icon: 'lock', okLabel: 'Changer',
    fields: [{ key: 'old', label: 'Mot de passe actuel', type: 'password', required: true }, { key: 'nw', label: 'Nouveau mot de passe (6 caractères min.)', type: 'password', required: true }, { key: 'nw2', label: 'Confirmer', type: 'password', required: true }]
  });
  if (!f) return;
  if (f.nw !== f.nw2) { ui.toast('Les deux mots de passe ne correspondent pas.', true); return; }
  const ok = await ui.run('Modification...', () => api.post('/auth/password', { oldPassword: f.old, newPassword: f.nw }));
  if (ok) ui.toast('Mot de passe modifié.');
}
</script>
