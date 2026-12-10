/** Dernier mode de rangement choisi sur ce poste (shelf | fill | reserve). */
export function lastStoreMode() {
  try { const v = localStorage.getItem('igs-store-mode'); return ['shelf', 'fill', 'reserve'].includes(v) ? v : 'shelf'; } catch (e) { return 'shelf'; }
}
