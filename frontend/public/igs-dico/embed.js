// IGS Dico dans IGS Pharma (menu déroulant « IGS Dico », page DicoView : /dico/<page>).
//
// L'application IGS Dico (index.html, bibliothèque bib/, dictionnaires dict/) est reprise telle quelle ; ce fichier
// l'adapte quand elle s'ouvre dans le cadre d'IGS Pharma :
//   - pas d'écran de connexion ni d'abonnement : la formule (Gratuit, Premium, Pro) vient de la console IGS par
//     window.IGS_DICO_HOST de la page parente (nom, formule, niveau des contenus changé par IGS ; jamais dans l'adresse) ;
//   - pas de barre latérale ni d'accueil, ni d'administration (abonnés, paiements, contenus, formules : dans la
//     console IGS), ni de « Mon abonnement » ni de « Produits » (inventaire WinPharm de démonstration) ;
//   - un contenu réservé à une formule plus haute affiche un message (la formule se demande à IGS Pharma) ;
//   - la première page vient du lien (#cours) ; ensuite IGS Pharma envoie { type: 'igs-dico:go', view } et
//     IGS Dico signale chaque page ouverte { type: 'igs-dico:view', view } (menu et adresse d'IGS Pharma à jour).
// Mode catalogue (index.html?catalog=1, ouvert caché par la console IGS) : envoie la liste des contenus et des
// formules { type: 'igs-dico:catalog', items, plans } sans rien afficher.
// Ouverte seule (hors d'IGS Pharma), la page renvoie vers /dico/meds (connexion d'IGS Pharma d'abord).
//
// Pour mettre IGS Dico à jour : remplacer index.html, bib/ et dict/, puis refaire dans index.html les retouches
// marquées « IGS Pharma » : la balise <script src="embed.js">, window.IGS_EMBED_MIXIN à la fin de App.mixins,
// et « !embed » sur les deux accès aux produits WinPharm (carte de l'accueil, « Mettre en pratique » d'un cours).
// Ce fichier lit aussi BIBC, LECONS, PLANS0 et demoState d'IGS Dico : vérifier qu'ils existent toujours.
(function () {
  var parentWin = null;
  try { if (window.parent !== window && window.parent.location.origin === location.origin) parentWin = window.parent; } catch (e) { parentWin = null; }
  if (!parentWin) { location.replace('/dico/meds'); return; }
  var catalog = /[?&]catalog=1\b/.test(location.search);

  document.documentElement.classList.add('igs-embed');
  var css = document.createElement('style');
  css.textContent = 'html.igs-embed .side,html.igs-embed .burger,html.igs-embed .mask,html.igs-embed .topUser{display:none!important}';
  document.head.appendChild(css);

  // pages du menu d'IGS Pharma ; pages internes rattachées à leur page du menu ; les autres sont fermées ici
  var MENU = ['meds', 'subst', 'patho', 'cours', 'lang', 'anat', 'lib'];
  var PARENT = { med: 'meds', pat: 'patho', cours1: 'cours' };
  var menuOf = function (v) { return PARENT[v] || v; };
  var allowed = function (v) { return MENU.indexOf(menuOf(v)) >= 0; };
  var fromHash = function () { var k = decodeURIComponent(location.hash.replace(/^#/, '')); return MENU.indexOf(k) >= 0 ? k : ''; };
  var tell = function (msg) { try { parentWin.postMessage(msg, location.origin); } catch (e) { /* cadre fermé */ } };
  var onMessage = null;

  // formules : code de la console (FREE, PREMIUM, PRO) <-> formule et accès d'IGS Dico
  var PLAN_OF = { FREE: 'free', PREMIUM: 'public', PRO: 'pro_a' };
  var ACC_OF = { FREE: 'free', PREMIUM: 'public', PRO: 'pro' };
  var CODE_OF = { free: 'FREE', public: 'PREMIUM', pro: 'PRO' };
  var LABEL = { FREE: 'Gratuit', PREMIUM: 'Grand public Premium', PRO: 'Professionnel' };
  var PLAN_CODE = { free: 'FREE', public: 'PREMIUM', pro_a: 'PRO' };
  // données d'IGS Dico (constantes globales de index.html, lues une fois la page chargée)
  /* global BIBC, LECONS, PLANS0, demoState */
  var D = {
    bibc: function () { try { return typeof BIBC === 'undefined' ? [] : BIBC; } catch (e) { return []; } },
    lecons: function () { try { return typeof LECONS === 'undefined' ? [] : LECONS(); } catch (e) { return []; } },
    plans: function () { try { return typeof PLANS0 === 'undefined' ? [] : PLANS0; } catch (e) { return []; } },
    lib: function () { try { return typeof demoState === 'undefined' ? [] : demoState().lib || []; } catch (e) { return []; } }
  };

  /** Tous les contenus de la bibliothèque : documents d'IGS Dico, supports PDF des cours, leçons. */
  function contents() { return [].concat(D.lib(), D.bibc(), D.lecons()); }

  /** Niveau des contenus changé par IGS (console) : appliqué aux listes d'IGS Dico, sinon niveau d'origine. */
  function applyContentAccess(vm, map) {
    var base = {};
    contents().forEach(function (d) { if (d && d.id) base[d.id] = d.acces; });
    var apply = function (list) {
      (list || []).forEach(function (d) {
        if (!d || !d.id) return;
        var o = map[d.id];
        var v = o && ACC_OF[o] ? ACC_OF[o] : base[d.id] || d.acces;
        if (d.acces !== v) d.acces = v;
      });
    };
    apply(vm.st && vm.st.lib);
    apply(D.bibc());
    apply(D.lecons());
  }

  window.IGS_EMBED_MIXIN = {
    data: function () { return { embed: true }; },
    created: function () {
      var self = this;
      if (catalog) {
        var plans = D.plans().filter(function (p) { return PLAN_CODE[p.id]; }).map(function (p) {
          return { code: PLAN_CODE[p.id], name: p.nom, level: p.niveau, includes: p.inc || [] };
        });
        var items = contents().filter(function (d) { return d && d.id; }).map(function (d) {
          return { id: String(d.id), type: d.type || '', title: d.titre || '', cat: d.cat || '', access: CODE_OF[d.acces] || 'FREE' };
        });
        tell({ type: 'igs-dico:catalog', items: items, plans: plans });
        return;
      }
      // une session de démonstration restée dans l'onglet ne remplace pas l'utilisateur d'IGS Pharma
      try { sessionStorage.removeItem('igsdico-demo-v1-me'); } catch (e) { /* stockage indisponible */ }
      var host = {};
      try { host = parentWin.IGS_DICO_HOST || {}; } catch (e) { host = {}; }
      var code = PLAN_OF[host.plan] ? host.plan : 'PRO';
      this.me = { id: 'IGS-' + (host.userId || 'pharmacie'), nom: host.name || 'Équipe de la pharmacie', tel: '', login: '',
        role: 'user', profil: 'pro', plan: PLAN_OF[code], exp: '2099-12-31', actif: true };
      applyContentAccess(this, host.contentAccess || {});

      var levelOf = function (d) { return { free: 0, public: 1, pro: 2 }[d && d.acces] || 0; };
      var needLabel = function (d) { return LABEL[['FREE', 'PREMIUM', 'PRO'][levelOf(d)]]; };
      var askIgs = '\nLe titulaire peut demander une autre formule à IGS Pharma (Aide et support).';
      var locked = function (d) {
        self.box = { t: 'Contenu réservé', m: '« ' + (d.titre || 'Ce contenu') + ' » est ouvert à partir de la formule ' + needLabel(d)
          + '.\nVotre accès IGS Dico : formule ' + LABEL[code] + '.' + askIgs };
      };
      // abonnement, documents et leçons réservés : message d'IGS Pharma (pas de paiement Wave / Orange Money ici)
      var go0 = this.go, openDoc0 = this.openDoc, openCours0 = this.openCours;
      this.go = function (v) {
        if (v === 'abo') {
          self.box = { t: 'Formule IGS Dico', m: 'Votre accès IGS Dico : formule ' + LABEL[code] + '.\nLes contenus Premium et Pro s\'ouvrent avec la formule réglée par IGS Pharma pour la pharmacie ou pour votre compte.' + askIgs };
          return;
        }
        return go0(v);
      };
      this.openDoc = function (d) {
        if (d && d.type !== 'lecon' && !self.canDoc(d)) { locked(d); return; }
        return openDoc0(d);
      };
      this.openCours = function (id) {
        var l = D.lecons().filter(function (x) { return x.cid === id; })[0];
        if (l && !self.canDoc(l)) { locked(l); return; }
        return openCours0(id);
      };
      if (host.expired && host.message) {
        try {
          if (!sessionStorage.getItem('igs-dico-expired-seen')) { sessionStorage.setItem('igs-dico-expired-seen', '1'); this.box = { t: 'Formule IGS Dico', m: host.message + askIgs }; }
        } catch (e) { /* stockage indisponible */ }
      }

      this.go(fromHash() || 'meds');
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
        if (catalog) return;
        if (!allowed(v)) { this.view = old && allowed(old) ? old : 'meds'; return; }
        var k = menuOf(v);
        try { history.replaceState(null, '', '#' + k); } catch (e) { /* adresse inchangée */ }
        tell({ type: 'igs-dico:view', view: k });
      }
    }
  };
})();
