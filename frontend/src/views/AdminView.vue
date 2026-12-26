<template>
  <PageHead title="Administration" sub="Configuration de votre espace pharmacie : équipe et droits, présentation des documents, sécurité, caisse, relevés, WhatsApp, journal d'activité et réinitialisation des données d'essai." />
  <div class="admTabs" role="tablist" aria-label="Administration">
    <button v-for="t in tabs" :key="t.k" role="tab" :aria-selected="tab === t.k" :class="{ on: tab === t.k }" @click="go(t.k)"><AppIcon :name="t.icon" :size="15" />{{ t.label }}</button>
  </div>

  <!-- Organisation : résumé du compte + identité + outils d'administration -->
  <template v-if="tab === 'org'">
    <div class="card mb14"><div class="cardHead"><h3><AppIcon name="box" :size="16" /> Votre organisation</h3></div><div class="cardBody">
      <div class="orgGrid">
        <div><span>Pharmacie</span><b>{{ st.BusinessName || '—' }}</b></div>
        <div><span>Identifiant de connexion</span><b>{{ tenant || '—' }}</b></div>
        <div><span>Adresse</span><b>{{ [st.Address, st.City].filter(Boolean).join(', ') || '—' }}</b></div>
        <div><span>Téléphone</span><b>{{ st.Phone || '—' }}</b></div>
        <div><span>E-mail</span><b>{{ st.Email || '—' }}</b></div>
        <div><span>NINEA / RCCM</span><b>{{ [st.TaxID, st.RCCM].filter(Boolean).join(' · ') || '—' }}</b></div>
        <div><span>Compte connecté</span><b>{{ session.user.name || session.user.username }} · {{ roleTxt }}</b></div>
      </div>
    </div></div>
    <SettingsView v-if="session.has('settings')" section="org" />
    <h3 v-if="tools.length" class="admSec">Outils d'administration</h3>
    <div class="admGrid">
      <router-link v-for="c in tools" :key="c.to" :to="c.to" class="admCard">
        <span class="admIc"><AppIcon :name="c.icon" :size="20" /></span>
        <span class="admTxt"><b>{{ c.label }}</b><small>{{ c.desc }}</small></span>
        <AppIcon name="chevr" :size="16" class="admGo" />
      </router-link>
    </div>
  </template>

  <template v-else-if="tab === 'team'">
    <p class="fHint mb14">Chaque membre se connecte avec son identifiant et son mot de passe. Ses droits suivent son rôle ; ouvrez sa fiche pour autoriser ou refuser chaque fonctionnalité. Le propriétaire a toujours tous les droits.</p>
    <UsersView embedded />
  </template>

  <SettingsView v-else-if="tab === 'docs'" section="docs" />
  <DocDesignTab v-else-if="tab === 'design'" />

  <template v-else-if="tab === 'security'">
    <SettingsView section="security" />
    <div class="admGrid" style="margin-top:16px">
      <router-link v-for="c in securityLinks" :key="c.to" :to="c.to" class="admCard">
        <span class="admIc"><AppIcon :name="c.icon" :size="20" /></span>
        <span class="admTxt"><b>{{ c.label }}</b><small>{{ c.desc }}</small></span>
        <AppIcon name="chevr" :size="16" class="admGo" />
      </router-link>
    </div>
  </template>

  <template v-else-if="tab === 'cash'">
    <SettingsView section="cash" />
    <p class="fHint" style="margin-top:10px">Tiroir-caisse : il se règle sur chaque poste (bouton « Tiroir » de l'en-tête, puis « Modifier »), car il dépend de l'imprimante branchée.</p>
  </template>

  <SettingsView v-else-if="tab === 'readings'" section="readings" />
  <SettingsView v-else-if="tab === 'whatsapp'" section="whatsapp" />
  <AuditView v-else-if="tab === 'journal'" embedded />
  <SubscriptionDocsTab v-else-if="tab === 'subscription'" />
  <DataResetTab v-else-if="tab === 'reset'" />

  <p v-if="!tabs.length" class="fHint">Aucune page d'administration n'est ouverte à votre rôle.</p>
</template>

<script setup>
// Administration en onglets (comme le template) : chaque onglet réutilise les écrans existants (Paramètres par
// section, Utilisateurs, Journal d'audit). L'onglet est gardé dans l'adresse (?tab=...).
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import SettingsView from './SettingsView.vue';
import DocDesignTab from '../components/DocDesignTab.vue';
import UsersView from './UsersView.vue';
import AuditView from './AuditView.vue';
import DataResetTab from '../components/DataResetTab.vue';
import SubscriptionDocsTab from '../components/SubscriptionDocsTab.vue';
import { NAV } from '../nav.js';
import { getTenant } from '../api.js';
import { useSession } from '../stores/session.js';

const session = useSession();
const route = useRoute();
const router = useRouter();
const st = computed(() => session.settings || {});
const tenant = getTenant();
const ROLE = { Admin: 'Administrateur · Propriétaire', Manager: 'Gérant', Pharmacist: 'Pharmacien', Cashier: 'Caissier', Accountant: 'Comptable' };
const roleTxt = computed(() => ROLE[session.user.role] || session.user.role || '');
const settings = computed(() => session.has('settings'));
const tabs = computed(() => [
  { k: 'org', label: 'Organisation', icon: 'box' },
  session.has('users') && { k: 'team', label: 'Équipe et droits', icon: 'users' },
  settings.value && { k: 'docs', label: 'Factures, cachet et signature', icon: 'print' },
  settings.value && { k: 'design', label: 'Format des documents', icon: 'edit' },
  settings.value && { k: 'security', label: 'Sécurité et accès', icon: 'shield' },
  settings.value && { k: 'cash', label: 'Caisse et stock', icon: 'wallet' },
  settings.value && { k: 'readings', label: 'Relevés et commandes', icon: 'list' },
  settings.value && { k: 'whatsapp', label: 'WhatsApp', icon: 'whatsapp' },
  session.has('audit') && { k: 'journal', label: 'Journal d\'activité', icon: 'search' },
  settings.value && { k: 'subscription', label: 'Abonnement IGS Pharma', icon: 'doc' },
  session.isAdmin && { k: 'reset', label: 'Réinitialiser les données', icon: 'trashrestore' }
].filter(Boolean));
const tab = computed(() => (tabs.value.some((t) => t.k === route.query.tab) ? route.query.tab : 'org'));
const go = (k) => router.replace({ query: { ...route.query, tab: k } });

const DESC = {
  lists: 'Catégories, unités, modes de paiement, motifs : les listes déroulantes.',
  'import-export': 'Modèles Excel, import du catalogue et des données, exports.',
  migration: 'Reprise des données d\'un autre logiciel par l\'équipe IGS Pharma.',
  settings: 'Tous les paramètres sur une seule page.'
};
// pages d'administration qui ne sont pas un onglet
const tools = computed(() => NAV.filter((n) => n.group === 'admin' && !['users', 'audit', 'offline'].includes(n.path) && session.has(n.module))
  .map((n) => ({ to: '/' + n.path, label: n.label, icon: n.icon, desc: DESC[n.path] || '' })));
const securityLinks = computed(() => {
  const out = [];
  if (session.isAdmin && session.has('hrspace')) out.push({ to: '/hr?tab=emp&access=1', label: 'Accès du personnel', icon: 'lock', desc: 'Postes autorisés et horaires d\'ouverture : empêche de travailler en dehors de la pharmacie.' });
  if (session.has('offline')) out.push({ to: '/offline', label: 'Caisse hors ligne', icon: 'refresh', desc: 'Postes qui vendent pendant une coupure (jusqu\'à 72 h), codes PIN, journal.' });
  if (session.isAdmin) out.push({ to: '/procurement?tab=ai', label: 'Assistant IA', icon: 'sparkle', desc: 'État et consommation du mois : assistant, lecture des BL, relecture des commandes (réglé par IGS Pharma).' });
  return out;
});
</script>

<style scoped>
.admTabs { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 14px; }
.admTabs button { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--line2); background: var(--card); color: var(--ink); border-radius: 10px; padding: 7px 13px; font-weight: 700; font-size: 13px; cursor: pointer; }
.admTabs button.on { background: var(--brand); color: #fff; border-color: var(--brand); }
.orgGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 12px 18px; }
.orgGrid span { display: block; font-size: 11.5px; color: var(--muted); text-transform: uppercase; letter-spacing: .04em; font-weight: 700; }
.orgGrid b { font-size: 14px; }
.admSec { margin: 18px 0 10px; font-size: 15px; }
.admGrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 12px; }
.admCard { display: flex; align-items: center; gap: 12px; padding: 15px; border-radius: 14px; border: 1px solid var(--line); background: var(--card); color: var(--ink); text-decoration: none; transition: transform .15s, box-shadow .15s, border-color .15s; }
.admCard:hover { transform: translateY(-2px); box-shadow: var(--shadow); border-color: var(--brand); }
.admIc { width: 42px; height: 42px; border-radius: 12px; background: var(--softer); color: var(--brand); display: flex; align-items: center; justify-content: center; flex: none; }
.admTxt { display: grid; gap: 3px; flex: 1; }
.admTxt small { color: var(--muted); font-size: 12px; line-height: 1.4; }
.admGo { color: var(--muted); }
</style>
