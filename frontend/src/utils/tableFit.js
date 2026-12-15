// Tableaux hors DataTable : jamais de barre de défilement horizontale. Le texte passe à la ligne (main.css) ; si un
// tableau dépasse encore la largeur de son conteneur, ses lignes s'affichent en fiches « libellé : valeur » (classe
// stacked, libellés repris de l'en-tête), et il redevient un tableau dès que la place revient. Classe noStack : exclu.
const SEL = 'table.dt:not(.fit):not(.noStack), table.miniTable:not(.noStack), table.cxTable:not(.noStack)';

function label(t) {
  const head = t.tHead && t.tHead.rows.length ? t.tHead.rows[t.tHead.rows.length - 1] : null;
  if (!head) return false;
  const names = [];
  for (const th of head.cells) for (let i = 0; i < (th.colSpan || 1); i++) names.push(th.textContent.replace(/[▲▼]/g, '').trim());
  const rows = [...t.tBodies].flatMap((b) => [...b.rows]).concat(t.tFoot ? [...t.tFoot.rows] : []);
  for (const tr of rows) {
    let i = 0;
    for (const td of tr.cells) {
      const v = (td.colSpan || 1) > 1 ? '' : names[i] || '';
      if (td.getAttribute('data-label') !== v) td.setAttribute('data-label', v);
      i += td.colSpan || 1;
    }
  }
  return true;
}

function check(t) {
  const box = t.parentElement;
  if (!box || !box.clientWidth) return;
  const w = box.clientWidth;
  if (t.classList.contains('stacked')) {
    if (w <= Number(t.dataset.stackW || 0) + 40) { label(t); return; }
    t.classList.remove('stacked');
  }
  if (t.offsetWidth > w + 1 && label(t)) {
    t.classList.add('stacked');
    t.dataset.stackW = String(w);
  }
}

let timer = 0;
function schedule() {
  if (timer) return;
  timer = setTimeout(() => {
    timer = 0;
    document.querySelectorAll(SEL).forEach(check);
  }, 200);
}

export function startTableFit() {
  if (typeof window === 'undefined' || typeof MutationObserver === 'undefined') return;
  new MutationObserver(schedule).observe(document.body, { childList: true, subtree: true });
  window.addEventListener('resize', schedule, { passive: true });
  schedule();
}
