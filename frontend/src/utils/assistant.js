// Conversation avec l'assistant IA : gardée en mémoire pendant la session (changement de page compris).
import { ref } from 'vue';
export const chat = ref([]);
export const assistantOpen = ref(false);

const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const inline = (l) => l.replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/(^|\s)\*(\S.+?)\*(?=\s|$)/g, '$1<i>$2</i>').replace(/`([^`]+)`/g, '<code>$1</code>')
  .replace(/\[([^\]]+)\]\((\/[a-z0-9\-/?=&;_]*)\)/gi, '<a href="#" class="aiLink" data-to="$2">$1</a>')
  .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/gi, '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>');
const cells = (l) => l.trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim());
/** Mise en forme légère et sûre : gras, italique, liens internes [texte](/page), listes, titres, petits tableaux. */
export function renderMd(text) {
  const lines = esc(text).split('\n');
  let html = '', list = false, table = null;
  const closeTable = () => {
    if (!table) return;
    const [head, ...rows] = table;
    html += '<div class="aiTableWrap"><table class="aiTable"><thead><tr>' + head.map((c) => '<th>' + inline(c) + '</th>').join('') + '</tr></thead><tbody>'
      + rows.map((r) => '<tr>' + r.map((c) => '<td>' + inline(c) + '</td>').join('') + '</tr>').join('') + '</tbody></table></div>';
    table = null;
  };
  lines.forEach((l) => {
    if (/^\s*\|.*\|\s*$/.test(l)) {
      if (list) { html += '</ul>'; list = false; }
      if (/^\s*\|[\s:|-]+\|\s*$/.test(l)) return; // ligne de séparation |---|
      (table = table || []).push(cells(l));
      return;
    }
    closeTable();
    const x = inline(l);
    const li = x.match(/^\s*(?:[-•*]|\d+[.)])\s+(.*)$/);
    if (li) { if (!list) { html += '<ul>'; list = true; } html += '<li>' + li[1] + '</li>'; return; }
    if (list) { html += '</ul>'; list = false; }
    const h = x.match(/^#{1,4}\s+(.*)$/);
    html += h ? '<p><b>' + h[1] + '</b></p>' : x.trim() ? '<p>' + x + '</p>' : '';
  });
  closeTable();
  if (list) html += '</ul>';
  return html;
}
