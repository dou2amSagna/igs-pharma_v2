// IGS Dico dans IGS Pharma (menu déroulant « IGS Dico », page DicoView : /dico/<page>).
//
// L'application IGS Dico (index.html, bibliothèque bib/, dictionnaires dict/) est reprise telle quelle ; ce fichier
// l'adapte quand elle s'ouvre dans le cadre d'IGS Pharma :
//   - pas d'écran de connexion ni d'abonnement : l'utilisateur d'IGS Pharma a l'accès complet (formule Pro) ;
//   - pas de barre latérale ni d'administration (abonnés, paiements, contenus, formules) ; pas de « Mon abonnement »
//     ni de « Produits » (inventaire WinPharm de démonstration) : le menu d'IGS Pharma donne les pages ;
//   - la première page vient du lien (#cours) ; ensuite IGS Pharma envoie { type: 'igs-dico:go', view } et
//     IGS Dico signale chaque page ouverte { type: 'igs-dico:view', view } (menu et adresse d'IGS Pharma à jour) ;
//   - nom et identifiant de l'utilisateur : window.IGS_DICO_HOST de la page parente (jamais dans l'adresse).
// Ouverte seule (hors d'IGS Pharma), la page renvoie vers /dico/home (connexion d'IGS Pharma d'abord).
//
// Pour mettre IGS Dico à jour : remplacer index.html, bib/ et dict/, puis refaire dans index.html les retouches
// marquées « IGS Pharma » : la balise <script src="embed.js">, window.IGS_EMBED_MIXIN à la fin de App.mixins,
// et « !embed » sur les deux accès aux produits WinPharm (carte de l'accueil, « Mettre en pratique » d'un cours).
(function () {
  var parentWin = null;
  try { if (window.parent !== window && window.parent.location.origin === location.origin) parentWin = window.parent; } catch (e) { parentWin = null; }
  if (!parentWin) { location.replace('/dico/home'); return; }

  document.documentElement.classList.add('igs-embed');
  var css = document.createElement('style');
  css.textContent = 'html.igs-embed .side,html.igs-embed .burger,html.igs-embed .mask,html.igs-embed .topUser{display:none!important}';
  document.head.appendChild(css);

  // pages du menu d'IGS Pharma ; pages internes rattachées à leur page du menu ; les autres sont fermées ici
  var MENU = ['home', 'meds', 'subst', 'patho', 'cours', 'lang', 'anat', 'lib'];
  var PARENT = { med: 'meds', pat: 'patho', cours1: 'cours' };
  var menuOf = function (v) { return PARENT[v] || v; };
  var allowed = function (v) { return MENU.indexOf(menuOf(v)) >= 0; };
  var fromHash = function () { var k = decodeURIComponent(location.hash.replace(/^#/, '')); return MENU.indexOf(k) >= 0 ? k : ''; };
  var tell = function (k) { try { parentWin.postMessage({ type: 'igs-dico:view', view: k }, location.origin); } catch (e) { /* cadre fermé */ } };
  var onMessage = null;

  window.IGS_EMBED_MIXIN = {
    data: function () { return { embed: true }; },
    created: function () {
      var self = this;
      // une session de démonstration restée dans l'onglet ne remplace pas l'utilisateur d'IGS Pharma
      try { sessionStorage.removeItem('igsdico-demo-v1-me'); } catch (e) { /* stockage indisponible */ }
      var host = {};
      try { host = parentWin.IGS_DICO_HOST || {}; } catch (e) { host = {}; }
      this.me = { id: 'IGS-' + (host.userId || 'pharmacie'), nom: host.name || 'Équipe de la pharmacie', tel: '', login: '',
        role: 'user', profil: 'pro', plan: 'pro_a', exp: '2099-12-31', actif: true };
      var k = fromHash();
      if (k && k !== 'home') this.go(k);
      onMessage = function (ev) {
        if (ev.source !== parentWin || ev.origin !== location.origin || !ev.data || ev.data.type !== 'igs-dico:go') return;
        var v = ev.data.view;
        if (MENU.indexOf(v) >= 0 && v !== menuOf(self.view)) self.go(v);
      };
      window.addEventListener('message', onMessage);
    },
    beforeUnmount: function () { if (onMessage) window.removeEventListener('message', onMessage); },
    watch: {
      view: function (v, old) {
        if (!allowed(v)) { this.view = old && allowed(old) ? old : 'home'; return; }
        var k = menuOf(v);
        try { history.replaceState(null, '', '#' + k); } catch (e) { /* adresse inchangée */ }
        tell(k);
      }
    }
  };
})();
