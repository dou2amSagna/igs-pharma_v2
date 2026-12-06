<template>
  <PageHead title="Administration" sub="Comptes de l'équipe, paramètres de la pharmacie, listes, imports, caisse hors ligne et journal d'activité." />
  <div class="admGrid">
    <router-link v-for="c in cards" :key="c.to" :to="c.to" class="admCard">
      <span class="admIc"><AppIcon :name="c.icon" :size="20" /></span>
      <span class="admTxt"><b>{{ c.label }}</b><small>{{ c.desc }}</small></span>
      <AppIcon name="chevr" :size="16" class="admGo" />
    </router-link>
  </div>
  <p v-if="!cards.length" class="fHint">Aucune page d'administration n'est ouverte à votre rôle.</p>
</template>

<script setup>
import { computed } from 'vue';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { NAV } from '../nav.js';
import { useSession } from '../stores/session.js';

const session = useSession();
const DESC = {
  users: 'Comptes de l\'équipe, rôles et droits, « Voit la paie », « Gère le personnel ».',
  settings: 'Pharmacie, reçus, taxes, caisse, cachet et signature, assistance, sécurité.',
  lists: 'Catégories, unités, modes de paiement, motifs : les listes déroulantes.',
  'import-export': 'Modèles Excel, import du catalogue et des données, exports.',
  offline: 'Préparer les postes pour vendre pendant une coupure, codes PIN, journal.',
  audit: 'Chaque action : par qui, quand et le détail.'
};
const cards = computed(() => {
  const out = NAV.filter((n) => n.group === 'admin' && session.has(n.module)).map((n) => ({ to: '/' + n.path, label: n.label, icon: n.icon, desc: DESC[n.path] || '' }));
  if (session.isAdmin) {
    out.push({ to: '/supply?tab=ai', label: 'Réglages IA', icon: 'sparkle', desc: 'Clé de l\'IA Claude pour l\'assistant, la lecture des factures et les commandes.' });
    if (session.has('hrspace')) out.push({ to: '/hr?tab=emp&access=1', label: 'Accès du personnel', icon: 'lock', desc: 'Postes autorisés et horaires d\'ouverture (Espace RH → Employés).' });
  }
  return out;
});
</script>

<style scoped>
.admGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 12px; }
.admCard { display: flex; align-items: center; gap: 12px; padding: 15px; border-radius: 14px; border: 1px solid var(--line); background: var(--card); color: var(--ink); text-decoration: none; transition: transform .15s, box-shadow .15s, border-color .15s; }
.admCard:hover { transform: translateY(-2px); box-shadow: var(--shadow); border-color: var(--brand); }
.admIc { width: 42px; height: 42px; border-radius: 12px; background: var(--softer); color: var(--brand); display: flex; align-items: center; justify-content: center; flex: none; }
.admTxt { display: grid; gap: 3px; flex: 1; }
.admTxt small { color: var(--muted); font-size: 12px; line-height: 1.4; }
.admGo { color: var(--muted); }
</style>
