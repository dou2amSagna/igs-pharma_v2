// Affiche « Pharmacie de garde » dessinée sur un canvas (PNG) : format statut WhatsApp (1080 × 1920) ou affiche (1240 × 1754).
const DAYS = ['DIMANCHE', 'LUNDI', 'MARDI', 'MERCREDI', 'JEUDI', 'VENDREDI', 'SAMEDI'];
const MONTHS = ['JANVIER', 'FÉVRIER', 'MARS', 'AVRIL', 'MAI', 'JUIN', 'JUILLET', 'AOÛT', 'SEPTEMBRE', 'OCTOBRE', 'NOVEMBRE', 'DÉCEMBRE'];
export const longDate = (d) => { const x = new Date(d + 'T12:00:00'); return `${DAYS[x.getDay()]} ${String(x.getDate()).padStart(2, '0')} ${MONTHS[x.getMonth()]} ${x.getFullYear()}`; };
export function dutyDates(duty) { return duty.DateFrom === duty.DateTo ? [longDate(duty.DateFrom)] : ['DU ' + longDate(duty.DateFrom), 'AU ' + longDate(duty.DateTo)]; }
export function dutyHours(duty) {
  if (duty.StartTime === '00:00' && duty.EndTime === '00:00') return '24 H / 24';
  const f = (t) => String(t || '').replace(':', ' H ').replace(' H 00', ' H');
  return `DE ${f(duty.StartTime)} À ${f(duty.EndTime)}${duty.EndTime <= duty.StartTime ? ' (LE LENDEMAIN)' : ''}`;
}
export const THEMES = {
  vert: { main: '#84B315', dark: '#3A6B35', title: '#1E8F3E', soft: '#EEF6E0', ink: '#14301A' },
  igs: { main: '#2E8B6E', dark: '#1B475D', title: '#1B475D', soft: '#EAF4EF', ink: '#10262F', accent: '#FAD564' },
  bleu: { main: '#1E88E5', dark: '#0D3C61', title: '#1565C0', soft: '#E8F1FB', ink: '#0B2236' }
};
const load = (src) => new Promise((res) => { if (!src) return res(null); const i = new Image(); i.crossOrigin = 'anonymous'; i.onload = () => res(i); i.onerror = () => res(null); i.src = src; });
function rr(ctx, x, y, w, h, r) { ctx.beginPath(); ctx.moveTo(x + r, y); ctx.arcTo(x + w, y, x + w, y + h, r); ctx.arcTo(x + w, y + h, x, y + h, r); ctx.arcTo(x, y + h, x, y, r); ctx.arcTo(x, y, x + w, y, r); ctx.closePath(); }
function fit(ctx, text, maxW, size, weight = '800', family = 'Arial, Helvetica, sans-serif') { let s = size; do { ctx.font = `${weight} ${s}px ${family}`; s -= 2; } while (ctx.measureText(text).width > maxW && s > 10); return s + 2; }
function cover(ctx, img, x, y, w, h) { const r = Math.max(w / img.width, h / img.height); const iw = img.width * r, ih = img.height * r; ctx.drawImage(img, x + (w - iw) / 2, y + (h - ih) / 2, iw, ih); }
function cross(ctx, cx, cy, s, color) { ctx.fillStyle = color; ctx.fillRect(cx - s / 6, cy - s / 2, s / 3, s); ctx.fillRect(cx - s / 2, cy - s / 6, s, s / 3); }

/**
 * Dessine l'affiche et renvoie le canvas. o = { duty, name, address, phone, logo, photo, qrText, theme, format: 'status' | 'poster', team }
 */
export async function drawDutyPoster(o) {
  const T = THEMES[o.theme] || THEMES.vert;
  const W = o.format === 'poster' ? 1240 : 1080, H = o.format === 'poster' ? 1754 : 1920;
  const c = document.createElement('canvas'); c.width = W; c.height = H;
  const ctx = c.getContext('2d');
  const [logo, photo] = await Promise.all([load(o.logo), load(o.photo)]);
  let qr = null;
  if (o.qrText) { try { const QR = await import('qrcode'); qr = await load(await QR.toDataURL(o.qrText, { margin: 1, width: 420, color: { dark: '#000000', light: '#ffffff' } })); } catch (e) { qr = null; } }
  const M = W * 0.06;
  const U = Math.min(W, H / 1.75); // échelle des textes : l'affiche A4 est moins haute que le statut
  // fond et bandes
  ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, W, H);
  ctx.fillStyle = T.main; ctx.fillRect(0, 0, W, H * 0.033);
  ctx.fillStyle = T.dark; ctx.fillRect(0, H - H * 0.033, W, H * 0.033);
  // décor : points et losanges
  const dots = (x, y, color) => { ctx.fillStyle = color; for (let i = 0; i < 3; i++) { ctx.beginPath(); ctx.arc(x + i * W * 0.04, y, W * 0.013, 0, 7); ctx.fill(); } };
  const diamonds = (x, y) => { ctx.fillStyle = T.main; for (let i = 0; i < 5; i++) { ctx.save(); ctx.translate(x, y + i * H * 0.026); ctx.rotate(Math.PI / 4); ctx.fillRect(-W * 0.011, -W * 0.011, W * 0.022, W * 0.022); ctx.restore(); } };
  // en-tête : logo + nom
  let y = H * 0.065;
  const logoS = U * 0.15;
  if (logo) { const r = Math.min(logoS / logo.width, logoS / logo.height); ctx.drawImage(logo, M, y, logo.width * r, logo.height * r); }
  else { ctx.fillStyle = T.soft; rr(ctx, M, y, logoS, logoS, logoS * 0.2); ctx.fill(); cross(ctx, M + logoS / 2, y + logoS / 2, logoS * 0.6, T.title); }
  const nameX = M + logoS + W * 0.03, nameW = W - nameX - M;
  const nm = String(o.name || 'PHARMACIE').toUpperCase();
  const words = nm.split(' ');
  let l1 = nm, l2 = '';
  ctx.font = `800 ${U * 0.075}px Arial`;
  if (ctx.measureText(nm).width > nameW && words.length > 1) { const half = Math.ceil(words.length / 2); l1 = words.slice(0, half).join(' '); l2 = words.slice(half).join(' '); }
  ctx.fillStyle = T.title; ctx.textBaseline = 'top';
  const s1 = fit(ctx, l1, nameW, U * 0.075); ctx.font = `800 ${s1}px Arial`; ctx.fillText(l1, nameX, y + (l2 ? 0 : logoS * 0.25));
  if (l2) { const s2 = fit(ctx, l2, nameW, s1); ctx.font = `800 ${s2}px Arial`; ctx.fillText(l2, nameX, y + s1 * 1.08); }
  y += logoS + H * 0.03;
  dots(W * 0.56, y - H * 0.01, T.dark);
  // photo et QR code
  const isStatus = o.format !== 'poster';
  const photoW = isStatus ? W - 2 * M : W * 0.56, photoH = isStatus ? H * 0.27 : H * 0.25;
  ctx.save(); rr(ctx, M, y, photoW, photoH, W * 0.06); ctx.clip();
  if (photo) cover(ctx, photo, M, y, photoW, photoH);
  else { const g = ctx.createLinearGradient(M, y, M + photoW, y + photoH); g.addColorStop(0, T.soft); g.addColorStop(1, '#ffffff'); ctx.fillStyle = g; ctx.fillRect(M, y, photoW, photoH); cross(ctx, M + photoW / 2, y + photoH / 2, Math.min(photoW, photoH) * 0.45, T.main); }
  ctx.restore();
  ctx.strokeStyle = T.main; ctx.lineWidth = W * 0.006; rr(ctx, M + W * 0.05, y - H * 0.012, photoW - W * 0.02, photoH, W * 0.06); ctx.stroke();
  let qrY;
  if (qr) {
    const qs = isStatus ? W * 0.26 : W * 0.28;
    const qx = isStatus ? W - M - qs - W * 0.035 : W - M - qs - W * 0.03;
    qrY = isStatus ? y + photoH - qs - W * 0.035 : y + (photoH - qs) / 2;
    ctx.fillStyle = T.main; rr(ctx, qx - W * 0.015, qrY - W * 0.015, qs + W * 0.03, qs + W * 0.03, W * 0.012); ctx.fill();
    ctx.fillStyle = '#ffffff'; ctx.fillRect(qx, qrY, qs, qs); ctx.drawImage(qr, qx + qs * 0.04, qrY + qs * 0.04, qs * 0.92, qs * 0.92);
    if (!isStatus) diamonds(W - M * 0.55, qrY + qs * 0.1);
  }
  y += photoH + (isStatus ? H * 0.06 : H * 0.035);
  // titre
  ctx.fillStyle = T.main; ctx.textAlign = 'center';
  const ts = fit(ctx, 'PHARMACIE DE GARDE', W - 2 * M, U * 0.105); ctx.font = `900 ${ts}px Arial`; ctx.fillText('PHARMACIE DE GARDE', W / 2, y);
  y += ts * 1.15;
  // type et horaires
  const sub = `${String(o.duty.Kind || '').replace('Garde ', '').toUpperCase()} · ${dutyHours(o.duty)}`;
  const ss = fit(ctx, sub, W - 2 * M, U * 0.042, '800'); ctx.font = `800 ${ss}px Arial`; ctx.fillStyle = T.dark; ctx.fillText(sub, W / 2, y);
  y += ss * (isStatus ? 1.6 : 1.4);
  // dates dans le bandeau
  const lines = dutyDates(o.duty);
  const ds = Math.min(...lines.map((l) => fit(ctx, l, W - 2 * M - W * 0.12, U * 0.072)));
  const boxH = ds * (lines.length * 1.25) + U * 0.08;
  ctx.fillStyle = T.main; rr(ctx, M, y, W - 2 * M, boxH, boxH * 0.35); ctx.fill();
  ctx.strokeStyle = T.dark; ctx.lineWidth = W * 0.004; rr(ctx, M + W * 0.01, y - H * 0.008, W - 2 * M, boxH, boxH * 0.35); ctx.stroke();
  ctx.fillStyle = '#ffffff'; ctx.font = `900 ${ds}px Arial`;
  lines.forEach((l, i) => ctx.fillText(l, W / 2, y + U * 0.04 + i * ds * 1.25));
  y += boxH + H * 0.04;
  // équipe de garde (facultatif)
  const contactH = U * 0.24, contactY = H - H * 0.075 - contactH;
  if (o.team && o.team.length && y + W * 0.05 < contactY - W * 0.07) { ctx.fillStyle = T.ink; const tl = 'Équipe de garde : ' + o.team.join(', '); const tsz = fit(ctx, tl, W - 2 * M, W * 0.032, '700'); ctx.font = `700 ${tsz}px Arial`; ctx.fillText(tl, W / 2, y); }
  // contact, ancré en bas de l'affiche
  ctx.textAlign = 'left';
  ctx.fillStyle = T.title; ctx.font = `900 ${U * 0.04}px Arial`; ctx.fillText('CONTACT', M + W * 0.12, contactY - U * 0.055);
  ctx.strokeStyle = T.dark; ctx.lineWidth = W * 0.004; rr(ctx, M + W * 0.05, contactY, W - 2 * M - W * 0.05, contactH, W * 0.08); ctx.stroke();
  const cx = M + W * 0.1;
  const addr = String(o.address || '').toUpperCase();
  ctx.fillStyle = T.main; ctx.beginPath(); ctx.arc(cx + W * 0.02, contactY + contactH * 0.32, W * 0.022, 0, 7); ctx.fill();
  ctx.fillStyle = T.title; ctx.textBaseline = 'middle'; const as = fit(ctx, addr, W - cx - M - W * 0.08, U * 0.048); ctx.font = `800 ${as}px Arial`; ctx.fillText(addr, cx + W * 0.06, contactY + contactH * 0.32);
  ctx.fillStyle = T.main; ctx.beginPath(); ctx.arc(cx + W * 0.02, contactY + contactH * 0.7, W * 0.022, 0, 7); ctx.fill();
  ctx.fillStyle = T.title; const ps = fit(ctx, String(o.phone || ''), W - cx - M - W * 0.08, U * 0.075, '900'); ctx.font = `900 ${ps}px Arial`; ctx.fillText(String(o.phone || ''), cx + W * 0.06, contactY + contactH * 0.7);
  ctx.textBaseline = 'top';
  dots(M, H - H * 0.075, T.main);
  return c;
}
export const canvasToBlob = (c) => new Promise((res) => c.toBlob((b) => res(b), 'image/png'));
