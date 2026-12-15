// Boutique en ligne (« Ma boutique ») : calculs et libellés communs à la page client et à l'écran de la pharmacie,
// repris d'IGS en ligne. Le serveur refait les mêmes contrôles (frais, quartier, commande minimum).

/** Thèmes, palettes toutes prêtes et motifs du bandeau. */
export const SHOP_THEMES = [{ k: 'moderne', l: 'Moderne', d: 'Bandeau coloré, cartes blanches' }, { k: 'vitrine', l: 'Vitrine', d: 'Grande photo de couverture' }, { k: 'doux', l: 'Douceur', d: 'Tons pastel, très clair' }, { k: 'minimal', l: 'Épuré', d: 'Fond blanc, titre en couleur' }, { k: 'sombre', l: 'Nuit', d: 'Fond sombre, élégant' }];
export const SHOP_PALETTES = [['Pétrole', '#1B475D', '#E8453C'], ['Vert pharmacie', '#0F8A5F', '#F59E0B'], ['Émeraude', '#047857', '#DB2777'], ['Bleu nuit', '#1E3A8A', '#F97316'], ['Océan', '#0E7490', '#E11D48'], ['Violet', '#6D28D9', '#F59E0B'], ['Corail', '#C2410C', '#0F766E'], ['Bordeaux', '#9F1239', '#CA8A04'], ['Ardoise', '#334155', '#22C55E'], ['Rose', '#BE185D', '#7C3AED']];
export const SHOP_PATTERNS = [['', 'Aucun'], ['croix', 'Croix'], ['points', 'Points'], ['vagues', 'Vagues'], ['bulles', 'Bulles'], ['feuilles', 'Feuilles']];

/** Frais de livraison : un tarif unique, ou un tarif par quartier ; offerts au-delà d'un montant. null = quartier à choisir. */
export function shopFee(S, sub, mode, zone) {
  if (mode !== 'Livraison' || !S.delivery) return 0;
  const Z = (Array.isArray(S.zoneFees) ? S.zoneFees : []).filter((z) => z && z.n);
  let f = +S.fee || 0;
  if (Z.length) { const z = Z.find((x) => x.n === zone); if (!z) return null; f = +z.fee || 0; }
  return S.freeFrom && sub >= S.freeFrom ? 0 : Math.max(0, Math.round(f));
}

/** Lien de paiement : Wave marchand avec le montant déjà rempli ; Orange Money : lien Max it, sinon le menu #144#391# (paiement marchand). */
export function shopPayUrl(S, pay, amount) {
  amount = Math.round(+amount || 0);
  if (/Wave/.test(pay) && S.waveLink) { try { const u = new URL(S.waveLink); u.searchParams.set('amount', amount); return u.toString(); } catch (e) { return S.waveLink; } }
  if (/Orange/.test(pay)) return S.omLink || 'tel:%23144%23391%23';
  return '';
}
export const shopHttps = (u) => (/^https:\/\/[^\s<>"']{4,300}$/.test(String(u || '')) ? String(u) : '');
export const shopSlug = (v) => String(v || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 40) || 'boutique';
export const shopMoney = (v) => (Math.round(+v || 0)).toLocaleString('fr-FR').replace(/[  ]/g, ' ') + ' F CFA';
/** Numéro WhatsApp : 9 chiffres sénégalais → indicatif 221. */
export function waNum(t) { let d = String(t || '').replace(/\D/g, ''); if (d.length === 9) d = '221' + d; return d; }
export function catIc(c) { const k = String(c || '').toLowerCase(); return /sirop/.test(k) ? '🧴' : /g[ée]lule|m[ée]dicament/.test(k) ? '💊' : /compl[ée]ment|vitamin/.test(k) ? '🍊' : /digest/.test(k) ? '🌿' : /collyre|oeil|œil/.test(k) ? '👁️' : /soin|pansement/.test(k) ? '🩹' : /mat[ée]riel/.test(k) ? '🩺' : /b[ée]b[ée]|enfant/.test(k) ? '🍼' : /beaut|cosm|peau|hygi/.test(k) ? '🧼' : '✚'; }
export function grad(c) { const P = ['#e0f2f1,#b2dfdb', '#fff3e0,#ffe0b2', '#e3f2fd,#bbdefb', '#f3e5f5,#e1bee7', '#e8f5e9,#c8e6c9', '#fce4ec,#f8bbd0', '#fffde7,#fff59d', '#ede7f6,#d1c4e9']; let h = 0; String(c || '').split('').forEach((ch) => { h = (h * 31 + ch.charCodeAt(0)) >>> 0; }); return 'linear-gradient(135deg,' + P[h % P.length] + ')'; }
export const payIc = (p) => (/Wave/.test(p) ? '🐧' : /Orange/.test(p) ? 'OM' : /Esp/.test(p) ? '💵' : '🤝');
export const payCls = (p) => (/Wave/.test(p) ? 'wave' : /Orange/.test(p) ? 'om' : 'cash');
export const steps = (mode) => ['Reçue', 'Confirmée', 'Prête', mode === 'Livraison' ? 'Livrée' : 'Retirée'];
export function stepIdx(st) { const i = { Nouvelle: 0, Confirmée: 1, Prête: 2, Livrée: 3, Retirée: 3 }[st]; return i == null ? -1 : i; }
/** Adresse publique de la boutique (page client de ce logiciel). */
export const shopUrl = (slug) => location.origin + '/boutique/' + (slug || 'boutique');
