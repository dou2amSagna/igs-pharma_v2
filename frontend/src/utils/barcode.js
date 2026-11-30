// Code-barres Code 128 (jeu B, chiffres et lettres) en SVG, sans bibliothèque : lu par toutes les douchettes et par le téléphone scanner.
const P = ['212222', '222122', '222221', '121223', '121322', '131222', '122213', '122312', '132212', '221213', '221312', '231212', '112232', '122132', '122231', '113222', '123122', '123221', '223211', '221132',
  '221231', '213212', '223112', '312131', '311222', '321122', '321221', '312212', '322112', '322211', '212123', '212321', '232121', '111323', '131123', '131321', '112313', '132113', '132311', '211313',
  '231113', '231311', '112133', '112331', '132131', '113123', '113321', '133121', '313121', '211331', '231131', '213113', '213311', '213131', '311123', '311321', '331121', '312113', '312311', '332111',
  '314111', '221411', '431111', '111224', '111422', '121124', '121421', '141122', '141221', '112214', '112412', '122114', '122411', '142112', '142211', '241211', '221114', '413111', '241112', '134111',
  '111242', '121142', '121241', '114212', '124112', '124211', '411212', '421112', '421211', '212141', '214121', '412121', '111143', '111341', '131141', '114113', '114311', '411113', '411311', '113141',
  '114131', '311141', '411131', '211412', '211214', '211232', '2331112'];

/** Renvoie un SVG (chaîne) du code donné ; height en unités, le SVG s'étire à la largeur de son conteneur. */
export function code128Svg(text, { height = 40, showText = true } = {}) {
  const s = String(text || '').replace(/[^\x20-\x7e]/g, '');
  if (!s) return '';
  const codes = [104, ...[...s].map((c) => c.charCodeAt(0) - 32)];
  let sum = 104;
  codes.slice(1).forEach((c, i) => { sum += c * (i + 1); });
  codes.push(sum % 103, 106);
  let x = 10, rects = '';
  codes.forEach((c) => {
    const pat = P[c];
    for (let i = 0; i < pat.length; i++) {
      const w = Number(pat[i]);
      if (i % 2 === 0) rects += `<rect x="${x}" y="0" width="${w}" height="${height}"/>`;
      x += w;
    }
  });
  const W = x + 10, H = height + (showText ? 13 : 0);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${W} ${H}" preserveAspectRatio="none" style="width:100%;height:100%">${rects}${showText ? `<text x="${W / 2}" y="${H - 1}" font-size="11" text-anchor="middle" font-family="Arial">${s.replace(/[&<>]/g, '')}</text>` : ''}</svg>`;
}
