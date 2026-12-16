// Studio d'affiches (vœux, fêtes, santé, annonces) dessinées en canvas, sans image externe, et modèles de messages
// des relances et des vœux WhatsApp. Repris tel quel du modèle IGS (templateIGSPhama_v2, lib/core.js).
/* eslint-disable */
/* ===== Studio d'affiches : vœux, fêtes, santé et annonces (dessinées en canvas, sans images externes) ===== */
const PO_FMT = { carre: { l: 'Carré (publication)', w: 1080, h: 1080 }, portrait: { l: 'Portrait', w: 1080, h: 1350 }, statut: { l: 'Statut WhatsApp', w: 1080, h: 1920 } };
const PO_STYLES = [{ k: 'elegant', l: 'Élégant' }, { k: 'festif', l: 'Festif' }, { k: 'moderne', l: 'Moderne' }, { k: 'lumineux', l: 'Lumineux' }, { k: 'arabesque', l: 'Arabesque' }, { k: 'cadre', l: 'Cadre' }, { k: 'minimal', l: 'Épuré' }, { k: 'photo', l: 'Photo' }];
/* Fêtes et thèmes : couleurs (fond foncé, fond 2, accent, clair), illustration, titre et sous-titre par défaut */
const PO_OCC = {
  noel: { l: 'Noël', pal: ['#7f1d1d', '#14532d', '#fbbf24', '#fef3c7'], art: 'tree', deco: 'snow', title: 'Joyeux Noël', sub: 'Santé, paix et joie à vous et à vos proches' },
  an: { l: 'Nouvel An', pal: ['#0f172a', '#4c1d95', '#fbbf24', '#ede9fe'], art: 'fireworks', deco: 'sparkle', title: 'Bonne année {annee}', sub: 'Santé, paix et réussite pour cette nouvelle année' },
  tabaski: { l: 'Tabaski', pal: ['#064e3b', '#065f46', '#f59e0b', '#ecfdf5'], art: 'sheep', deco: 'stars', title: 'Tabaski Mubarak', sub: 'Dewenati ! Que Dieu accepte nos prières' },
  korite: { l: 'Korité', pal: ['#1e1b4b', '#0f766e', '#facc15', '#ecfeff'], art: 'crescent', deco: 'stars', title: 'Korité Mubarak', sub: 'Dewenati ! Que Dieu accepte notre jeûne' },
  ramadan: { l: 'Ramadan', pal: ['#172554', '#312e81', '#f59e0b', '#eef2ff'], art: 'lantern', deco: 'stars', title: 'Ramadan Mubarak', sub: 'Un mois de foi, de partage et de santé' },
  tamkharit: { l: 'Tamkharit', pal: ['#0c4a6e', '#1e3a8a', '#fde68a', '#f0f9ff'], art: 'crescent', deco: 'stars', title: 'Bonne fête de Tamkharit', sub: 'Une nouvelle année de paix et de santé' },
  magal: { l: 'Grand Magal', pal: ['#14532d', '#1f2937', '#fcd34d', '#f0fdf4'], art: 'mosque', deco: 'stars', title: 'Bon Magal', sub: 'Que ce jour béni vous apporte paix et santé' },
  gamou: { l: 'Gamou', pal: ['#164e63', '#14532d', '#fde047', '#ecfeff'], art: 'mosque', deco: 'stars', title: 'Bon Gamou', sub: 'Bonne fête du Maouloud dans la paix et la santé' },
  paques: { l: 'Pâques', pal: ['#86198f', '#0e7490', '#facc15', '#fdf4ff'], art: 'eggs', deco: 'flowers', title: 'Joyeuses Pâques', sub: 'De belles fêtes en famille, en bonne santé' },
  femmes: { l: '8 mars', pal: ['#831843', '#6b21a8', '#f9a8d4', '#fdf2f8'], art: 'flowers', deco: 'petals', title: 'Bonne fête, Mesdames', sub: 'Journée internationale des droits des femmes' },
  indep: { l: '4 avril', pal: ['#14532d', '#166534', '#facc15', '#f0fdf4'], art: 'flag', deco: 'confetti', title: 'Bonne fête de l\'indépendance', sub: 'Joyeux 4 avril à tous !' },
  meres: { l: 'Fête des mères', pal: ['#9d174d', '#be185d', '#fbcfe8', '#fdf2f8'], art: 'hearts', deco: 'petals', title: 'Bonne fête maman', sub: 'Merci pour tout votre amour' },
  peres: { l: 'Fête des pères', pal: ['#1e3a8a', '#0f172a', '#93c5fd', '#eff6ff'], art: 'tie', deco: 'stars', title: 'Bonne fête papa', sub: 'Merci pour votre force et votre tendresse' },
  octrose: { l: 'Octobre rose', pal: ['#9d174d', '#db2777', '#fbcfe8', '#fdf2f8'], art: 'ribbon', deco: 'petals', title: 'Octobre rose', sub: 'Dépistage du cancer du sein : parlez-en à votre médecin' },
  diabete: { l: 'Journée du diabète', pal: ['#1e3a8a', '#0369a1', '#60a5fa', '#eff6ff'], art: 'bluecircle', deco: 'dots', title: 'Journée mondiale du diabète', sub: 'Contrôle de glycémie à la pharmacie' },
  palu: { l: 'Paludisme', pal: ['#14532d', '#0f766e', '#a3e635', '#f7fee7'], art: 'shield', deco: 'dots', title: 'Ensemble contre le paludisme', sub: 'Dormez sous moustiquaire imprégnée' },
  annonce: { l: 'Promotion', pal: ['#b91c1c', '#ea580c', '#fde047', '#fff7ed'], art: 'badge', deco: 'confetti', title: 'Promotion', sub: 'Profitez de nos offres en pharmacie' },
  garde: { l: 'Pharmacie de garde', pal: ['#0f172a', '#14532d', '#22c55e', '#f0fdf4'], art: 'cross', deco: 'stars', title: 'Pharmacie de garde', sub: 'Ouverte jour et nuit cette semaine' },
  merci: { l: 'Merci', pal: ['#0f766e', '#1B475D', '#fbbf24', '#f0fdfa'], art: 'gift', deco: 'sparkle', title: 'Merci de votre confiance', sub: 'Votre santé, notre priorité' },
};
const poRand = (seed) => { let a = seed >>> 0; return () => { a |= 0; a = (a + 0x6D2B79F5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; };
const poHex = (h, a) => { const n = parseInt(String(h).slice(1), 16); return 'rgba(' + (n >> 16 & 255) + ',' + (n >> 8 & 255) + ',' + (n & 255) + ',' + (a == null ? 1 : a) + ')'; };
const poMix = (h1, h2, t) => { const a = parseInt(h1.slice(1), 16), b = parseInt(h2.slice(1), 16), c = (s) => Math.round(((a >> s) & 255) * (1 - t) + ((b >> s) & 255) * t); return '#' + ((1 << 24) + (c(16) << 16) + (c(8) << 8) + c(0)).toString(16).slice(1); };
function poStar(c, x, y, r, n, inner, fill) { c.beginPath(); for (let i = 0; i < n * 2; i++) { const rr = i % 2 ? r * (inner || 0.45) : r, a = Math.PI * i / n - Math.PI / 2; c.lineTo(x + rr * Math.cos(a), y + rr * Math.sin(a)); } c.closePath(); c.fillStyle = fill; c.fill(); }
function poCrescent(c, x, y, r, fill) { c.save(); c.beginPath(); c.rect(x - r * 3, y - r * 3, r * 6, r * 6); c.arc(x + r * 0.42, y - r * 0.18, r * 0.86, 0, Math.PI * 2, true); c.clip('evenodd'); c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2); c.fillStyle = fill; c.fill(); c.restore(); }
function poHeart(c, x, y, s, fill) { c.beginPath(); c.moveTo(x, y + s * 0.3); c.bezierCurveTo(x, y, x - s * 0.5, y, x - s * 0.5, y + s * 0.3); c.bezierCurveTo(x - s * 0.5, y + s * 0.6, x, y + s * 0.8, x, y + s); c.bezierCurveTo(x, y + s * 0.8, x + s * 0.5, y + s * 0.6, x + s * 0.5, y + s * 0.3); c.bezierCurveTo(x + s * 0.5, y, x, y, x, y + s * 0.3); c.fillStyle = fill; c.fill(); }
function poFlower(c, x, y, r, petal, center) { for (let i = 0; i < 6; i++) { const a = i * Math.PI / 3; c.beginPath(); c.ellipse(x + Math.cos(a) * r * 0.55, y + Math.sin(a) * r * 0.55, r * 0.5, r * 0.3, a, 0, Math.PI * 2); c.fillStyle = petal; c.fill(); } c.beginPath(); c.arc(x, y, r * 0.28, 0, Math.PI * 2); c.fillStyle = center; c.fill(); }
function poRound(c, x, y, w, h, r) { c.beginPath(); c.moveTo(x + r, y); c.arcTo(x + w, y, x + w, y + h, r); c.arcTo(x + w, y + h, x, y + h, r); c.arcTo(x, y + h, x, y, r); c.arcTo(x, y, x + w, y, r); c.closePath(); }
/** Illustration principale de la fête, dans la boîte (cx, cy, taille s). */
function poArt(c, art, cx, cy, s, P, light) {
  const g = P[2], dark = P[0], white = '#ffffff';
  c.save();
  if (art === 'tree') { const lv = 4; for (let i = 0; i < lv; i++) { const w = s * (0.36 + i * 0.16), y0 = cy - s * 0.5 + i * s * 0.2; c.beginPath(); c.moveTo(cx, y0); c.lineTo(cx - w / 2, y0 + s * 0.3); c.lineTo(cx + w / 2, y0 + s * 0.3); c.closePath(); c.fillStyle = poMix('#15803d', '#166534', i / lv); c.fill(); }
    c.fillStyle = '#7c2d12'; c.fillRect(cx - s * 0.06, cy + s * 0.4, s * 0.12, s * 0.14); poStar(c, cx, cy - s * 0.52, s * 0.09, 5, 0.45, g);
    const R = poRand(7); ['#ef4444', '#fbbf24', '#60a5fa', '#f472b6', '#ffffff'].forEach((col, k) => { for (let i = 0; i < 2; i++) { const yy = cy - s * 0.25 + R() * s * 0.6, ww = (yy - (cy - s * 0.5)) / (s * 0.9) * s * 0.42; c.beginPath(); c.arc(cx + (R() - 0.5) * ww * 1.6, yy, s * 0.03, 0, Math.PI * 2); c.fillStyle = col; c.fill(); } }); }
  else if (art === 'fireworks') { const R = poRand(3); [[cx - s * 0.25, cy - s * 0.15, s * 0.32, g], [cx + s * 0.28, cy - s * 0.25, s * 0.25, '#f472b6'], [cx + s * 0.05, cy + s * 0.2, s * 0.22, '#60a5fa']].forEach(([x, y, r, col]) => { for (let i = 0; i < 24; i++) { const a = i / 24 * Math.PI * 2, r0 = r * 0.25, r1 = r * (0.75 + R() * 0.25); c.strokeStyle = col; c.lineWidth = s * 0.012; c.lineCap = 'round'; c.beginPath(); c.moveTo(x + Math.cos(a) * r0, y + Math.sin(a) * r0); c.lineTo(x + Math.cos(a) * r1, y + Math.sin(a) * r1); c.stroke(); c.beginPath(); c.arc(x + Math.cos(a) * r1 * 1.08, y + Math.sin(a) * r1 * 1.08, s * 0.01, 0, Math.PI * 2); c.fillStyle = col; c.fill(); } }); }
  else if (art === 'sheep') { poCrescent(c, cx + s * 0.32, cy - s * 0.38, s * 0.13, g); const R = poRand(11), body = light ? '#ffffff' : '#f8fafc';
    for (let i = 0; i < 14; i++) { c.beginPath(); c.arc(cx - s * 0.2 + R() * s * 0.4, cy - s * 0.02 + R() * s * 0.22, s * 0.11, 0, Math.PI * 2); c.fillStyle = body; c.fill(); }
    c.fillStyle = '#334155'; [-0.15, -0.05, 0.07, 0.17].forEach((dx) => c.fillRect(cx + dx * s, cy + s * 0.22, s * 0.035, s * 0.16));
    c.beginPath(); c.ellipse(cx - s * 0.3, cy + s * 0.02, s * 0.09, s * 0.12, -0.4, 0, Math.PI * 2); c.fillStyle = '#334155'; c.fill();
    c.beginPath(); c.arc(cx - s * 0.33, cy - s * 0.01, s * 0.016, 0, Math.PI * 2); c.fillStyle = white; c.fill(); c.strokeStyle = '#a16207'; c.lineWidth = s * 0.025; c.beginPath(); c.arc(cx - s * 0.25, cy - s * 0.06, s * 0.06, Math.PI * 0.9, Math.PI * 2.1); c.stroke(); }
  else if (art === 'crescent') { poCrescent(c, cx - s * 0.05, cy, s * 0.36, g); poStar(c, cx + s * 0.26, cy - s * 0.1, s * 0.09, 5, 0.42, g); poStar(c, cx + s * 0.18, cy + s * 0.22, s * 0.05, 5, 0.42, poHex(g, 0.8)); }
  else if (art === 'lantern') { [[cx, cy, 1], [cx - s * 0.33, cy - s * 0.12, 0.6], [cx + s * 0.33, cy - s * 0.05, 0.7]].forEach(([x, y, k]) => { const w = s * 0.24 * k, h = s * 0.42 * k;
      c.strokeStyle = g; c.lineWidth = s * 0.008 * k; c.beginPath(); c.moveTo(x, y - h * 0.9); c.lineTo(x, y - s * 0.6); c.stroke();
      c.beginPath(); c.arc(x, y - h * 0.62, w * 0.14, 0, Math.PI * 2); c.stroke();
      c.beginPath(); c.moveTo(x - w * 0.3, y - h * 0.45); c.lineTo(x + w * 0.3, y - h * 0.45); c.lineTo(x + w * 0.15, y - h * 0.55); c.lineTo(x - w * 0.15, y - h * 0.55); c.closePath(); c.fillStyle = g; c.fill();
      const grd = c.createRadialGradient(x, y, 0, x, y, w * 0.6); grd.addColorStop(0, '#fff7cc'); grd.addColorStop(1, poHex(g, 0.9)); c.beginPath(); c.moveTo(x - w * 0.3, y - h * 0.45); c.lineTo(x + w * 0.3, y - h * 0.45); c.lineTo(x + w * 0.5, y); c.lineTo(x + w * 0.3, y + h * 0.4); c.lineTo(x - w * 0.3, y + h * 0.4); c.lineTo(x - w * 0.5, y); c.closePath(); c.fillStyle = grd; c.fill(); c.strokeStyle = poMix(g, '#000000', 0.35); c.lineWidth = s * 0.01 * k; c.stroke();
      c.beginPath(); c.moveTo(x, y - h * 0.45); c.lineTo(x, y + h * 0.4); c.moveTo(x - w * 0.5, y); c.lineTo(x + w * 0.5, y); c.stroke(); c.fillStyle = g; c.fillRect(x - w * 0.32, y + h * 0.4, w * 0.64, h * 0.08); }); }
  else if (art === 'mosque') { const base = cy + s * 0.38, col = light ? poMix(dark, '#000', 0.1) : g; c.fillStyle = col;
    c.fillRect(cx - s * 0.42, base - s * 0.2, s * 0.84, s * 0.2); c.beginPath(); c.arc(cx, base - s * 0.2, s * 0.24, Math.PI, 0); c.fill(); c.beginPath(); c.moveTo(cx, base - s * 0.62); c.lineTo(cx - s * 0.02, base - s * 0.44); c.lineTo(cx + s * 0.02, base - s * 0.44); c.fill();
    [-0.5, 0.5].forEach((d) => { const x = cx + d * s * 0.9; c.fillRect(x - s * 0.035, base - s * 0.62, s * 0.07, s * 0.62); c.beginPath(); c.moveTo(x - s * 0.05, base - s * 0.62); c.lineTo(x, base - s * 0.75); c.lineTo(x + s * 0.05, base - s * 0.62); c.fill(); c.fillRect(x - s * 0.055, base - s * 0.48, s * 0.11, s * 0.025); });
    [-0.28, 0.28].forEach((d) => { c.beginPath(); c.arc(cx + d * s, base - s * 0.2, s * 0.1, Math.PI, 0); c.fill(); });
    c.fillStyle = light ? '#ffffff' : dark; [-0.2, 0, 0.2].forEach((d) => { c.beginPath(); c.arc(cx + d * s, base - s * 0.08, s * 0.035, Math.PI, 0); c.fillRect(cx + d * s - s * 0.035, base - s * 0.08, s * 0.07, s * 0.08); c.fill(); });
    poCrescent(c, cx + s * 0.3, cy - s * 0.4, s * 0.08, g); }
  else if (art === 'eggs') { [['#f472b6', -0.22, 0.05, -0.2], ['#60a5fa', 0.02, -0.05, 0.05], ['#facc15', 0.24, 0.08, 0.25]].forEach(([col, dx, dy, rot], i) => { const x = cx + dx * s, y = cy + dy * s;
      c.save(); c.translate(x, y); c.rotate(rot); c.beginPath(); c.ellipse(0, 0, s * 0.13, s * 0.18, 0, 0, Math.PI * 2); c.fillStyle = col; c.fill(); c.clip();
      c.strokeStyle = '#ffffff'; c.lineWidth = s * 0.018; c.beginPath(); for (let k = -6; k <= 6; k++) c.lineTo(k * s * 0.025, (k % 2 ? -1 : 1) * s * 0.025); c.stroke(); c.beginPath(); for (let k = -6; k <= 6; k++) c.lineTo(k * s * 0.025, s * 0.08 + (k % 2 ? -1 : 1) * s * 0.02); c.stroke();
      for (let k = -2; k <= 2; k++) { c.beginPath(); c.arc(k * s * 0.05, -s * 0.08, s * 0.012, 0, Math.PI * 2); c.fillStyle = '#ffffff'; c.fill(); } c.restore(); }); }
  else if (art === 'flowers') { [[0, 0, 0.22, '#f472b6'], [-0.3, 0.12, 0.15, '#c084fc'], [0.3, 0.1, 0.16, '#fb7185'], [-0.12, -0.28, 0.11, '#f9a8d4'], [0.18, -0.26, 0.1, '#e879f9']].forEach(([dx, dy, r, col]) => poFlower(c, cx + dx * s, cy + dy * s, r * s, col, g)); }
  else if (art === 'flag') { const w = s * 0.78, h = s * 0.52, x = cx - w / 2, y = cy - h / 2; c.save(); c.translate(0, 0); ['#00853F', '#FDEF42', '#E31B23'].forEach((col, i) => { c.fillStyle = col; c.fillRect(x + i * w / 3, y, w / 3 + 1, h); }); poStar(c, cx, cy, h * 0.16, 5, 0.42, '#00853F'); c.strokeStyle = 'rgba(255,255,255,.7)'; c.lineWidth = s * 0.01; c.strokeRect(x, y, w, h); c.restore(); }
  else if (art === 'hearts') { [[0, 0, 0.42, '#f43f5e'], [-0.3, -0.18, 0.2, '#fb7185'], [0.32, -0.12, 0.22, '#fda4af'], [0.26, 0.24, 0.14, '#f9a8d4']].forEach(([dx, dy, r, col]) => poHeart(c, cx + dx * s, cy + dy * s - r * s * 0.5, r * s, col)); }
  else if (art === 'tie') { c.fillStyle = g; c.beginPath(); c.moveTo(cx - s * 0.08, cy - s * 0.38); c.lineTo(cx + s * 0.08, cy - s * 0.38); c.lineTo(cx + s * 0.05, cy - s * 0.26); c.lineTo(cx - s * 0.05, cy - s * 0.26); c.closePath(); c.fill();
    c.beginPath(); c.moveTo(cx - s * 0.05, cy - s * 0.26); c.lineTo(cx + s * 0.05, cy - s * 0.26); c.lineTo(cx + s * 0.13, cy + s * 0.3); c.lineTo(cx, cy + s * 0.42); c.lineTo(cx - s * 0.13, cy + s * 0.3); c.closePath(); c.fill(); c.strokeStyle = poHex(dark, 0.35); c.lineWidth = s * 0.02; for (let i = 0; i < 4; i++) { c.beginPath(); c.moveTo(cx - s * 0.1, cy - s * 0.12 + i * s * 0.12); c.lineTo(cx + s * 0.1, cy - s * 0.2 + i * s * 0.12); c.stroke(); } }
  else if (art === 'ribbon') { c.strokeStyle = '#ec4899'; c.lineWidth = s * 0.11; c.lineCap = 'round'; c.beginPath(); c.moveTo(cx - s * 0.2, cy + s * 0.38); c.bezierCurveTo(cx + s * 0.25, cy - s * 0.05, cx + s * 0.22, cy - s * 0.42, cx, cy - s * 0.42); c.bezierCurveTo(cx - s * 0.22, cy - s * 0.42, cx - s * 0.25, cy - s * 0.05, cx + s * 0.2, cy + s * 0.38); c.stroke(); c.strokeStyle = 'rgba(255,255,255,.35)'; c.lineWidth = s * 0.02; c.stroke(); }
  else if (art === 'bluecircle') { c.strokeStyle = '#3b82f6'; c.lineWidth = s * 0.12; c.beginPath(); c.arc(cx, cy, s * 0.33, 0, Math.PI * 2); c.stroke(); c.fillStyle = light ? '#1e3a8a' : '#ffffff'; c.font = '800 ' + Math.round(s * 0.13) + 'px system-ui,sans-serif'; c.textAlign = 'center'; c.textBaseline = 'middle'; c.fillText('14 NOV', cx, cy); }
  else if (art === 'shield') { c.fillStyle = g; c.beginPath(); c.moveTo(cx, cy - s * 0.42); c.lineTo(cx + s * 0.32, cy - s * 0.28); c.lineTo(cx + s * 0.28, cy + s * 0.12); c.quadraticCurveTo(cx + s * 0.18, cy + s * 0.34, cx, cy + s * 0.44); c.quadraticCurveTo(cx - s * 0.18, cy + s * 0.34, cx - s * 0.28, cy + s * 0.12); c.lineTo(cx - s * 0.32, cy - s * 0.28); c.closePath(); c.fill();
    c.strokeStyle = dark; c.lineWidth = s * 0.06; c.lineCap = 'round'; c.lineJoin = 'round'; c.beginPath(); c.moveTo(cx - s * 0.13, cy); c.lineTo(cx - s * 0.02, cy + s * 0.12); c.lineTo(cx + s * 0.16, cy - s * 0.12); c.stroke(); }
  else if (art === 'badge') { const R = s * 0.4; poStar(c, cx, cy, R, 18, 0.86, g); c.beginPath(); c.arc(cx, cy, R * 0.78, 0, Math.PI * 2); c.fillStyle = dark; c.fill(); c.fillStyle = g; c.textAlign = 'center'; c.textBaseline = 'middle'; c.font = '900 ' + Math.round(s * 0.2) + 'px system-ui,sans-serif'; c.fillText(poArt.badge || '-20%', cx, cy - s * 0.02); c.font = '700 ' + Math.round(s * 0.06) + 'px system-ui,sans-serif'; c.fillText('OFFRE SPÉCIALE', cx, cy + s * 0.16); }
  else if (art === 'cross') { const a = s * 0.16; c.fillStyle = '#22c55e'; c.shadowColor = 'rgba(34,197,94,.8)'; c.shadowBlur = s * 0.12; c.fillRect(cx - a / 2, cy - a * 1.5, a, a * 3); c.fillRect(cx - a * 1.5, cy - a / 2, a * 3, a); c.shadowBlur = 0; poCrescent(c, cx + s * 0.34, cy - s * 0.34, s * 0.1, '#fde68a'); }
  else if (art === 'gift') { const w = s * 0.5, h = s * 0.4, x = cx - w / 2, y = cy - h / 2 + s * 0.06; c.fillStyle = dark === '#0f766e' ? '#ef4444' : g; c.fillRect(x, y, w, h); c.fillStyle = poMix(c.fillStyle, '#000000', 0.15); c.fillRect(x - s * 0.03, y - s * 0.1, w + s * 0.06, s * 0.12);
    c.fillStyle = '#ffffff'; c.fillRect(cx - s * 0.035, y - s * 0.1, s * 0.07, h + s * 0.1); c.strokeStyle = '#ffffff'; c.lineWidth = s * 0.035; c.beginPath(); c.ellipse(cx - s * 0.08, y - s * 0.16, s * 0.08, s * 0.05, -0.4, 0, Math.PI * 2); c.stroke(); c.beginPath(); c.ellipse(cx + s * 0.08, y - s * 0.16, s * 0.08, s * 0.05, 0.4, 0, Math.PI * 2); c.stroke(); }
  c.restore();
}
/** Petits décors semés sur le fond. */
function poDeco(c, deco, W, H, P, seed, alpha, avoid) {
  const R = poRand(seed), n = deco === 'confetti' ? 70 : deco === 'dots' ? 40 : 34, cols = [P[2], '#ffffff', '#f472b6', '#60a5fa', '#a3e635'];
  for (let i = 0; i < n; i++) { const x = R() * W, y = R() * H, r = (deco === 'confetti' ? 6 : 4) + R() * (deco === 'snow' ? 14 : 10); if (avoid && x > avoid[0] && x < avoid[2] && y > avoid[1] && y < avoid[3]) continue; c.globalAlpha = alpha * (0.4 + R() * 0.6);
    if (deco === 'snow') { c.strokeStyle = '#ffffff'; c.lineWidth = 2; for (let k = 0; k < 3; k++) { const a = k * Math.PI / 3; c.beginPath(); c.moveTo(x - Math.cos(a) * r, y - Math.sin(a) * r); c.lineTo(x + Math.cos(a) * r, y + Math.sin(a) * r); c.stroke(); } }
    else if (deco === 'stars' || deco === 'sparkle') poStar(c, x, y, r, deco === 'sparkle' ? 4 : 5, deco === 'sparkle' ? 0.25 : 0.45, P[2]);
    else if (deco === 'confetti') { c.save(); c.translate(x, y); c.rotate(R() * 6); c.fillStyle = cols[i % cols.length]; c.fillRect(-r / 2, -r / 4, r, r / 2); c.restore(); }
    else if (deco === 'petals' || deco === 'flowers') { c.beginPath(); c.ellipse(x, y, r, r * 0.55, R() * 6, 0, Math.PI * 2); c.fillStyle = cols[2 + (i % 2)]; c.fill(); }
    else { c.beginPath(); c.arc(x, y, r * 0.6, 0, Math.PI * 2); c.fillStyle = P[2]; c.fill(); } }
  c.globalAlpha = 1;
}
function poWrap(c, text, maxW) { const words = String(text || '').split(/\s+/), L = []; let cur = ''; words.forEach((w) => { const t = cur ? cur + ' ' + w : w; if (c.measureText(t).width > maxW && cur) { L.push(cur); cur = w; } else cur = t; }); if (cur) L.push(cur); return L; }
function poText(c, text, x, y, maxW, size, weight, color, font, align, lh, maxLines) { c.font = weight + ' ' + size + 'px ' + font; let L = poWrap(c, text, maxW); while (L.length > (maxLines || 3) && size > 20) { size = Math.round(size * 0.9); c.font = weight + ' ' + size + 'px ' + font; L = poWrap(c, text, maxW); }
  c.fillStyle = color; c.textAlign = align || 'center'; c.textBaseline = 'top'; L.forEach((l, i) => c.fillText(l, x, y + i * size * (lh || 1.15))); return y + L.length * size * (lh || 1.15); }
/**
 * Dessine une affiche. o = { occ, style, fmt, title, sub, msg, prenom, name, addr, tel, year, logo (Image), photo (Image), qr (Image), pal: [4 couleurs] }
 */
function poDraw(cv, o) { poArt.badge = o.badge || '';
  const F = PO_FMT[o.fmt] || PO_FMT.carre, W = F.w, H = F.h, O = PO_OCC[o.occ] || PO_OCC.merci, P = o.pal || O.pal, st = o.style || 'elegant', c = cv.getContext('2d');
  cv.width = W; cv.height = H; c.clearRect(0, 0, W, H); c.textAlign = 'center';
  const SANS = '"Inter",system-ui,-apple-system,"Segoe UI",Roboto,sans-serif', SERIF = 'Georgia,"Times New Roman",serif', tall = H / W;
  const title = String(o.title || O.title).replace('{annee}', o.year || ''), sub = o.sub != null ? o.sub : O.sub, seed = String(o.occ + st).split('').reduce((a, ch) => a + ch.charCodeAt(0), 0);
  let light = false, ink = '#ffffff', ink2 = poHex('#ffffff', 0.88), tFont = SANS, tW = '800', artY = H * 0.3, artS = W * 0.42, textY = H * 0.55;
  if (tall < 1.2 && st !== 'moderne' && st !== 'photo') { artY = H * 0.25; artS = W * 0.34; textY = H * 0.43; }
  if (tall > 1.5 && st !== 'moderne' && st !== 'photo') { artY = H * 0.27; artS = W * 0.5; textY = H * 0.5; } else if (tall > 1.2 && st !== 'moderne' && st !== 'photo') { artY = H * 0.28; textY = H * 0.53; }
  // ----- fond -----
  if (st === 'elegant' || st === 'arabesque') { const g = c.createRadialGradient(W / 2, H * 0.35, 10, W / 2, H * 0.4, H * 0.9); g.addColorStop(0, poMix(P[0], '#ffffff', 0.12)); g.addColorStop(1, poMix(P[0], '#000000', 0.45)); c.fillStyle = g; c.fillRect(0, 0, W, H); tFont = SERIF; tW = '700'; ink = P[2]; }
  if (st === 'elegant') { poDeco(c, O.deco, W, H, P, seed, 0.5); c.strokeStyle = poHex(P[2], 0.8); c.lineWidth = 4; c.strokeRect(36, 36, W - 72, H - 72); c.lineWidth = 1.5; c.strokeRect(50, 50, W - 100, H - 100); }
  if (st === 'arabesque') { c.save(); c.globalAlpha = 0.14; const t = 120; for (let y = 0; y < H + t; y += t) for (let x = 0; x < W + t; x += t) { poStar(c, x + ((y / t) % 2 ? t / 2 : 0), y, t * 0.42, 8, 0.72, P[2]); } c.restore();
    c.beginPath(); c.arc(W / 2, artY, artS * 0.58, 0, Math.PI * 2); c.fillStyle = poMix(P[0], '#000000', 0.3); c.fill(); c.lineWidth = 6; c.strokeStyle = P[2]; c.stroke(); c.lineWidth = 2; c.beginPath(); c.arc(W / 2, artY, artS * 0.64, 0, Math.PI * 2); c.stroke(); textY = Math.max(textY, artY + artS * 0.64 + 24); artS *= 0.78; }
  if (st === 'festif') { const g = c.createLinearGradient(0, 0, W, H); g.addColorStop(0, P[0]); g.addColorStop(1, P[1]); c.fillStyle = g; c.fillRect(0, 0, W, H); poDeco(c, 'confetti', W, H, P, seed, 0.85); poDeco(c, O.deco, W, H, P, seed + 9, 0.6); }
  if (st === 'lumineux') { light = true; const g = c.createLinearGradient(0, 0, 0, H); g.addColorStop(0, P[3]); g.addColorStop(1, '#ffffff'); c.fillStyle = g; c.fillRect(0, 0, W, H);
    [[W * 0.1, H * 0.12, W * 0.35, P[2]], [W * 0.95, H * 0.3, W * 0.3, P[1]], [W * 0.15, H * 0.85, W * 0.28, P[0]]].forEach(([x, y, r, col]) => { c.beginPath(); c.arc(x, y, r, 0, Math.PI * 2); c.fillStyle = poHex(col, 0.12); c.fill(); }); ink = P[0]; ink2 = poMix(P[0], '#000000', 0.2); }
  if (st === 'minimal') { light = true; c.fillStyle = '#ffffff'; c.fillRect(0, 0, W, H); c.fillStyle = P[0]; c.fillRect(0, 0, 18, H); ink = '#111827'; ink2 = '#4b5563'; tW = '300'; artS = W * 0.3; artY = H * 0.24; }
  if (st === 'cadre') { light = true; c.fillStyle = P[3]; c.fillRect(0, 0, W, H); c.strokeStyle = P[0]; c.lineWidth = 14; c.strokeRect(40, 40, W - 80, H - 80); c.strokeStyle = P[2]; c.lineWidth = 3; c.strokeRect(68, 68, W - 136, H - 136);
    [[68, 68], [W - 68, 68], [68, H - 68], [W - 68, H - 68]].forEach(([x, y]) => poStar(c, x, y, 26, 8, 0.5, P[2])); tFont = SERIF; tW = '700'; ink = P[0]; ink2 = poMix(P[0], '#000000', 0.25); }
  if (st === 'moderne') { c.fillStyle = '#ffffff'; c.fillRect(0, 0, W, H); const hb = H * 0.56, g = c.createLinearGradient(0, 0, W, hb); g.addColorStop(0, P[0]); g.addColorStop(1, P[1]); c.fillStyle = g; c.beginPath(); c.moveTo(0, 0); c.lineTo(W, 0); c.lineTo(W, hb - 60); c.quadraticCurveTo(W / 2, hb + 60, 0, hb - 60); c.closePath(); c.fill();
    c.save(); c.beginPath(); c.rect(0, 0, W, hb); c.clip(); poDeco(c, O.deco, W, hb, P, seed, 0.45); c.restore(); light = true; ink = P[0]; ink2 = '#374151'; artY = hb * 0.48; textY = hb + 40; }
  if (st === 'photo') { if (o.photo && o.photo.width) { const im = o.photo, r = Math.max(W / im.width, H / im.height), w = im.width * r, h = im.height * r; c.drawImage(im, (W - w) / 2, (H - h) / 2, w, h); } else { const g = c.createLinearGradient(0, 0, W, H); g.addColorStop(0, P[1]); g.addColorStop(1, P[0]); c.fillStyle = g; c.fillRect(0, 0, W, H); poDeco(c, O.deco, W, H, P, seed, 0.5); }
    const g = c.createLinearGradient(0, H * 0.35, 0, H); g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(0,0,0,.82)'); c.fillStyle = g; c.fillRect(0, 0, W, H); artS = W * 0.2; artY = H * 0.14; textY = H * (tall > 1.5 ? 0.6 : 0.5); }
  // ----- illustration -----
  if (st === 'photo' && o.photo && o.photo.width) { c.beginPath(); c.arc(W - 120, 120, 80, 0, Math.PI * 2); c.fillStyle = poHex(P[0], 0.85); c.fill(); poArt(c, O.art, W - 120, 120, 120, P, false); }
  else poArt(c, O.art, W / 2, artY, artS, P, light);
  // ----- textes -----
  const mx = st === 'minimal' ? 90 : 110, maxW = W - mx * 2; let y = textY;
  const fh0 = 170, fy0 = H - fh0 - (st === 'elegant' || st === 'cadre' ? 70 : 30), tS0 = Math.round((title.length > 22 ? 88 : 108) * (tall > 1.5 ? 1.1 : 1));
  const hOf = (sz, txt, w, f, lh, ml) => { if (!txt) return 0; c.font = w + ' ' + sz + 'px ' + f; let L = poWrap(c, txt, maxW); while (L.length > ml && sz > 20) { sz = Math.round(sz * 0.9); c.font = w + ' ' + sz + 'px ' + f; L = poWrap(c, txt, maxW); } return L.length * sz * lh; };
  let k = 1; const need = (k) => (o.prenom ? 44 * k * 1.15 + 10 : 0) + hOf(tS0 * k, title, tW, tFont, 1.08, 3) + 34 + hOf(44 * k, sub, '500', SANS, 1.25, 3) + 10 + hOf(34 * k, o.msg, '400', SANS, 1.3, 4);
  while (need(k) > fy0 - 24 - y && k > 0.5) k -= 0.05;
  if (need(k) > fy0 - 24 - y) y = Math.max(st === 'moderne' ? H * 0.4 : H * 0.3, fy0 - 24 - need(k));
  if (o.prenom) y = poText(c, 'Pour ' + o.prenom, st === 'minimal' ? mx : W / 2, y, maxW, Math.round(44 * k), '600', st === 'lumineux' || st === 'minimal' || st === 'cadre' || st === 'moderne' ? P[1] : poHex(P[2], 0.95), SANS, st === 'minimal' ? 'left' : 'center') + 10;
  const tSize = Math.round(tS0 * k);
  if (st === 'festif' || st === 'photo') { c.shadowColor = 'rgba(0,0,0,.35)'; c.shadowBlur = 18; }
  y = poText(c, title, st === 'minimal' ? mx : W / 2, y, maxW, tSize, tW, ink, tFont, st === 'minimal' ? 'left' : 'center', 1.08, 3); c.shadowBlur = 0;
  if (st === 'minimal' || st === 'cadre' || st === 'elegant') { c.fillStyle = P[2]; c.fillRect(st === 'minimal' ? mx : W / 2 - 60, y + 16, 120, 6); y += 34; } else y += 18;
  if (sub) y = poText(c, sub, st === 'minimal' ? mx : W / 2, y, maxW, Math.round(44 * k), '500', ink2, SANS, st === 'minimal' ? 'left' : 'center', 1.25, 3) + 10;
  if (o.msg) y = poText(c, o.msg, st === 'minimal' ? mx : W / 2, y + 6, maxW, Math.round(34 * k), '400', ink2, SANS, st === 'minimal' ? 'left' : 'center', 1.3, 4);
  // ----- pied : la pharmacie -----
  const fh = 170, fy = H - fh - (st === 'elegant' || st === 'cadre' ? 70 : 30);
  const onLight = light || st === 'moderne', bandCol = onLight ? poHex(P[0], 0.07) : 'rgba(0,0,0,.28)';
  poRound(c, 50, fy, W - 100, fh, 28); c.fillStyle = bandCol; c.fill();
  let tx = 90; const qx = o.qr && o.qr.width ? W - 90 - 130 : W - 90;
  if (o.logo && o.logo.width) { c.save(); c.beginPath(); c.arc(90 + 55, fy + fh / 2, 55, 0, Math.PI * 2); c.fillStyle = '#ffffff'; c.fill(); c.clip(); const r = Math.min(100 / o.logo.width, 100 / o.logo.height); c.drawImage(o.logo, 145 - o.logo.width * r / 2, fy + fh / 2 - o.logo.height * r / 2, o.logo.width * r, o.logo.height * r); c.restore(); tx = 220; }
  else { const a = 30; c.fillStyle = '#16a34a'; c.fillRect(145 - a / 2, fy + fh / 2 - a * 1.5, a, a * 3); c.fillRect(145 - a * 1.5, fy + fh / 2 - a / 2, a * 3, a); tx = 220; }
  c.textAlign = 'left'; c.textBaseline = 'top'; c.fillStyle = onLight ? P[0] : '#ffffff'; c.font = '800 44px ' + SANS; let nm = String(o.name || ''); while (c.measureText(nm).width > qx - tx - 20 && nm.length > 4) nm = nm.slice(0, -2); if (nm !== String(o.name || '')) nm += '…'; c.fillText(nm, tx, fy + 30);
  c.font = '500 30px ' + SANS; c.fillStyle = onLight ? '#475569' : 'rgba(255,255,255,.85)'; const l2 = [o.tel ? '☎ ' + o.tel : '', o.addr ? '📍 ' + o.addr : ''].filter(Boolean);
  l2.slice(0, 2).forEach((t, i) => { let tt = t; while (c.measureText(tt).width > qx - tx - 20 && tt.length > 4) tt = tt.slice(0, -2); c.fillText(tt === t ? t : tt + '…', tx, fy + 88 + i * 38); });
  if (o.qr && o.qr.width) { c.fillStyle = '#ffffff'; poRound(c, qx - 6, fy + 14, 142, 142, 14); c.fill(); c.drawImage(o.qr, qx, fy + 20, 130, 130); }
  return cv;
}

/* Rayons : types et couleurs */
const MG_REL = [
  { k: 'doux', l: 'Rappel courtois', t: 'Bonjour {client}, ici {pharmacie}. Petit rappel amical : il reste {montant} à régler sur votre compte ({bons}). Vous pouvez passer à la pharmacie ou payer par Wave ou Orange Money. Merci de votre confiance 🙏' },
  { k: 'echu', l: 'Échéance dépassée', t: 'Bonjour {client}, ici {pharmacie}. Votre crédit de {montant} ({bons}) {echeance_txt}. Merci de passer le régulariser dès que possible ou de nous indiquer une date. {lien_wave}' },
  { k: 'ferme', l: 'Dernier rappel', t: 'Bonjour {client}, ici {pharmacie}. Malgré nos rappels, {montant} restent dus depuis le {echeance}. Merci de régulariser sous 7 jours. Sans nouvelles de votre part, nous ne pourrons plus vous accorder de crédit. Pour en parler : {tel}.' }];
const MG_FETES = [
  { k: 'noel', e: '🎄', l: 'Noël', d: '25 décembre', md: '12-25', t: '🎄 Joyeux Noël {prenom} ! Toute l\'équipe de {pharmacie} vous souhaite, à vous et à vos proches, de belles fêtes pleines de santé et de joie. Merci de votre confiance.' },
  { k: 'an', e: '🎉', l: 'Nouvel An', d: '1er janvier', md: '01-01', t: '🎉 Bonne et heureuse année {annee}, {prenom} ! Que cette nouvelle année vous apporte santé, paix et réussite, à vous et à votre famille. Avec toute l\'équipe de {pharmacie}.' },
  { k: 'tabaski', e: '🐑', l: 'Tabaski', d: 'date lunaire', t: '🐑 Tabaski Mubarak {prenom} ! {pharmacie} vous souhaite une excellente fête de Tabaski. Que Dieu accepte nos prières et nous accorde santé et paix. Dewenati !' },
  { k: 'korite', e: '🌙', l: 'Korité', d: 'date lunaire', t: '🌙 Korité Mubarak {prenom} ! Toute l\'équipe de {pharmacie} vous souhaite une bonne fête de Korité. Que Dieu accepte notre jeûne. Dewenati !' },
  { k: 'ramadan', e: '🌙', l: 'Début du Ramadan', d: 'date lunaire', t: '🌙 Ramadan Mubarak {prenom} ! {pharmacie} vous souhaite un bon mois de Ramadan, dans la foi et la santé. Pensez à bien vous hydrater après la rupture du jeûne.' },
  { k: 'tamkharit', e: '🌙', l: 'Tamkharit', d: 'date lunaire', t: '🌙 Bonne fête de Tamkharit {prenom} ! {pharmacie} vous souhaite, à vous et à votre famille, une nouvelle année musulmane de paix et de santé.' },
  { k: 'magal', e: '🕌', l: 'Grand Magal', d: 'date lunaire', t: '🕌 Bon Magal {prenom} ! {pharmacie} vous souhaite un excellent Grand Magal de Touba. Que ce jour béni vous apporte paix et santé.' },
  { k: 'gamou', e: '🕌', l: 'Gamou', d: 'date lunaire', t: '🕌 Bon Gamou {prenom} ! {pharmacie} vous souhaite une bonne fête du Maouloud, dans la paix et la santé.' },
  { k: 'paques', e: '🐣', l: 'Pâques', d: 'mars ou avril', t: '🐣 Joyeuses Pâques {prenom} ! {pharmacie} vous souhaite de belles fêtes en famille, en bonne santé.' },
  { k: 'femmes', e: '💐', l: '8 mars', d: '8 mars', md: '03-08', t: '💐 Bonne fête {prenom} ! En cette Journée internationale des droits des femmes, toute l\'équipe de {pharmacie} vous rend hommage.' },
  { k: 'indep', e: '🇸🇳', l: '4 avril', d: '4 avril', md: '04-04', t: '🇸🇳 Bonne fête de l\'indépendance {prenom} ! {pharmacie} vous souhaite un joyeux 4 avril.' },
  { k: 'meres', e: '💐', l: 'Fête des mères', d: 'fin mai', t: '💐 Bonne fête des mères {prenom} ! Toute l\'équipe de {pharmacie} vous souhaite une très belle journée.' },
  { k: 'peres', e: '👔', l: 'Fête des pères', d: 'juin', t: '👔 Bonne fête des pères {prenom} ! Toute l\'équipe de {pharmacie} vous souhaite une excellente journée.' },
  { k: 'octrose', e: '🎗️', l: 'Octobre rose', d: 'octobre', t: '🎗️ Bonjour {prenom}, en ce mois d\'Octobre rose, {pharmacie} vous rappelle l\'importance du dépistage du cancer du sein. Parlez-en à votre médecin, nous sommes là pour vous conseiller.' },
  { k: 'diabete', e: '🔵', l: 'Journée du diabète', d: '14 novembre', md: '11-14', t: '🔵 Bonjour {prenom}, pour la Journée mondiale du diabète, {pharmacie} vous propose un contrôle de glycémie. Passez nous voir !' },
  { k: 'palu', e: '🛡️', l: 'Paludisme', d: '25 avril', md: '04-25', t: '🛡️ Bonjour {prenom}, {pharmacie} vous rappelle : dormez sous moustiquaire imprégnée et consultez dès la première fièvre. Ensemble contre le paludisme !' },
  { k: 'merci', e: '🙏', l: 'Merci', d: 'clients fidèles', t: '🙏 Bonjour {prenom}, toute l\'équipe de {pharmacie} vous remercie de votre fidélité. Votre santé, notre priorité !' },
  { k: 'annonce', e: '📣', l: 'Annonce', d: 'promotion, nouveauté', t: 'Bonjour {prenom}, {pharmacie} vous informe : ' },
  { k: 'garde', e: '🌙', l: 'Pharmacie de garde', d: 'nuit ou week-end', t: 'Bonjour {prenom}, {pharmacie} est de garde cette semaine, jour et nuit. Adresse : {adresse}. Téléphone : {tel}.' }];

export { PO_FMT, PO_STYLES, PO_OCC, poMix, poDraw, MG_REL, MG_FETES };
