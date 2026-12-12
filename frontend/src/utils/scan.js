/** Scanner de documents : détection des bords, redressement, nettoyage (repris d'IGS en ligne, lib/core.js). */
export const SC_FILTERS = [{ k: 'auto', l: 'Document' }, { k: 'gray', l: 'Gris' }, { k: 'bw', l: 'Noir et blanc' }, { k: 'color', l: 'Photo d\'origine' }];
export function scImg(src) { return new Promise((ok, ko) => { const im = new Image(); im.onload = () => ok(im); im.onerror = () => ko(new Error('image illisible')); im.src = src; }); }
export async function scFromFile(f, max) { const url = URL.createObjectURL(f); try { const im = await scImg(url), r = Math.min(1, (max || 2400) / Math.max(im.naturalWidth, im.naturalHeight)), c = document.createElement('canvas'); c.width = Math.round(im.naturalWidth * r); c.height = Math.round(im.naturalHeight * r); c.getContext('2d').drawImage(im, 0, 0, c.width, c.height); return { src: c.toDataURL('image/jpeg', 0.9), w: c.width, h: c.height, im: c }; } finally { URL.revokeObjectURL(url); } }
/** Bords du document : seuil d'Otsu, plus grande zone claire, coins extrêmes. Renvoie 4 coins normalisés (haut-gauche, haut-droit, bas-droit, bas-gauche). */
export function scDetect(im) {
  const W0 = im.naturalWidth || im.width, H0 = im.naturalHeight || im.height, k = 320 / Math.max(W0, H0), w = Math.max(8, Math.round(W0 * k)), h = Math.max(8, Math.round(H0 * k));
  const c = document.createElement('canvas'); c.width = w; c.height = h; const g = c.getContext('2d'); g.drawImage(im, 0, 0, w, h); const d = g.getImageData(0, 0, w, h).data, n = w * h, gray = new Uint8Array(n), hist = new Array(256).fill(0);
  for (let i = 0; i < n; i++) { const v = (d[i * 4] * 0.299 + d[i * 4 + 1] * 0.587 + d[i * 4 + 2] * 0.114) | 0; gray[i] = v; hist[v]++; }
  let sum = 0; for (let i = 0; i < 256; i++) sum += i * hist[i]; let sB = 0, wB = 0, best = 0, thr = 128;
  for (let t = 0; t < 256; t++) { wB += hist[t]; if (!wB) continue; const wF = n - wB; if (!wF) break; sB += t * hist[t]; const mB = sB / wB, mF = (sum - sB) / wF, v = wB * wF * (mB - mF) * (mB - mF); if (v > best) { best = v; thr = t; } }
  const lab = new Int32Array(n), stack = new Int32Array(n); let bestL = 0, bestA = 0, cur = 0, ext = null;
  for (let s0 = 0; s0 < n; s0++) { if (lab[s0] || gray[s0] <= thr) continue; cur++; let sp = 0, area = 0; stack[sp++] = s0; lab[s0] = cur; const e = [Infinity, -Infinity, -Infinity, Infinity, 0, 0, 0, 0];
    while (sp) { const p = stack[--sp], x = p % w, y = (p / w) | 0; area++;
      if (x + y < e[0]) { e[0] = x + y; e[4] = p; } if (x + y > e[1]) { e[1] = x + y; e[5] = p; } if (x - y > e[2]) { e[2] = x - y; e[6] = p; } if (x - y < e[3]) { e[3] = x - y; e[7] = p; }
      if (x > 0 && !lab[p - 1] && gray[p - 1] > thr) { lab[p - 1] = cur; stack[sp++] = p - 1; } if (x < w - 1 && !lab[p + 1] && gray[p + 1] > thr) { lab[p + 1] = cur; stack[sp++] = p + 1; }
      if (y > 0 && !lab[p - w] && gray[p - w] > thr) { lab[p - w] = cur; stack[sp++] = p - w; } if (y < h - 1 && !lab[p + w] && gray[p + w] > thr) { lab[p + w] = cur; stack[sp++] = p + w; } }
    if (area > bestA) { bestA = area; bestL = cur; ext = e; } }
  const frac = bestA / n, pt = (p) => [(p % w + 0.5) / w, (((p / w) | 0) + 0.5) / h];
  if (!ext || frac < 0.12 || frac > 0.97) return [[0.03, 0.03], [0.97, 0.03], [0.97, 0.97], [0.03, 0.97]];
  const Q = [pt(ext[4]), pt(ext[6]), pt(ext[5]), pt(ext[7])], cx = Q.reduce((a, c) => a + c[0], 0) / 4, cy = Q.reduce((a, c) => a + c[1], 0) / 4;
  return Q.map(([x, y]) => [x + (cx - x) * 0.012, y + (cy - y) * 0.012]); // léger retrait : pas de liseré du fond
}
/** Redresse le quadrilatère q (coins normalisés) en rectangle, plus grand côté ≤ max. */
export function scWarp(im, q, max) {
  const W0 = im.naturalWidth || im.width, H0 = im.naturalHeight || im.height, P = q.map(([x, y]) => [x * W0, y * H0]), dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  let W = Math.max(dist(P[0], P[1]), dist(P[3], P[2])), H = Math.max(dist(P[0], P[3]), dist(P[1], P[2])); const r = Math.min(1, max / Math.max(W, H)); W = Math.max(16, Math.round(W * r)); H = Math.max(16, Math.round(H * r));
  // homographie (u,v) du rectangle → (x,y) de la photo
  const D = [[0, 0], [W, 0], [W, H], [0, H]], A = [], B = [];
  for (let i = 0; i < 4; i++) { const [u, v] = D[i], [x, y] = P[i]; A.push([u, v, 1, 0, 0, 0, -u * x, -v * x]); B.push(x); A.push([0, 0, 0, u, v, 1, -u * y, -v * y]); B.push(y); }
  for (let i = 0; i < 8; i++) { let m = i; for (let j = i + 1; j < 8; j++) if (Math.abs(A[j][i]) > Math.abs(A[m][i])) m = j; [A[i], A[m]] = [A[m], A[i]]; [B[i], B[m]] = [B[m], B[i]];
    for (let j = 0; j < 8; j++) { if (j === i || !A[i][i]) continue; const f = A[j][i] / A[i][i]; for (let k = i; k < 8; k++) A[j][k] -= f * A[i][k]; B[j] -= f * B[i]; } }
  const [a, b, c, d, e, f, g, h] = B.map((v, i) => v / A[i][i]);
  const sc0 = document.createElement('canvas'); sc0.width = W0; sc0.height = H0; const sg = sc0.getContext('2d'); sg.drawImage(im, 0, 0); const S = sg.getImageData(0, 0, W0, H0).data;
  const out = document.createElement('canvas'); out.width = W; out.height = H; const og = out.getContext('2d'), O = og.createImageData(W, H), od = O.data;
  for (let v = 0, o = 0; v < H; v++) for (let u = 0; u < W; u++, o += 4) {
    const den = g * u + h * v + 1; let x = (a * u + b * v + c) / den, y = (d * u + e * v + f) / den; if (x < 0) x = 0; if (y < 0) y = 0; if (x > W0 - 1.001) x = W0 - 1.001; if (y > H0 - 1.001) y = H0 - 1.001;
    const x0 = x | 0, y0 = y | 0, fx = x - x0, fy = y - y0, i00 = (y0 * W0 + x0) * 4, i10 = i00 + 4, i01 = i00 + W0 * 4, i11 = i01 + 4;
    for (let k = 0; k < 3; k++) od[o + k] = (S[i00 + k] * (1 - fx) + S[i10 + k] * fx) * (1 - fy) + (S[i01 + k] * (1 - fx) + S[i11 + k] * fx) * fy;
    od[o + 3] = 255; }
  og.putImageData(O, 0, 0); return out;
}
/** Nettoyage : correction de l'éclairage (fond blanc), puis gris ou noir et blanc. */
export function scClean(cv, mode) {
  if (mode === 'color') return cv; const W = cv.width, H = cv.height, g = cv.getContext('2d');
  const sm = document.createElement('canvas'); sm.width = Math.max(4, Math.round(W / 24)); sm.height = Math.max(4, Math.round(H / 24)); const sg = sm.getContext('2d'); sg.imageSmoothingQuality = 'high'; sg.drawImage(cv, 0, 0, sm.width, sm.height);
  // fond = maximum local (le papier) puis flou : le texte ne l'assombrit pas
  const sd = sg.getImageData(0, 0, sm.width, sm.height), t = new Uint8ClampedArray(sd.data), sw = sm.width, sh = sm.height;
  for (let y = 0; y < sh; y++) for (let x = 0; x < sw; x++) for (let k = 0; k < 3; k++) { let m = 0; for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) { const xx = Math.min(sw - 1, Math.max(0, x + dx)), yy = Math.min(sh - 1, Math.max(0, y + dy)); m = Math.max(m, t[(yy * sw + xx) * 4 + k]); } sd.data[(y * sw + x) * 4 + k] = m; }
  sg.putImageData(sd, 0, 0); const bg = document.createElement('canvas'); bg.width = W; bg.height = H; const bgg = bg.getContext('2d'); bgg.imageSmoothingQuality = 'high'; bgg.drawImage(sm, 0, 0, W, H);
  const I = g.getImageData(0, 0, W, H), d = I.data, b = bgg.getImageData(0, 0, W, H).data;
  for (let i = 0; i < d.length; i += 4) {
    let r = Math.min(255, d[i] / Math.max(24, b[i]) * 255), gg = Math.min(255, d[i + 1] / Math.max(24, b[i + 1]) * 255), bb = Math.min(255, d[i + 2] / Math.max(24, b[i + 2]) * 255);
    if (mode === 'auto') { // contraste doux : le texte fonce, le fond reste blanc
      const f = (v) => v > 235 ? 255 : Math.max(0, (v - 30) * 1.16); d[i] = f(r); d[i + 1] = f(gg); d[i + 2] = f(bb); }
    else { const l = r * 0.299 + gg * 0.587 + bb * 0.114; const v = mode === 'bw' ? (l < 178 ? 0 : 255) : (l > 232 ? 255 : Math.max(0, (l - 25) * 1.12)); d[i] = d[i + 1] = d[i + 2] = v; } }
  g.putImageData(I, 0, 0); return cv;
}
export function scRotate(cv, rot) { if (!rot) return cv; const o = document.createElement('canvas'), q = rot % 2 !== 0; o.width = q ? cv.height : cv.width; o.height = q ? cv.width : cv.height; const g = o.getContext('2d'); g.translate(o.width / 2, o.height / 2); g.rotate(rot * Math.PI / 2); g.drawImage(cv, -cv.width / 2, -cv.height / 2); return o; }
