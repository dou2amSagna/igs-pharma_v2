// Réponses immédiates de l'assistance : proposées pendant que l'utilisateur écrit sa demande.
export const FAQ = [
  { q: 'Le ticket de caisse ne s\'imprime pas', k: 'imprim ticket papier imprimante reçu impression', a: 'Vérifiez que l\'imprimante est allumée, a du papier et est choisie comme imprimante par défaut. Dans Paramètres, contrôlez la taille du reçu (58 mm ou 80 mm). Essayez « Réimprimer » depuis Factures. Dans Chrome, désactivez « En-têtes et pieds de page » dans la fenêtre d\'impression.' },
  { q: 'Je ne peux pas encaisser : « aucune session ouverte »', k: 'session caisse ouvrir encaisser fond ouverte', a: 'Allez dans Caisse & sessions → « Ouvrir ma caisse », comptez le fond billet par billet puis confirmez. Chaque vendeur ouvre sa propre caisse.' },
  { q: 'Internet est coupé, comment continuer à vendre ?', k: 'hors ligne internet coupure réseau connexion synchronisation sync', a: 'Si le poste a été préparé (Caisse hors ligne → « Préparer ce poste »), la caisse continue toute seule : l\'indicateur jaune apparaît en haut du menu. Au retour du réseau, les ventes partent automatiquement. Ne videz jamais les données du navigateur.' },
  { q: 'J\'ai oublié mon mot de passe', k: 'mot de passe oublié connexion compte identifiant bloqué', a: 'Demandez au propriétaire : Utilisateurs → modifier votre compte → nouveau mot de passe. Le personnel qui se connecte par téléphone demande un nouveau code au responsable RH.' },
  { q: 'Le scanner de code-barres ne fonctionne pas', k: 'scanner douchette code barre scan téléphone caméra', a: 'La douchette doit être en mode clavier (USB) : cliquez dans la recherche de la caisse puis scannez. Pour scanner avec un téléphone : à la caisse, bouton « Téléphone », puis visez le QR code avec l\'appareil photo du téléphone (ou tapez le code à 6 chiffres sur la page ouverte). Plusieurs téléphones peuvent être reliés ; chaque boîte scannée arrive dans le panier. La caméra en direct demande une page en https ; sinon, « Prendre une photo du code-barres ».' },
  { q: 'Un produit refuse d\'être vendu (stock, péremption, prix)', k: 'stock insuffisant périmé péremption prix vente refusé produit', a: 'Le message indique la cause : stock insuffisant (faites une entrée d\'achat ou un ajustement), lot périmé (retirez-le dans Gestion des stocks), ou prix à fixer (modifiez la fiche produit).' },
  { q: 'Il y a un écart à la clôture de caisse', k: 'écart clôture caisse manquant excédent comptage', a: 'Le propriétaire voit l\'écart dans Caisse & sessions. Il peut « Corriger le comptage » ou le fond d\'ouverture avec un motif, puis marquer la caisse « Vérifiée ».' },
  { q: 'Comment annuler ou rembourser une vente ?', k: 'annuler rembourser avoir retour facture vente erreur', a: 'Factures → ouvrez la facture → « Annuler » (le jour même, motif obligatoire) ou « Rembourser » (avec remise en stock si besoin). Selon votre rôle, l\'accord d\'un responsable peut être demandé.' },
  { q: 'Tiers payant : la part de l\'IPM est mal calculée', k: 'tiers payant ipm assurance mutuelle taux part prise en charge', a: 'Vérifiez le taux de l\'organisme (Tiers payant → organisme) et que les produits sont « remboursables ». Le taux peut être modifié à l\'encaissement.' },
  { q: 'Le pointage ou le code personnel ne marche pas', k: 'pointage pointer code personnel badge présence borne géolocalisation', a: 'On pointe depuis son téléphone : Mon espace → Pointer mon arrivée, puis on scanne le QR code affiché sur la caisse principale (menu Pointage). Sans caméra, tapez le code à 6 chiffres affiché sous le QR ; il change toutes les 30 secondes. Après 5 codes erronés, attendez 10 minutes. Autorisez la localisation : un pointage hors du rayon de la pharmacie est enregistré mais signalé au titulaire. Si la caisse n\'affiche pas de QR, le titulaire ouvre Pointage sur ce poste et touche « Utiliser ce poste pour le pointage ».' },
  { q: 'Bulletin de paie : un montant semble faux', k: 'paie bulletin salaire ipres css ipm impôt trimf net', a: 'Tant que la paie est en brouillon, le propriétaire corrige primes, absences et heures supplémentaires. Une fois validée, il faut annuler les paiements puis « Rouvrir » le mois avec un motif.' },
  { q: 'L\'application est lente ou affiche une page blanche', k: 'lent lenteur page blanche bug erreur plante bloqué chargement', a: 'Actualisez la page (bouton ↻ en haut ou F5). Vérifiez la connexion au serveur. Si le problème continue, ouvrez une demande ou écrivez sur WhatsApp : les informations techniques du poste sont jointes automatiquement.' }
];

const norm = (s) => String(s || '').toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
/** Les réponses les plus proches d'un texte (mots communs avec la question et les mots-clés). */
export function suggest(text, n = 3) {
  const words = norm(text).split(/[^a-z0-9]+/).filter((w) => w.length > 2);
  if (!words.length) return [];
  return FAQ.map((f) => {
    const hay = norm(f.q + ' ' + f.k);
    return { ...f, score: words.reduce((a, w) => a + (hay.includes(w.slice(0, 6)) ? 1 : 0), 0) };
  }).filter((f) => f.score > 0).sort((a, b) => b.score - a.score).slice(0, n);
}
