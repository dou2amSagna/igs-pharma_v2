<template>
  <div class="appShell">
    <a class="skipLink" href="#contenu" @click.prevent="mainEl && mainEl.focus()">Aller au contenu</a>
    <header class="topbar">
      <button class="tbBtn" title="Menu" aria-label="Menu" @click="sideOpen = !sideOpen"><AppIcon name="menu" /></button>
      <div class="tbBrand">
        <img :src="settings.LogoImageURL ? assetUrl(settings.LogoImageURL) : '/logo-tuile.png'" :class="{ appTile: !settings.LogoImageURL }" alt="IGS Pharma">
        <div>
          <div class="bizName">{{ settings.BusinessName || 'Pharmacie' }}</div>
          <div class="bizSub">IGS Pharma</div>
        </div>
      </div>
      <div class="tbSpacer"></div>
      <div class="tbIcons">
        <!-- ordre : session de caisse, notifications de l'application, messages / appels, tiroir-caisse -->
        <button v-if="!meOnly && session.permissions.canCash !== false" class="shiftPill" :class="{ off: !pos.openShift }" :title="pos.openShift ? 'Caisse en cours ' + pos.openShift.ShiftID + ', ouverte par ' + (pos.shiftMine ? 'vous' : pos.openShift.Username) : 'Aucune caisse ouverte'" @click="session.has('shifts') ? $router.push('/shifts') : $router.push('/pos')">
          <span class="dot"></span><span class="spTxt">{{ pos.openShift ? 'Caisse ' + pos.openShift.ShiftID + (pos.shiftMine ? '' : ' · ' + pos.openShift.Username) : pos.loaded ? 'Caisse fermée' : 'Caisse' }}</span>
        </button>
        <button v-if="!off.online && !meOnly" class="shiftPill offPill" title="Hors ligne : journal du poste" @click="journal = true"><span class="dot"></span><span class="spTxt">Hors ligne · {{ off.pending }}</span></button>
        <button v-if="reviewBell" class="tbBtn bell" title="Ventes hors ligne à vérifier" @click="$router.push('/offline')"><AppIcon name="alert" /><span class="bellN">{{ off.reviewCount }}</span></button>
        <NotifBell />
        <TeamPanel v-if="session.has('messages') && off.online" />
        <CashDrawerButton v-if="!meOnly && session.has('pos') && session.permissions.canCash !== false" />
        <button v-if="!meOnly && session.has('help') && !session.off('ai')" class="tbBtn aiTb" title="Assistant IA" @click="setAi(!assistantOpen)"><AppIcon name="sparkle" /><span class="aiTbTxt">Assistant IA</span></button>
        <button class="tbBtn tbHideSm" title="Actualiser les données" @click="refreshAll"><AppIcon name="refresh" /></button>
        <button class="tbBtn tbHideSm" title="Thème clair / sombre" @click="toggleTheme"><AppIcon :name="theme === 'dark' ? 'sun' : 'moon'" /></button>
        <button v-if="session.user" class="userChip" :title="'Se déconnecter · version du ' + BUILD" @click="signOut">
          <span class="avatar"><AuthImage v-if="session.user.avatar" :url="session.user.avatar" /><template v-else>{{ initial }}</template></span>
          <span class="uTxt"><span class="un">{{ session.user.name || session.user.username }}</span><br><span class="ur">{{ roleLabel(session.user.role) }}</span></span>
          <span style="display:flex;opacity:.85"><AppIcon name="out" :size="15" /></span>
        </button>
      </div>
    </header>

    <div class="shell">
      <aside class="sidebar" :class="{ open: sideOpen }">
        <nav class="navScroll">
          <!-- Caisse hors ligne : indicateur en haut du menu (clic = journal du poste) -->
          <button v-if="!meOnly && (!off.online || off.pending || recentSync)" class="offBadge" :class="!off.online ? 'down' : off.pending ? 'wait' : 'done'" @click="journal = true">
            <AppIcon :name="!off.online ? 'alert' : off.pending ? 'refresh' : 'check'" :size="16" />
            <span v-if="!off.online"><b>Hors ligne depuis {{ sinceLabel }}</b><small>{{ off.pending }} opération{{ off.pending > 1 ? 's' : '' }} à envoyer{{ off.available ? '' : ' · poste non préparé' }}</small></span>
            <span v-else-if="off.pending"><b>{{ off.syncing ? 'Envoi en cours...' : off.offlineSession ? 'Reconnectez-vous' : off.others === off.pending ? 'À envoyer par leur auteur' : 'Envoi en attente' }}</b><small>{{ off.pending }} opération{{ off.pending > 1 ? 's' : '' }} à envoyer{{ off.others && !off.offlineSession ? ' (dont ' + off.others + ' d\'une autre personne : envoi à sa connexion)' : '' }}</small></span>
            <span v-else><b>Coupure : {{ off.lastSync.sent }} opération{{ off.lastSync.sent > 1 ? 's' : '' }} envoyée{{ off.lastSync.sent > 1 ? 's' : '' }}</b><small>{{ off.lastSync.review ? off.lastSync.review + ' à vérifier' : 'tout est enregistré' }}{{ off.lastSync.failed ? ' · ' + off.lastSync.failed + ' à refaire' : '' }}</small></span>
          </button>
          <!-- bascule Officine / RH (titulaire) : le menu change d'espace -->
          <div v-if="spaces.length > 1" class="spaceSwitch" role="tablist" aria-label="Espace">
            <button v-if="spaces.includes('office')" type="button" role="tab" :aria-selected="space === 'office'" :class="{ on: space === 'office' }" @click="setSpace('office')"><AppIcon name="store" :size="15" />Officine</button>
            <button v-if="spaces.includes('rh')" type="button" role="tab" :aria-selected="space === 'rh'" :class="{ on: space === 'rh' }" :title="hrTodo ? hrTodo + ' fiche(s) du personnel à compléter' : ''" @click="setSpace('rh')"><AppIcon name="users" :size="15" />RH<span v-if="hrTodo" class="ssBadge">{{ hrTodo }}</span></button>
          </div>
          <template v-if="space === 'rh'">
            <div class="navSec rhSec">Espace RH</div>
            <router-link v-for="n in rhItems" :key="n.key" :to="n.to" class="navItem" :class="{ active: isRhActive(n) }" @click="sideOpen = false">
              <span class="nIc"><AppIcon :name="n.icon" :size="17" /></span>{{ n.label }}
              <span v-if="n.badge" class="badge">{{ n.badge }}</span>
            </router-link>
          </template>
          <!-- Mon espace seul (connexion par l'onglet « Personnel ») : pointage, planning, congés, bulletins… -->
          <template v-if="space === 'me'">
            <div class="navSec rhSec">Mon espace</div>
            <router-link v-for="n in meItems" :key="n.key" :to="n.to" class="navItem" :class="{ active: isMeActive(n) }" @click="sideOpen = false">
              <span class="nIc"><AppIcon :name="n.icon" :size="17" /></span>{{ n.label }}
              <span v-if="n.key === 'messages' && chat.unread" class="badge">{{ chat.unread }}</span>
            </router-link>
          </template>
          <template v-for="(n, i) in (space === 'office' ? navItems : [])" :key="i">
            <div v-if="n.sec" class="navSec">{{ n.sec }}</div>
            <!-- menu déroulant (accordéon) : ouvert sur une de ses pages, ou au clic -->
            <div v-else-if="n.acc" class="navAcc" :class="{ open: accOpen(n) }">
              <button type="button" class="navItem accHead" :class="{ active: accActive(n) && !accOpen(n) }" :aria-expanded="accOpen(n)" @click="toggleAcc(n)">
                <span class="nIc"><AppIcon :name="n.icon" :size="17" /></span>{{ n.label }}<span class="accChev"><AppIcon name="chevd" :size="15" /></span>
              </button>
              <div v-show="accOpen(n)" class="accBody">
                <router-link v-for="c in n.children" :key="c.path" :to="'/' + c.path" class="navItem sub" :class="{ offDim: !off.online && !offlineOk(c) }" active-class="active" @click="sideOpen = false">
                  <span class="nIc"><AppIcon :name="c.icon" :size="15" /></span>{{ c.label }}
                  <span v-if="c.path === 'orders' && pos.heldCount" class="badge">{{ pos.heldCount }}</span>
                </router-link>
              </div>
            </div>
            <router-link v-else :to="'/' + n.path" class="navItem" :class="{ offDim: !off.online && !offlineOk(n) }" active-class="active" @click="sideOpen = false">
              <span class="nIc"><AppIcon :name="n.icon" :size="17" /></span>{{ n.label }}
              <span v-if="n.path === 'orders' && pos.heldCount" class="badge">{{ pos.heldCount }}</span>
              <span v-if="n.path === 'messages' && chat.unread" class="badge">{{ chat.unread }}</span>
            </router-link>
          </template>
        </nav>
        <!-- bas du menu de l'officine : assistant IA, aide et support, administration -->
        <div v-if="space === 'office'" class="navBottom">
          <router-link v-if="session.has('help') && !session.off('ai')" to="/assistant" class="navItem" active-class="active" @click="sideOpen = false"><span class="nIc"><AppIcon name="sparkle" :size="17" /></span>Assistant<span class="iaPill">IA</span></router-link>
          <div class="navSep"></div>
          <router-link v-if="session.has('help')" to="/support" class="navItem" :class="{ active: ['/support', '/help'].includes(route.path) }" @click="sideOpen = false"><span class="nIc"><AppIcon name="help" :size="17" /></span>Aide &amp; support<span v-if="supportUnread" class="badge">{{ supportUnread }}</span></router-link>
          <router-link v-if="adminItems.length && space === 'office'" to="/admin" class="navItem" :class="{ active: route.path === '/admin' || adminItems.some((a) => '/' + a.path === route.path) }" @click="sideOpen = false"><span class="nIc"><AppIcon name="shield" :size="17" /></span>Administration</router-link>
        </div>
        <div class="sideFoot">IGS Pharma v2</div>
      </aside>
      <main id="contenu" ref="mainEl" class="main" tabindex="-1">
        <div v-if="needPin" class="pinBanner"><AppIcon name="alert" :size="16" /><span>Hors ligne : pour continuer à vendre sur ce poste, reconnectez-vous avec votre <b>code PIN</b>.</span>
          <button class="btn primary sm" @click="toPinLogin">Connexion hors ligne</button></div>
        <div v-for="d in devAlerts" :key="d.key" class="annBanner danger"><AppIcon name="shield" :size="16" />
          <span><b>Nouvelle connexion à votre compte</b> · {{ d.device }} ({{ d.ip }}) le {{ d.at.slice(8, 10) }}/{{ d.at.slice(5, 7) }} à {{ d.at.slice(11, 16) }}. Était-ce vous ?</span>
          <button class="btn secondary sm" @click="answerDev(d, 'mine')">C'était moi</button><button class="btn primary sm" style="background:#b4232a;border-color:#b4232a" @click="answerDev(d, 'notme')">Ce n'était pas moi</button></div>
        <div v-for="a in annShown" :key="a.AnnID" class="annBanner" :class="a.Level"><AppIcon :name="a.Level === 'danger' || a.Level === 'warning' ? 'alert' : 'info'" :size="16" />
          <span><b>{{ a.Title }}</b><template v-if="a.Body"> · {{ a.Body }}</template></span>
          <button class="x" title="Masquer" @click="hideAnn(a)"><AppIcon name="x" :size="14" /></button></div>
        <div v-if="dutyAlert && route.path !== '/duties'" class="dutyBanner"><AppIcon name="calendar" :size="16" />
          <span><b>{{ dutyAlert.daysLeft === 0 ? 'Garde aujourd\'hui' : dutyAlert.daysLeft === 1 ? 'Garde demain' : 'Garde dans ' + dutyAlert.daysLeft + ' jours' }}</b> · {{ dutyAlert.Kind }} à partir du {{ dutyAlert.DateFrom.split('-').reverse().join('/') }}<template v-if="!dutyAlert.SharedAt"> · pensez à publier l'affiche sur WhatsApp</template></span>
          <button class="btn primary sm" @click="router.push({ path: '/duties', query: { duty: dutyAlert.DutyID } })">Préparer l'affiche</button>
          <button class="x" title="Masquer pour aujourd'hui" @click="hideDuty"><AppIcon name="x" :size="14" /></button></div>
        <!-- à la connexion : caisse déjà ouverte par un collègue, on y vend directement ou depuis un comptoir -->
        <div v-if="shiftNotice" class="annBanner shiftNotice"><AppIcon name="clock" :size="16" />
          <span><b>Caisse en cours : {{ pos.openShift.ShiftID }}</b> · ouverte par {{ pos.shiftMine ? 'vous' : pos.openShift.Username }} le {{ fmtDate(pos.openShift.OpeningTime) }}. Vendez directement : vos ventes s'y ajoutent à votre nom. Plusieurs clients à la fois ? Utilisez les comptoirs.</span>
          <button class="btn primary sm" @click="$router.push('/pos')">Vendre</button>
          <button v-if="session.has('tables')" class="btn secondary sm" @click="$router.push('/counters')">Comptoirs</button>
          <button class="x" title="Masquer" aria-label="Masquer" @click="shiftSeen = pos.openShift.ShiftID"><AppIcon name="x" :size="14" /></button></div>
        <router-view :key="routeKey" />
        <HrNotified />
        <ForcePassword />
      </main>
    </div>

    <JournalModal v-if="journal" @close="journal = false" />
    <!-- conditions d'utilisation : lecture et signature obligatoires -->
    <div v-if="terms" class="termsBack"><div class="termsBox">
      <h3><AppIcon name="edit" :size="18" />Conditions d'utilisation</h3>
      <p class="fHint" style="margin:0 0 8px">{{ terms.profile === 'pharmacist_cashier' ? 'Votre profil a changé (pharmacien qui encaisse aussi) : ' : '' }}Lisez et acceptez ces conditions pour utiliser le logiciel (version {{ terms.Version }}).</p>
      <pre class="termsTxt">{{ terms.Text }}</pre>
      <label class="chk"><input v-model="termsOk" type="checkbox"> J'ai lu ces conditions et je m'engage à les respecter.</label>
      <div style="display:flex;gap:8px;justify-content:flex-end;margin-top:10px"><button class="btn secondary" @click="signOut">Se déconnecter</button><button class="btn primary" :disabled="!termsOk" @click="signTerms">Signer et continuer</button></div>
    </div></div>

    <!-- assistant IA : volet à droite, accessible depuis toutes les pages -->
    <transition name="aiSlide"><aside v-if="assistantOpen && route.path !== '/assistant' && !session.off('ai') && !meOnly" class="aiDrawer">
      <div class="aiDrHead"><span><AppIcon name="sparkle" :size="17" /> Assistant IA</span><span style="display:flex;gap:4px"><button class="tbBtn" title="Plein écran" @click="setAi(false); router.push('/assistant')"><AppIcon name="fullscreen" :size="16" /></button><button class="tbBtn" title="Fermer" @click="setAi(false)"><AppIcon name="x" :size="16" /></button></span></div>
      <AssistantChat compact />
    </aside></transition>

    <!-- aide et support : bulle toujours accessible (chat d'assistance, WhatsApp, mode d'emploi) -->
    <div v-if="!meOnly && session.has('help') && route.path !== '/support'" class="helpFab" :class="{ open: helpOpen, onPos: route.path === '/pos' }">
      <div v-if="helpOpen" class="helpPanel">
        <div class="hpHead"><b>Besoin d'aide ?</b><small>{{ supportInfo.name || 'Assistance IGS Pharma' }}{{ supportInfo.hours ? ' · ' + supportInfo.hours : '' }}</small></div>
        <button class="hpItem" @click="helpOpen = false; setAi(true)"><AppIcon name="sparkle" :size="18" /><span><b>Assistant IA</b><small>Réponse immédiate à vos questions</small></span></button>
        <button class="hpItem" @click="goSupport({ new: '' })"><AppIcon name="mail" :size="18" /><span><b>Chat d'assistance</b><small>Ouvrir une demande, suivre les réponses</small></span><span v-if="supportUnread" class="hpBadge">{{ supportUnread }}</span></button>
        <button class="hpItem wa" @click="quickWhatsApp"><AppIcon name="whatsapp" :size="18" /><span><b>WhatsApp</b><small>Écrire directement à l'assistance</small></span></button>
        <button class="hpItem" @click="goSupport({})"><AppIcon name="list" :size="18" /><span><b>Mes demandes</b><small>Conversations en cours</small></span></button>
        <button class="hpItem" @click="helpOpen = false; router.push('/help')"><AppIcon name="help" :size="18" /><span><b>Mode d'emploi</b><small>Guides pas à pas</small></span></button>
      </div>
      <button class="fabBtn" :title="helpOpen ? 'Fermer' : 'Aide et support'" @click="toggleHelp"><AppIcon :name="helpOpen ? 'x' : 'help'" :size="22" /><span v-if="supportUnread && !helpOpen" class="fabBadge">{{ supportUnread }}</span></button>
    </div>
    <div id="scrim" :class="{ show: sideOpen }" @click="sideOpen = false"></div>
    <!-- appels audio / vidéo : sonnerie et appel en cours visibles sur toutes les pages -->
    <CallOverlay v-if="session.has('messages')" />

    <nav id="mobileTabs">
      <div class="inner">
        <template v-for="t in mobileTabs" :key="t.key">
          <button class="mt" :class="{ active: activeTab === t.key }" @click="goTab(t)">
            <AppIcon :name="t.icon" :size="19" /><span>{{ t.label }}</span>
            <span v-if="t.key === 'cart' && pos.totals.items" class="cartN">{{ pos.totals.items }}</span>
          </button>
        </template>
      </div>
    </nav>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import AuthImage from '../components/AuthImage.vue';
import { NAV, homeFor, spacesFor } from '../nav.js';
import { useSession } from '../stores/session.js';
import { usePos } from '../stores/pos.js';
import { useUi } from '../stores/ui.js';
import { useScanner } from '../stores/scanner.js';
import { useOffline } from '../stores/offline.js';
import JournalModal from '../components/JournalModal.vue';
import NotifBell from '../components/NotifBell.vue';
import TeamPanel from '../components/chat/TeamPanel.vue';
import CashDrawerButton from '../components/pos/CashDrawerButton.vue';
import CallOverlay from '../components/chat/CallOverlay.vue';
import { useChat } from '../stores/chat.js';
import AssistantChat from '../components/AssistantChat.vue';
import { assistantOpen } from '../utils/assistant.js';
const setAi = (v) => { assistantOpen.value = v; };
import { api } from '../api.js';
import HrNotified from '../components/hr/HrNotified.vue';
import ForcePassword from '../components/ForcePassword.vue';
import { assetUrl, roleLabel, fmtDate } from '../utils/format.js';
import { startWorkstation } from '../utils/workstation.js';

const session = useSession();
const pos = usePos();
const chat = useChat();
const ui = useUi();
const router = useRouter();
const route = useRoute();
const sideOpen = ref(false);
const off = useOffline();
// connexion par l'onglet « Personnel » : Mon espace seul (ni caisse, ni officine, ni aide de l'officine)
const meOnly = computed(() => session.space === 'me');
const journal = ref(false);
// pages utilisables pendant une coupure (même règle que router.js) : caisse, Achat - BL, avoirs clients, aide
const OFFLINE_OK = ['pos', 'help', 'purchases', 'avoirs'];
const offlineOk = (n) => OFFLINE_OK.includes(n.module) && n.option !== 'supply';
const tick = ref(Date.now());
const tickTimer = setInterval(() => { tick.value = Date.now(); }, 30000);
const sinceLabel = computed(() => (off.since ? new Date(off.since).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }).replace(':', ' h ') : ''));
const recentSync = computed(() => off.lastSync && tick.value - off.lastSync.at < 30 * 60 * 1000);
// session ouverte avant la coupure mais clés pas en mémoire (page rechargée sans réseau) : il faut le code PIN
const needPin = computed(() => !meOnly.value && !off.online && !off.available && session.token !== 'offline' && off.users.length > 0);
function toPinLogin() { session.clear(); router.push('/login'); }
const reviewBell = computed(() => !meOnly.value && off.online && off.reviewCount > 0 && (session.isAdmin || session.user.role === 'Manager'));
const mainEl = ref(null);
const refreshTick = ref(0);
// IGS Dico : la même vue reste ouverte sur toutes les pages /dico/… (le cadre n'est pas rechargé)
const routeKey = computed(() => (route.path.startsWith('/dico/') ? '/dico' : route.path) + ':' + refreshTick.value);
const settings = computed(() => session.settings || {});
// version de l'application chargée dans cet onglet (date de mise en ligne), visible au survol du nom
const BUILD = typeof __APP_BUILD__ === 'string' ? new Date(__APP_BUILD__).toLocaleString('fr-FR', { dateStyle: 'short', timeStyle: 'short' }) : 'développement';
const initial = computed(() => String(session.user.name || session.user.username || 'U').trim().charAt(0).toUpperCase());

/* caisse en cours annoncée à la connexion, tant qu'on n'est pas allé vendre */
const shiftSeen = ref('');
const shiftNotice = computed(() => !meOnly.value && !!pos.openShift && session.canWrite('pos') && shiftSeen.value !== pos.openShift.ShiftID
  && !['/pos', '/shifts', '/counters'].includes(route.path));
watch(() => route.path, (p) => { if (p === '/pos' && pos.openShift) shiftSeen.value = pos.openShift.ShiftID; });

/* administration : pages regroupées derrière un seul lien du menu */
const adminItems = computed(() => NAV.filter((n) => n.group === 'admin' && session.sees(n)));

/* aide et support : non lus (réponses de l'assistance ou demandes de l'équipe) */
const helpOpen = ref(false);
const supportUnread = ref(0);
const supportInfo = ref({});
let supportPolled = false;
async function pollSupport() {
  if (!session.has('help') || !off.online || meOnly.value) return;
  try {
    const r = await api.get('/support/unread');
    if (supportPolled && r.unread > supportUnread.value && route.path !== '/support') ui.toast('Aide et support : nouveau message.');
    supportUnread.value = r.unread; supportPolled = true;
  } catch (e) { /* hors ligne */ }
}
async function toggleHelp() {
  helpOpen.value = !helpOpen.value;
  if (helpOpen.value && !supportInfo.value.name) supportInfo.value = await api.get('/support/info').catch(() => ({}));
}
function goSupport(query) { helpOpen.value = false; router.push({ path: '/support', query: { ...query, from: route.path } }); }
async function quickWhatsApp() {
  const { diagnostics, whatsappLink } = await import('../utils/support.js');
  if (!supportInfo.value.name) supportInfo.value = await api.get('/support/info').catch(() => ({}));
  helpOpen.value = false;
  window.open(whatsappLink(supportInfo.value.whatsapp, `Bonjour ${supportInfo.value.name || 'Assistance IGS Pharma'}, j'ai besoin d'aide :\n\n\n— Informations du poste —\n` + diagnostics(session, { page: route.path, pending: off.pending })), '_blank', 'noopener');
}
const supportTimer = setInterval(pollSupport, 60000);
const onSupportRead = () => setTimeout(pollSupport, 300);
window.addEventListener('support-read', onSupportRead);
onBeforeUnmount(() => { clearInterval(supportTimer); window.removeEventListener('support-read', onSupportRead); });
setTimeout(pollSupport, 1500);

/* fiches du personnel créées avec les comptes, à compléter : badge sur RH et sur « Employés » (titulaire, RH) */
const hrTodo = ref(0);
async function pollHrTodo() {
  if (!(session.has('hr') || session.has('hrstaff')) || !off.online || meOnly.value) return;
  try { const r = await api.get('/hr/todo'); hrTodo.value = Number(r.employeesToComplete) || 0; } catch (e) { /* hors ligne ou sans droit */ }
}
setTimeout(pollHrTodo, 2000);
const hrTodoTimer = setInterval(pollHrTodo, 120000);
window.addEventListener('hr-todo', pollHrTodo);
onBeforeUnmount(() => { clearInterval(hrTodoTimer); window.removeEventListener('hr-todo', pollHrTodo); });

/* Onglets du menu (spacesFor) : Officine et RH pour le titulaire, RH seul pour le profil RH, l'officine pour les
   autres ; Mon espace seul après une connexion par l'onglet « Personnel ». */
const spaces = computed(() => spacesFor(session));
// borne de pointage (QR de la caisse principale) : comptes qui ouvrent une caisse ou gèrent les postes
const canBorne = computed(() => session.has('clock') && (session.isAdmin || !!session.permissions.canCash || (session.permissions.javaPermissions || []).includes('device:manage')));
/* Espace RH : ses rubriques dans le menu, à la place de celles de l'officine */
const RH_PATHS = ['/hr', '/clock'];
const inRh = (p, q) => RH_PATHS.includes(p) || (p === '/assistant' && q && q.topic === 'rh');
const rhItems = computed(() => {
  if (!spaces.value.includes('rh')) return [];
  const staff = session.has('hr') || session.has('hrstaff');
  const pay = session.has('hr') || session.has('payview');
  const hrTab = (key, label, icon) => ({ key, label, icon, to: { path: '/hr', query: { tab: key } }, path: '/hr' });
  return [
    hrTab('dash', 'Tableau de bord', 'chart'),
    ...(staff ? [{ ...hrTab('emp', 'Employés', 'users'), badge: hrTodo.value || 0, to: { path: '/hr', query: hrTodo.value ? { tab: 'emp', todo: '1' } : { tab: 'emp' } } }, hrTab('plan', 'Planning et gardes', 'calendar'), hrTab('att', 'Présences', 'clock'), hrTab('leave', 'Congés et absences', 'palm')] : []),
    ...(pay ? [hrTab('pay', session.has('hr') ? 'Paie et avances' : 'Paie (lecture seule)', 'wallet')] : []),
    ...(canBorne.value ? [{ key: 'clock', label: 'Pointage', icon: 'fingerprint', to: '/clock', path: '/clock' }] : []),
    ...(staff ? [{ key: 'rhai', label: 'Assistant RH', icon: 'sparkle', to: { path: '/assistant', query: { topic: 'rh' } }, path: '/assistant' }] : []),
    ...(staff && (session.isAdmin || session.user.role === 'Manager') ? [hrTab('journal', 'Journal RH', 'list')] : []),
    // profil RH seul (pas d'officine) : sa page Mon espace pour pointer, voir son planning, ses congés…
    ...(!spaces.value.includes('office') && session.has('me') ? [{ key: 'me', label: 'Mon espace', icon: 'user', to: '/me', path: '/me' }] : [])
  ];
});
/* Mon espace seul (connexion par l'onglet « Personnel ») : les rubriques de la page Mon espace dans le menu */
const meItems = computed(() => {
  const meTab = (key, label, icon) => ({ key, label, icon, to: { path: '/me', query: { tab: key } }, path: '/me' });
  return [
    { key: 'today', label: 'Pointer et aujourd\'hui', icon: 'fingerprint', to: '/me', path: '/me' },
    meTab('plan', 'Mon planning', 'calendar'), meTab('leaves', 'Mes congés', 'palm'), meTab('slips', 'Mes bulletins de paie', 'doc'),
    meTab('money', 'Avances et épargne', 'wallet'), meTab('hours', 'Mes heures', 'clock'), meTab('profile', 'Mon profil', 'user'),
    meTab('desk', 'Communications', 'chat'),
    ...(session.has('messages') ? [{ key: 'messages', label: 'Messagerie', icon: 'mail', to: '/messages', path: '/messages' }] : [])
  ];
});
function isMeActive(n) {
  if (route.path !== n.path) return false;
  if (n.path !== '/me') return true;
  return (route.query.tab || 'today') === n.key;
}
/* espace affiché : celui de la page ouverte ; l'aide, l'assistant, Mon espace ouverts depuis le menu RH le gardent */
const SHARED = ['/me', '/messages', '/help', '/support', '/assistant'];
function spaceOf(p, q) {
  if (meOnly.value) return 'me';
  if (!spaces.value.includes('office')) return 'rh';
  return spaces.value.includes('rh') && inRh(p, q) ? 'rh' : 'office';
}
const space = ref(spaceOf(route.path, route.query));
watch(() => route.fullPath, () => {
  const s = spaceOf(route.path, route.query);
  if (s === 'office' && space.value === 'rh' && SHARED.includes(route.path)) return;
  space.value = s;
});
function isRhActive(n) {
  if (route.path !== n.path) return false;
  if (n.path === '/assistant') return route.query.topic === 'rh';
  if (n.path !== '/hr') return true;
  const first = rhItems.value.find((x) => x.path === '/hr');
  return (route.query.tab || (first && first.key)) === n.key;
}
function setSpace(v) {
  if (space.value === v || !spaces.value.includes(v)) return;
  space.value = v;
  if (v === 'rh') { if (!inRh(route.path, route.query) && rhItems.value[0]) router.push(rhItems.value[0].to); }
  else if (inRh(route.path, route.query)) { const h = homeFor(session); if (h !== route.path) router.push(h); }
}

// Masque les rubriques vides (sections sans page autorisée) ; l'espace RH a son propre menu.
// Menu déroulant : l'entrée { accordion } regroupe les pages { parent } qui la suivent (affiché s'il en reste une).
const navItems = computed(() => {
  const out = [];
  let pending = null;
  const groups = {};
  NAV.forEach((n) => {
    if (n.sec) { pending = n; return; }
    if (n.accordion) { groups[n.accordion] = { acc: true, key: n.accordion, label: n.label, icon: n.icon, open: !!n.open, children: [] }; return; }
    if (!session.sees(n)) return;
    if (n.parent && groups[n.parent]) {
      const g = groups[n.parent];
      if (!g.children.length) { if (pending) { out.push(pending); pending = null; } out.push(g); }
      g.children.push(n);
      return;
    }
    // RH : dans l'onglet RH (titulaire, profil RH) ; la borne de pointage reste dans l'officine pour les caisses
    if (n.module === 'hrspace' || (n.module === 'clock' && (spaces.value.includes('rh') || !canBorne.value))) return;
    if (n.hide) return; // page ouverte par un onglet d'une autre (ex. proformas dans Factures)
    if (n.bottom) return; // regroupé en bas du menu (assistant, aide et support, administration)
    if (pending) { out.push(pending); pending = null; }
    out.push(n);
  });
  // menu déroulant d'une seule page autorisée (ex. caissier) : la page s'affiche directement
  return out.map((x) => (x.acc && x.children.length === 1 ? x.children[0] : x));
});

const accState = ref(JSON.parse(localStorage.getItem('igs.navAcc') || '{}'));
const accActive = (g) => g.children.some((c) => route.path === '/' + c.path);
const accOpen = (g) => (accState.value[g.key] !== undefined ? accState.value[g.key] : accActive(g) || g.open);
function toggleAcc(g) {
  accState.value = { ...accState.value, [g.key]: !accOpen(g) };
  localStorage.setItem('igs.navAcc', JSON.stringify(accState.value));
}
// une page du menu déroulant ouverte (lien, recherche) : le menu s'ouvre
watch(() => route.path, () => {
  navItems.value.filter((g) => g.acc && accActive(g) && accState.value[g.key] === false).forEach((g) => { accState.value = { ...accState.value, [g.key]: true }; });
});

const mobileTabs = computed(() => (meOnly.value ? [] : [
  { key: 'pos', label: 'Produits', icon: 'box', path: '/pos', module: 'pos' },
  { key: 'cart', label: 'Panier', icon: 'cart', path: '/pos', module: 'pos' },
  { key: 'orders', label: 'Attente', icon: 'hold', path: '/orders', module: 'orders' },
  { key: 'counters', label: 'Comptoirs', icon: 'table', path: '/counters', module: 'tables' },
  { key: 'reports', label: 'Rapports', icon: 'chart', path: '/reports', module: 'reports' }
].filter((t) => session.has(t.module))));
const activeTab = computed(() => (route.path === '/pos' ? (pos.mobileCartOpen ? 'cart' : 'pos') : route.path.slice(1)));
function goTab(t) {
  pos.mobileCartOpen = t.key === 'cart';
  router.push(t.path);
}

/* thème */
const theme = ref(document.documentElement.getAttribute('data-theme') === 'dark' ? 'dark' : 'light');
function toggleTheme() {
  theme.value = theme.value === 'dark' ? 'light' : 'dark';
  document.documentElement.setAttribute('data-theme', theme.value);
  try { localStorage.setItem('pharmpos_theme', theme.value); } catch (e) { /* stockage indisponible */ }
  window.dispatchEvent(new CustomEvent('themechange'));
}

async function refreshAll() {
  await ui.run('Actualisation...', async () => {
    pos.invalidate();
    await session.loadLists(true);
    if (session.has('pos')) await pos.load(true);
    refreshTick.value++;
    ui.toast('Données actualisées.');
  });
}

/**
 * Ordre de la Supervision reçu par ce poste : message affiché, ou fermeture de session / verrouillage. Le panier en
 * cours est d'abord mis en attente (rien n'est perdu), puis l'utilisateur revient à l'écran de connexion.
 */
async function onStationCommand(c) {
  const by = c.by ? ' (' + c.by + ')' : '';
  const clean = (t) => String(t || '').replace(/[<>&]/g, '');
  if (c.action === 'MESSAGE') {
    ui.ask({ title: 'Message de la direction' + by, icon: 'chat', message: clean(c.text), buttons: [{ label: 'Bien reçu', value: true, cls: 'primary' }] });
    return;
  }
  if (pos.cart.length) { try { await api.post('/orders/hold', pos.payload({ sendKot: false, orderId: pos.sourceOrderId })); } catch (e) { /* panier gardé tel quel */ } }
  useScanner().stop();
  chat.stop();
  off.endOfflineSession();
  await session.logout();
  pos.$reset();
  router.push('/login');
  ui.ask({ title: c.action === 'LOCK' ? 'Poste verrouillé à distance' : 'Session fermée à distance', icon: 'lock',
    message: (c.action === 'LOCK' ? 'Ce poste a été verrouillé' : 'Votre session a été fermée') + ' depuis la supervision' + by + '.' + (c.text ? '<br>' + clean(c.text) : '') + '<br>Le panier en cours a été mis en attente. Reconnectez-vous pour continuer.',
    buttons: [{ label: 'OK', value: true, cls: 'primary' }] });
}
let stopStation = null;

async function signOut() {
  if (!(await ui.confirm('Déconnexion', 'Se déconnecter de la caisse ?', 'Se déconnecter'))) return;
  useScanner().stop();
  chat.stop();
  off.endOfflineSession();
  await session.logout();
  pos.$reset();
  router.push('/login');
}

watch(() => route.path, () => { if (mainEl.value) mainEl.value.scrollTop = 0; if (route.path !== '/pos') pos.mobileCartOpen = false; });

const onKey = (e) => {
  if (e.key === 'F2' && session.has('pos') && !meOnly.value) { e.preventDefault(); router.push('/pos'); }
};
onBeforeUnmount(() => clearInterval(tickTimer));
/* rappel des gardes : N jours avant (réglage DutyAlertDays, 2 par défaut), masquable pour la journée */
const dutyAlert = ref(null);
const dutyKey = (x) => 'duty-hide-' + x.DutyID + '-' + new Date().toISOString().slice(0, 10);
async function loadDuty() {
  if (session.off('duties') || meOnly.value) return;
  try { const r = await api.get('/duties/upcoming'); dutyAlert.value = r.soon.find((x) => { try { return !localStorage.getItem(dutyKey(x)); } catch (e) { return true; } }) || null; } catch (e) { dutyAlert.value = null; }
}
function hideDuty() { try { localStorage.setItem(dutyKey(dutyAlert.value), '1'); } catch (e) { /* stockage indisponible */ } dutyAlert.value = null; }
onMounted(loadDuty);
/* annonces de l'équipe IGS (console) et rappel d'abonnement */
const anns = ref([]), annHidden = ref([]);
try { annHidden.value = JSON.parse(localStorage.getItem('igs-ann-hidden') || '[]'); } catch (e) { annHidden.value = []; }
const annShown = computed(() => anns.value.filter((a) => !annHidden.value.includes(String(a.AnnID) + (String(a.AnnID).startsWith('sub-') ? new Date().toISOString().slice(0, 10) : ''))));
async function loadAnn() { try { anns.value = (await api.get('/announcements')).rows; } catch (e) { anns.value = []; } }
function hideAnn(a) {
  annHidden.value = [...annHidden.value, String(a.AnnID) + (String(a.AnnID).startsWith('sub-') ? new Date().toISOString().slice(0, 10) : '')].slice(-60);
  try { localStorage.setItem('igs-ann-hidden', JSON.stringify(annHidden.value)); } catch (e) { /* stockage indisponible */ }
  // compté par la console (« masquée par ») ; « Relancer » la fait réapparaître (nouvelle version)
  if (!String(a.AnnID).startsWith('sub-')) { api.post(`/announcements/${a.AnnID}/hide`, { version: a.Version }).then(() => { anns.value = anns.value.filter((x) => x.AnnID !== a.AnnID); }).catch(() => {}); }
}
/* conditions d'utilisation à signer (première connexion, nouvelle version, changement de profil) */
const terms = ref(null), termsOk = ref(false);
async function loadTerms() { try { terms.value = (await api.get('/terms/pending')).terms; } catch (e) { terms.value = null; } }
async function signTerms() { try { await api.post('/terms/sign', { version: terms.value.Version }); terms.value = null; termsOk.value = false; } catch (e) { ui.error(e); } }
onMounted(loadTerms);
/* nouvel appareil du propriétaire : confirmé (ou coupé) depuis ses autres appareils */
const devAlerts = ref([]);
async function loadDevAlerts() { if (!session.isAdmin) return; try { devAlerts.value = (await api.get('/security/alerts')).rows; } catch (e) { devAlerts.value = []; } }
async function answerDev(d, answer) { try { await api.post('/security/answer', { key: d.key, answer }); devAlerts.value = devAlerts.value.filter((x) => x.key !== d.key); ui.toast(answer === 'mine' ? 'Merci, appareil confirmé.' : 'Appareil déconnecté : changez votre mot de passe (Mon compte).', answer !== 'mine'); } catch (e) { ui.error(e); } }
onMounted(loadDevAlerts);
onMounted(loadAnn);
watch(() => route.path, (p, o) => { if (o === '/duties') loadDuty(); });
onMounted(async () => {
  // session restaurée après rechargement : clés hors ligne, copie et envoi du journal en attente
  if (off.online && session.token !== 'offline' && !meOnly.value) off.afterLogin();
  document.addEventListener('keydown', onKey);
  session.loadLists();
  // messagerie temps réel (messages, présence, appels entrants)
  if (off.online && session.token !== 'offline' && session.has('messages')) chat.start();
  // charge la session de caisse ouverte pour la pastille du bandeau
  if (session.has('pos') && !pos.loaded && !meOnly.value) { try { await pos.load(); } catch (e) { /* affiché par la page */ } }
});
// état du poste pour la Supervision (utilisateur, écran, caisse, tiroir) et ordres reçus
onMounted(() => { stopStation = startWorkstation({ session, pos, route, off, onCommand: onStationCommand }); });
onBeforeUnmount(() => { document.removeEventListener('keydown', onKey); if (stopStation) stopStation(); });
</script>

<style scoped>
.termsBack { position: fixed; inset: 0; background: rgba(8,24,28,.6); z-index: 200; display: grid; place-items: center; padding: 16px; }
.termsBox { background: var(--card); border-radius: 16px; width: min(720px, 100%); max-height: 92vh; display: flex; flex-direction: column; padding: 18px 20px; }
.termsBox h3 { display: flex; gap: 8px; align-items: center; margin: 0 0 6px; }
.termsTxt { flex: 1; overflow: auto; white-space: pre-wrap; font-family: inherit; font-size: 13px; background: var(--soft); border-radius: 10px; padding: 12px; margin: 0 0 10px; min-height: 200px; }
.annBanner { display: flex; align-items: center; gap: 10px; margin: 0 0 10px; padding: 9px 14px; border-radius: 12px; font-size: 13px; background: #E3EEFB; border: 1px solid #9DBFE8; color: #0D3C61; }
.annBanner span { flex: 1; } .annBanner .x { background: none; border: 0; cursor: pointer; color: inherit; padding: 4px; }
.annBanner.warning { background: #FDF0D5; border-color: #E9B449; color: #5A3E00; } .annBanner.danger { background: #FBE3E4; border-color: #E59AA0; color: #7A1E2B; } .annBanner.success { background: #E6F4EC; border-color: #8EBD9D; color: #1F5E3A; }
.dutyBanner { display: flex; align-items: center; gap: 10px; margin: 0 0 12px; padding: 9px 14px; border-radius: 12px; background: #FDF0D5; border: 1px solid #E9B449; color: #5A3E00; font-size: 13px; }
.dutyBanner span { flex: 1; }
.dutyBanner .x { background: none; border: 0; cursor: pointer; color: inherit; padding: 4px; }
.navBottom { padding: 6px 10px 8px; border-top: 1px solid var(--side-line); }
.navSep { height: 1px; background: var(--side-line); margin: 6px 4px; }
.iaPill { margin-left: auto; background: #fff; color: #14262E; font-size: 10px; font-weight: 800; border-radius: 99px; padding: 2px 9px; letter-spacing: .3px; }

.aiTb { width: auto; padding: 0 11px; gap: 6px; background: linear-gradient(135deg, rgba(142,189,157,.25), rgba(250,213,100,.25)); }
.aiTbTxt { font-weight: 700; font-size: 12.5px; }
@media (max-width: 1100px) { .aiTbTxt { display: none; } .aiTb { padding: 0; width: 38px; } }
.aiDrawer { position: fixed; top: 0; right: 0; bottom: 0; width: min(420px, 100vw); z-index: 70; background: var(--card); box-shadow: -10px 0 30px rgba(0,0,0,.18); display: flex; flex-direction: column; border-left: 1px solid var(--line); }
.aiDrHead { display: flex; align-items: center; justify-content: space-between; padding: 10px 12px; background: var(--side-bg); color: #fff; font-weight: 700; }
.aiDrHead span:first-child { display: flex; align-items: center; gap: 8px; }
.aiDrHead .tbBtn { color: #fff; }
.aiSlide-enter-active, .aiSlide-leave-active { transition: transform .22s ease; }
.aiSlide-enter-from, .aiSlide-leave-to { transform: translateX(100%); }

.helpFab { position: fixed; right: 18px; bottom: 18px; z-index: 60; display: flex; flex-direction: column; align-items: flex-end; gap: 10px; }
/* caisse : la bulle d'aide passe à gauche pour ne pas couvrir le bouton Valider */
.helpFab.onPos { right: auto; left: 10px; bottom: 8px; align-items: flex-start; }
.helpFab.onPos .fabBtn { width: 38px; height: 38px; }
.fabBtn { width: 54px; height: 54px; border-radius: 50%; border: none; cursor: pointer; color: #14262E; background: linear-gradient(135deg, #8EBD9D, #FAD564); box-shadow: 0 6px 18px rgba(0,0,0,.22); display: flex; align-items: center; justify-content: center; position: relative; transition: transform .18s; }
.fabBtn:hover { transform: scale(1.06); }
.fabBadge { position: absolute; top: -3px; right: -3px; background: #25D366; color: #fff; font-size: 11px; font-weight: 800; border-radius: 99px; padding: 2px 6px; border: 2px solid var(--card); }
.helpPanel { width: 290px; background: var(--card); color: var(--ink); border: 1px solid var(--line); border-radius: 16px; box-shadow: var(--shadow-lg); overflow: hidden; animation: hpIn .18s ease-out; }
@keyframes hpIn { from { opacity: 0; transform: translateY(8px); } to { opacity: 1; transform: none; } }
.hpHead { padding: 13px 15px; background: var(--side-bg); color: #fff; display: grid; gap: 2px; }
.hpHead small { color: var(--side-mut); font-size: 11.5px; }
.hpItem { display: flex; align-items: center; gap: 11px; width: 100%; padding: 11px 15px; border: none; border-top: 1px solid var(--line); background: transparent; color: var(--ink); text-align: left; cursor: pointer; font: inherit; }
.hpItem:hover { background: var(--softer); }
.hpItem span { display: grid; gap: 1px; flex: 1; }
.hpItem small { color: var(--muted); font-size: 11.5px; }
.hpItem.wa :deep(.ic) { color: #25D366; }
.hpBadge { flex: none !important; background: #25D366; color: #fff; border-radius: 99px; font-size: 11px; font-weight: 800; padding: 1px 7px; }
@media (max-width: 900px) { .helpFab { bottom: 76px; right: 12px; } .fabBtn { width: 48px; height: 48px; } }

.spaceSwitch { display: grid; grid-template-columns: 1fr 1fr; gap: 4px; padding: 4px; margin: 2px 2px 6px; border-radius: 12px; background: rgba(255,255,255,.06); border: 1px solid var(--side-line); }
.spaceSwitch button { display: flex; align-items: center; justify-content: center; gap: 6px; padding: 8px 6px; border: none; border-radius: 9px; background: transparent; color: var(--side-ink); font-weight: 700; font-size: 13px; cursor: pointer; transition: background .18s, color .18s; }
.spaceSwitch button:hover { background: var(--side-act); }
.spaceSwitch .ssBadge { background: #E5484D; color: #fff; border-radius: 99px; font-size: 10.5px; font-weight: 800; padding: 0 6px; line-height: 17px; min-width: 17px; text-align: center; }
.spaceSwitch button.on { background: linear-gradient(135deg, #E9B449, #D9963A); color: #14262E; box-shadow: 0 2px 8px rgba(0,0,0,.18); }
.rhSec { color: var(--side-accent); }

.offBadge { display: flex; align-items: flex-start; gap: 9px; width: 100%; text-align: left; border: none; border-radius: 11px; padding: 10px 11px; margin: 0 0 8px; font-size: 12.5px; line-height: 1.3; }
.offBadge span { display: flex; flex-direction: column; }
.offBadge small { opacity: .85; font-size: 11.5px; margin-top: 2px; }
.offBadge.down { background: #FAD564; color: #3d2f00; }
.offBadge.wait { background: rgba(250, 213, 100, .22); color: #F4E3A1; }
.offBadge.done { background: rgba(142, 189, 157, .22); color: #D6EBDD; }
.offDim { opacity: .45; }
.pinBanner { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; background: var(--warn-bg); color: var(--warn-ink); border-radius: 12px; padding: 10px 14px; margin-bottom: 14px; font-size: 13.5px; }
.pinBanner span { flex: 1; }
.offPill { background: #FAD564 !important; color: #3d2f00 !important; border-color: #FAD564 !important; }
.offPill .dot { background: #B0573C !important; box-shadow: none !important; }
.bell { position: relative; }
.bellN { position: absolute; top: 2px; right: 2px; background: var(--danger); color: #fff; font-size: 9.5px; font-weight: 800; min-width: 16px; height: 16px; border-radius: 99px; display: flex; align-items: center; justify-content: center; }
</style>
