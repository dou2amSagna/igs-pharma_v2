<template>
  <PageHead title="Position de la pharmacie" sub="Placez la pharmacie sur la carte, enregistrez ses coordonnées, calculez de vrais itinéraires par la route et envoyez-les aux clients par WhatsApp.">
    <button class="btn secondary" @click="tourStart"><AppIcon name="help" :size="15" />Visite guidée de l'écran</button>
    <button class="btn secondary" :disabled="!has" @click="printPlan"><AppIcon name="print" :size="15" />Plan d'accès à imprimer</button>
  </PageHead>
  <div v-if="doc.state.error" class="ofErr">{{ doc.state.error }}</div>

  <div class="locGrid">
    <div>
      <div class="card mb14" data-tour="locPos">
        <div class="cardHead"><h3><AppIcon name="pin" :size="16" /> Carte</h3>
          <span v-if="has" class="pill ok">Position enregistrée{{ d.at ? ' le ' + new Date(d.at).toLocaleDateString('fr-FR') : '' }}</span><span v-else class="pill warn">À enregistrer</span></div>
        <div class="cardBody">
          <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:10px">
            <button v-if="can" class="btn primary" :disabled="busy === 'gps'" @click="gps"><AppIcon name="pin" :size="15" />{{ busy === 'gps' ? 'Recherche du GPS…' : 'Je suis à la pharmacie : prendre ma position' }}</button>
            <button v-if="has" class="btn secondary" @click="view.c = null"><AppIcon name="store" :size="15" />Centrer sur la pharmacie</button>
            <button v-if="route || shown" class="btn secondary" @click="fit(shown || route)"><AppIcon name="search" :size="15" />Voir tout l'itinéraire</button>
          </div>
          <div v-if="err" class="ofErr">{{ err }}</div>
          <div ref="mapEl" class="locMap" data-tour="locMap" :class="{ dragging: drag, pick: mode !== 'view' }" @pointerdown="pDown" @pointermove="pMove" @pointerup="pUp" @pointercancel="pUp" @wheel.prevent="wheel">
            <template v-if="has || from">
              <img v-for="t in tiles" :key="t.k" class="tile" :src="t.src" :style="{ left: t.left, top: t.top }" alt="" draggable="false" @error="tileErr++">
              <svg v-if="pathSaved" class="locRoute" width="1" height="1"><path class="halo" :d="pathSaved" /><path class="line saved" :d="pathSaved" /></svg>
              <svg v-if="pathCur" class="locRoute" width="1" height="1"><path class="halo" :d="pathCur" /><path :key="route && route.id" class="line" :d="pathCur" /></svg>
              <span v-if="fromXY" class="locMark a" :style="fromXY">A</span>
              <template v-if="has"><span class="locPulse" :style="pinXY"></span>
                <svg class="locMark pin" :style="pinXY" width="38" height="48" viewBox="0 0 38 48"><path d="M19 0C8.5 0 0 8.3 0 18.6 0 32.5 19 48 19 48s19-15.5 19-29.4C38 8.3 29.5 0 19 0z" fill="#1B475D" /><circle cx="19" cy="18.5" r="11" fill="#fff" /><path d="M16.6 11h4.8v5.1h5.1v4.8h-5.1V26h-4.8v-5.1h-5.1v-4.8h5.1z" fill="#3FA86B" /></svg></template>
              <div class="locModes" @pointerdown.stop><button :class="{ on: mode === 'view' }" @click="mode = 'view'">Déplacer la carte</button><button v-if="can" :class="{ on: mode === 'place' }" @click="mode = 'place'">Placer la pharmacie</button><button :class="{ on: mode === 'from' }" @click="mode = 'from'">Choisir un départ</button></div>
              <div class="locZoom" @pointerdown.stop><button title="Rapprocher" @click="zoom(1)">+</button><button title="Éloigner" @click="zoom(-1)">−</button></div>
              <span v-if="mode !== 'view'" class="locHint">{{ mode === 'place' ? 'Touchez l\'entrée de la pharmacie sur la carte' : 'Touchez le point de départ du client' }}</span>
              <div v-if="tileErr > 3" class="locEmpty" style="background:rgba(238,243,234,.9);pointer-events:none"><div><b>Fond de carte indisponible</b><br><small>Connexion à OpenStreetMap impossible depuis ce poste. La position, les itinéraires et les liens fonctionnent quand même.</small></div></div>
              <span class="locAttr" @pointerdown.stop>© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">contributeurs OpenStreetMap</a></span>
            </template>
            <div v-else class="locEmpty"><div><b>Aucune position enregistrée</b><br><small>Prenez la position GPS à la pharmacie, recherchez l'adresse, ou saisissez les coordonnées dans « Mes coordonnées ».</small></div></div>
          </div>
          <div v-if="has" class="locCoord"><span>Latitude <b>{{ d.lat.toFixed(6) }}</b></span><span>Longitude <b>{{ d.lng.toFixed(6) }}</b></span><span v-if="d.acc">Précision ± {{ Math.round(d.acc) }} m</span><span>Glissez pour déplacer la carte, molette ou +/− pour zoomer.</span></div>
        </div>
      </div>

      <div class="card mb14" data-tour="locInfo">
        <div class="cardHead"><h3><AppIcon name="user" :size="16" /> Mes coordonnées</h3><span class="muted" style="font-size:12.5px">{{ doc.savedAt.value ? 'Enregistré à ' + doc.savedAt.value : 'Enregistrées dans le logiciel' }}</span></div>
        <div class="cardBody">
          <div v-if="can" class="field"><label>Rechercher une adresse ou un lieu</label>
            <div style="display:flex;gap:8px"><input v-model="q" type="text" placeholder="ex. Mairie de Keur Massar, Dakar" @keyup.enter="search('q')"><button class="btn secondary" :disabled="busy === 'q'" @click="search('q')">{{ busy === 'q' ? 'Recherche…' : 'Rechercher' }}</button></div>
            <ul v-if="hits.length" class="locHits"><li v-for="h in hits" :key="h.id" @click="pickHit(h)"><b>{{ h.name }}</b><br><small class="muted">{{ h.full }}</small></li></ul></div>
          <fieldset :disabled="!can" style="border:none;padding:0;margin:0">
            <div class="grid2" style="gap:0 14px">
              <div class="field"><label>Nom de la pharmacie</label><input :value="S.BusinessName" type="text" disabled title="Paramètres → Pharmacie"></div>
              <div class="field"><label>Quartier, ville</label><input v-model="d.city" type="text" placeholder="ex. Keur Massar, Dakar" @change="doc.save"></div>
              <div class="field" style="grid-column:1/-1"><label>Adresse</label><div style="display:flex;gap:8px"><input v-model="d.address" type="text" :placeholder="S.Address || 'Adresse de la pharmacie'" @change="doc.save"><button v-if="can && has" class="btn secondary" type="button" :disabled="busy === 'rev'" title="Retrouver l'adresse à partir de la position" @click="reverse">{{ busy === 'rev' ? '…' : 'Depuis la carte' }}</button></div></div>
              <div class="field"><label>Téléphone</label><input v-model="d.phone" type="tel" :placeholder="S.Phone || ''" @change="doc.save"></div>
              <div class="field"><label>WhatsApp de la pharmacie</label><input v-model="d.wa" type="tel" @change="doc.save"></div>
              <div class="field"><label>E-mail</label><input v-model="d.email" type="email" @change="doc.save"></div>
              <div class="field"><label>Horaires</label><input v-model="d.hours" type="text" @change="doc.save"></div>
              <div class="field"><label>Repère principal</label><input v-model="d.landmark" type="text" placeholder="ex. En face de la grande mosquée" @change="doc.save"></div>
              <div class="field"><label>Accès, stationnement</label><input v-model="d.access" type="text" placeholder="ex. Entrée de plain-pied, parking devant" @change="doc.save"></div>
              <div class="field"><label>Latitude</label><input v-model="latIn" type="number" step="0.000001" :placeholder="has ? String(d.lat) : 'ex. 14.744200'"></div>
              <div class="field"><label>Longitude</label><div style="display:flex;gap:8px"><input v-model="lngIn" type="number" step="0.000001" :placeholder="has ? String(d.lng) : 'ex. -17.330100'"><button v-if="can" class="btn secondary" type="button" :disabled="latIn === '' || lngIn === ''" @click="applyXY">Appliquer</button></div></div>
              <div class="field" style="grid-column:1/-1"><label>Ou collez un lien Google Maps, Waze ou des coordonnées</label>
                <div style="display:flex;gap:8px"><input v-model="paste" type="text" placeholder="ex. https://maps.google.com/?q=14.6693,-17.4370" @keyup.enter="fromText"><button class="btn secondary" type="button" @click="fromText">Utiliser</button></div></div>
              <div class="field"><label>Garde du jour dans le message</label><select v-model="d.garde" @change="doc.save"><option :value="true">Oui, si la pharmacie est de garde</option><option :value="false">Non</option></select></div>
            </div>
          </fieldset>
          <p v-if="!can" class="fHint" style="margin:0">Coordonnées modifiées par le titulaire ou un pharmacien.</p>
        </div>
      </div>

      <div class="card" data-tour="locSteps">
        <div class="cardHead"><h3><AppIcon name="list" :size="16" /> Visite guidée jusqu'à la pharmacie</h3><span class="muted" style="font-size:12.5px">{{ d.steps.length }} étape(s)</span></div>
        <div class="cardBody">
          <p class="muted" style="margin:0 0 10px;font-size:13px">Décrivez le chemin depuis un lieu connu, étape par étape, avec une photo de chaque repère. Vous pouvez aussi reprendre les étapes d'un itinéraire calculé.</p>
          <div class="locSteps">
            <div v-for="(x, i) in d.steps" :key="x.id" class="locStep">
              <span class="n">{{ i + 1 }}</span>
              <div><textarea v-model="x.t" :disabled="!can" placeholder="ex. Au rond-point, prenez la 2e sortie" @change="doc.save"></textarea>
                <div v-if="can" class="tools"><button class="btn secondary sm" :disabled="i === 0" @click="move(i, -1)">↑</button><button class="btn secondary sm" :disabled="i === d.steps.length - 1" @click="move(i, 1)">↓</button><button class="btn secondary sm" title="Supprimer l'étape" @click="d.steps.splice(i, 1); doc.save()"><AppIcon name="trash" :size="13" /></button></div></div>
              <label v-if="x.photo" :style="{ cursor: can ? 'pointer' : 'default' }"><img class="ph" :src="x.photo" alt=""><input v-if="can" type="file" accept="image/*" capture="environment" hidden @change="photo($event, i)"></label>
              <label v-else-if="can" class="phAdd"><span><AppIcon name="camera" :size="18" /><br>Photo</span><input type="file" accept="image/*" capture="environment" hidden @change="photo($event, i)"></label>
            </div>
            <div v-if="!d.steps.length" class="muted" style="font-size:13px;padding:6px 2px">Aucune étape pour l'instant.</div>
          </div>
          <button v-if="can" class="btn secondary" style="margin-top:10px" @click="addStep"><AppIcon name="plus" :size="15" />Ajouter une étape</button>
        </div>
      </div>
    </div>

    <div>
      <div class="card mb14" data-tour="locRoute">
        <div class="cardHead"><h3><AppIcon name="route" :size="16" /> Itinéraire réel jusqu'à la pharmacie</h3></div>
        <div class="cardBody">
          <div class="field"><label>Point de départ</label>
            <div style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:8px"><button class="btn secondary sm" :disabled="busy === 'from'" @click="fromGps">{{ busy === 'from' ? 'GPS…' : 'Ma position actuelle' }}</button><button class="btn secondary sm" :class="{ primary: mode === 'from' }" @click="mode = 'from'">Un point sur la carte</button></div>
            <div style="display:flex;gap:8px"><input v-model="fq" type="text" placeholder="ou une adresse : ex. Marché Sandaga, Dakar" @keyup.enter="search('fq')"><button class="btn secondary" :disabled="busy === 'fq'" @click="search('fq')">{{ busy === 'fq' ? '…' : 'Chercher' }}</button></div>
            <ul v-if="fhits.length" class="locHits"><li v-for="h in fhits" :key="h.id" @click="pickFrom(h)"><b>{{ h.name }}</b><br><small class="muted">{{ h.full }}</small></li></ul>
            <div v-if="from" class="muted" style="font-size:12.5px;margin-top:6px">Départ : <b style="color:var(--ink)">{{ from.label }}</b></div></div>
          <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
            <div class="locSeg"><button :class="{ on: rmode === 'car' }" @click="rmode = 'car'; route && calc()">En voiture</button><button :class="{ on: rmode === 'foot' }" @click="rmode = 'foot'; route && calc()">À pied</button></div>
            <button class="btn primary" :disabled="!from || !has || rbusy" @click="calc">{{ rbusy ? 'Calcul…' : 'Calculer l\'itinéraire' }}</button>
          </div>
          <div v-if="rerr" class="ofErr" style="margin:10px 0 0">{{ rerr }} <a :href="dirFrom(from)" target="_blank" rel="noopener" style="color:inherit">Ouvrir dans Google Maps</a></div>
          <template v-if="route">
            <div class="locRes"><div><small>Distance</small><b>{{ km(route.dist) }}</b></div><div><small>Durée {{ route.mode === 'foot' ? 'à pied' : 'en voiture' }}</small><b>{{ min(route.dur) }}</b></div></div>
            <ol class="locIns"><li v-for="(x, i) in route.steps" :key="i"><i>{{ i + 1 }}</i><span>{{ x.t }}</span><small>{{ x.d ? km(x.d) : '' }}</small></li></ol>
            <div class="field" style="margin:12px 0 8px"><label>Nom de l'itinéraire</label><input v-model="rname" type="text" placeholder="ex. Depuis le marché de Keur Massar"></div>
            <div style="display:flex;gap:8px;flex-wrap:wrap">
              <button v-if="can" class="btn primary" @click="saveRoute"><AppIcon name="check" :size="15" />Enregistrer l'itinéraire</button>
              <a class="btn waBtn" :href="routeWa(route, to)" target="_blank" rel="noopener" @click="sent"><AppIcon name="whatsapp" :size="15" />Envoyer cet itinéraire</a>
              <button v-if="can" class="btn secondary" @click="routeToSteps(route)">Utiliser pour la visite guidée</button>
            </div>
          </template>
          <p class="muted" style="font-size:11.5px;margin:10px 0 0">Calcul par la route avec les données OpenStreetMap (service OSRM). Les temps sont indicatifs, sans les embouteillages.</p>
        </div>
      </div>

      <div class="card mb14">
        <div class="cardHead"><h3><AppIcon name="list" :size="16" /> Itinéraires enregistrés</h3><span class="muted" style="font-size:12.5px">{{ d.routes.length }}</span></div>
        <div class="cardBody">
          <div v-if="d.routes.length" class="locSaved">
            <div v-for="(r, i) in d.routes" :key="r.id" :class="{ on: show === r.id }"><div><b>{{ r.name }}</b><br><small class="muted">{{ km(r.dist) }} · {{ min(r.dur) }} {{ r.mode === 'foot' ? 'à pied' : 'en voiture' }}</small></div>
              <div style="display:flex;gap:6px;flex-wrap:wrap"><button class="btn secondary sm" @click="toggleShow(r)">{{ show === r.id ? 'Masquer' : 'Voir' }}</button><a class="btn sm waBtn" :href="routeWa(r, to)" target="_blank" rel="noopener" @click="sent"><AppIcon name="whatsapp" :size="13" />Envoyer</a><button v-if="can" class="btn secondary sm" title="Supprimer" @click="delRoute(i)"><AppIcon name="trash" :size="13" /></button></div></div>
          </div>
          <div v-else class="muted" style="font-size:13px">Aucun itinéraire enregistré. Calculez-en un depuis un lieu connu (marché, rond-point, hôpital) et enregistrez-le : il s'ajoute au message envoyé aux clients.</div>
        </div>
      </div>

      <div class="card mb14" data-tour="locSend">
        <div class="cardHead"><h3><AppIcon name="whatsapp" :size="16" /> Envoyer par WhatsApp</h3></div>
        <div class="cardBody">
          <div class="field"><label>Numéro du client (facultatif)</label><input v-model="to" type="tel" placeholder="ex. 77 123 45 67 — vide : choisir le contact dans WhatsApp"></div>
          <div style="display:flex;gap:8px;flex-wrap:wrap">
            <a class="btn waBtn" :class="{ disabled: !has }" :href="has ? waHref(to) : null" target="_blank" rel="noopener" @click="has && sent()"><AppIcon name="whatsapp" :size="15" />Envoyer la position</a>
            <button class="btn secondary" :disabled="!has" @click="share"><AppIcon name="upload" :size="15" />Partager avec les photos</button>
            <button class="btn secondary" :disabled="!has" @click="copy"><AppIcon name="copy" :size="15" />Copier le message</button>
          </div>
          <div v-if="msg" class="muted" style="font-size:12.5px;margin-top:8px">{{ msg }}</div>
          <label style="display:block;font-weight:600;font-size:12.5px;margin:14px 0 6px">Aperçu du message</label>
          <div class="locPreview">{{ text }}</div>
        </div>
      </div>
      <div class="card" data-tour="locQr">
        <div class="cardHead"><h3><AppIcon name="qr" :size="16" /> QR code et liens</h3></div>
        <div class="cardBody">
          <div v-if="has" class="locQr"><img :src="qrDir" alt="QR itinéraire"><div style="flex:1;min-width:200px"><b>Itinéraire jusqu'à la pharmacie</b><p class="muted" style="margin:4px 0 8px;font-size:12.5px">À afficher au comptoir ou sur la vitrine : le client scanne et son téléphone le guide depuis l'endroit où il se trouve.</p>
            <div class="locLinks"><a class="btn secondary sm" :href="links.maps" target="_blank" rel="noopener">Google Maps</a><a class="btn secondary sm" :href="links.dir" target="_blank" rel="noopener">Itinéraire</a><a class="btn secondary sm" :href="links.waze" target="_blank" rel="noopener">Waze</a><a class="btn secondary sm" :href="links.osm" target="_blank" rel="noopener">OpenStreetMap</a></div></div></div>
          <div v-else class="muted" style="font-size:13px">Enregistrez d'abord la position.</div>
        </div>
      </div>
    </div>
  </div>

  <template v-if="tour.on && tour.box">
    <div class="tourMask" @click="tourEnd"></div>
    <div class="tourHole" :style="{ top: tour.box.top + 'px', left: tour.box.left + 'px', width: tour.box.width + 'px', height: tour.box.height + 'px' }"></div>
    <div class="tourTip" :style="{ top: tour.tip.top + 'px', left: tour.tip.left + 'px' }" @click.stop>
      <h4>{{ TOUR[tour.i].t }}</h4><p>{{ TOUR[tour.i].d }}</p>
      <div class="row"><div class="tourDots"><i v-for="(x, j) in TOUR" :key="j" :class="{ on: j === tour.i }"></i></div>
        <div style="display:flex;gap:6px"><button class="btn secondary sm" @click="tourEnd">Passer</button><button v-if="tour.i > 0" class="btn secondary sm" @click="tourGo(tour.i - 1)">Précédent</button><button class="btn primary sm" @click="tour.i < TOUR.length - 1 ? tourGo(tour.i + 1) : tourEnd()">{{ tour.i < TOUR.length - 1 ? 'Suivant' : 'Terminer' }}</button></div></div>
    </div>
  </template>
</template>

<script setup>
import { ref, reactive, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue';
import QRCode from 'qrcode';
import PageHead from '../components/PageHead.vue';
import AppIcon from '../components/AppIcon.vue';
import { java } from '../api.js';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { assetUrl, todayStr } from '../utils/format.js';
import { printHtml } from '../utils/print.js';
import { useOfficeDoc, readImage, escHtml as e, waNum, uid } from '../utils/officeDoc.js';
import '../assets/office.css';

const session = useSession();
const ui = useUi();
const S = computed(() => session.settings || {});
const can = computed(() => session.canWrite('position'));
const doc = useOfficeDoc('position', () => ({ lat: null, lng: null, acc: 0, at: 0, by: '', z: 17, city: '', address: '', phone: '', wa: '', email: '',
  hours: 'Lun. – sam. 8 h – 22 h · garde selon planning', landmark: '', access: '', garde: true, steps: [], routes: [] }));
const d = doc.data;
const has = computed(() => d.lat != null && d.lng != null && !isNaN(d.lat) && !isNaN(d.lng));

/* ---------- projection des cartes web (tuiles 256 px) ---------- */
const px = (lat, lng, z) => { const n = 256 * 2 ** z, r = lat * Math.PI / 180; return { x: (lng + 180) / 360 * n, y: (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n }; };
const ll = (x, y, z) => { const n = 256 * 2 ** z; return { lng: x / n * 360 - 180, lat: Math.atan(Math.sinh(Math.PI * (1 - 2 * y / n))) * 180 / Math.PI }; };
const simplify = (g, n) => { if (!g || g.length <= n) return g || []; const k = (g.length - 1) / (n - 1), out = []; for (let i = 0; i < n; i++) out.push(g[Math.round(i * k)]); return out; };

const view = reactive({ c: null });
const mapEl = ref(null);
const mode = ref('view');
const drag = ref(false);
const tileErr = ref(0);
const err = ref('');
const busy = ref('');
const q = ref(''); const hits = ref([]);
const fq = ref(''); const fhits = ref([]);
const from = ref(null);
const route = ref(null);
const rmode = ref('car');
const rbusy = ref(false);
const rerr = ref('');
const rname = ref('');
const show = ref('');
const latIn = ref(''); const lngIn = ref(''); const paste = ref('');
const to = ref('');
const msg = ref('');
const z = computed(() => d.z || 17);
const center = computed(() => view.c || (has.value ? { lat: d.lat, lng: d.lng } : from.value ? { lat: from.value.lat, lng: from.value.lng } : { lat: 14.6928, lng: -17.4467 }));
const cpx = computed(() => px(center.value.lat, center.value.lng, z.value));
const tiles = computed(() => {
  if (!has.value && !from.value) return [];
  const p = cpx.value, tx = Math.floor(p.x / 256), ty = Math.floor(p.y / 256), max = 2 ** z.value, out = [];
  for (let dx = -3; dx <= 3; dx++) for (let dy = -2; dy <= 2; dy++) {
    const x = tx + dx, y = ty + dy; if (y < 0 || y >= max) continue; const xx = ((x % max) + max) % max;
    out.push({ k: z.value + '/' + xx + '/' + y, src: 'https://tile.openstreetmap.org/' + z.value + '/' + xx + '/' + y + '.png', left: 'calc(50% + ' + Math.round(x * 256 - p.x) + 'px)', top: 'calc(50% + ' + Math.round(y * 256 - p.y) + 'px)' });
  }
  return out;
});
const at = (lat, lng) => { const qq = px(lat, lng, z.value), p = cpx.value; return { left: 'calc(50% + ' + Math.round(qq.x - p.x) + 'px)', top: 'calc(50% + ' + Math.round(qq.y - p.y) + 'px)' }; };
const pinXY = computed(() => (has.value ? at(d.lat, d.lng) : null));
const fromXY = computed(() => (from.value ? at(from.value.lat, from.value.lng) : null));
const pathOf = (geom) => { if (!geom || !geom.length) return ''; const c = cpx.value; return geom.map(([lng, lat], i) => { const qq = px(lat, lng, z.value); return (i ? 'L' : 'M') + Math.round(qq.x - c.x) + ' ' + Math.round(qq.y - c.y); }).join(''); };
const pathCur = computed(() => (route.value ? pathOf(route.value.geom) : ''));
const shown = computed(() => d.routes.find((r) => r.id === show.value) || null);
const pathSaved = computed(() => (shown.value ? pathOf(shown.value.geom) : ''));
const links = computed(() => { const p = d.lat + ',' + d.lng; return { maps: 'https://www.google.com/maps/search/?api=1&query=' + p, dir: 'https://www.google.com/maps/dir/?api=1&destination=' + p, waze: 'https://waze.com/ul?ll=' + p + '&navigate=yes', osm: 'https://www.openstreetmap.org/?mlat=' + d.lat + '&mlon=' + d.lng + '#map=18/' + d.lat + '/' + d.lng }; });
const qrDir = ref('');
watch(() => has.value && links.value.dir, async (u) => { qrDir.value = u ? await QRCode.toDataURL(u, { margin: 1, width: 360, color: { dark: '#1B475D' } }).catch(() => '') : ''; }, { immediate: true });

const addr = computed(() => d.address || S.value.Address || '');
const phone = computed(() => d.phone || S.value.Phone || '');
const name = computed(() => S.value.BusinessName || 'Pharmacie');

/* ---------- position ---------- */
function setPos(lat, lng, acc, how) {
  Object.assign(d, { lat: +(+lat).toFixed(6), lng: +(+lng).toFixed(6), acc: acc || 0, at: Date.now(), by: (session.user && session.user.name) || '', how });
  err.value = ''; tileErr.value = 0; view.c = null; latIn.value = ''; lngIn.value = '';
  doc.saveNow();
  if (route.value && from.value) calc();
}
const gpsErr = (x) => (x.code === 1 ? 'Accès à la position refusé. Autorisez la localisation pour ce site (cadenas de la barre d\'adresse), ou recherchez l\'adresse.' : 'Position introuvable (' + (x.message || 'GPS indisponible') + '). Réessayez près d\'une fenêtre, ou recherchez l\'adresse.');
function gps() {
  if (!navigator.geolocation) { err.value = 'Ce navigateur ne donne pas la position. Recherchez l\'adresse ou collez un lien Google Maps.'; return; }
  busy.value = 'gps'; err.value = '';
  navigator.geolocation.getCurrentPosition((p) => {
    busy.value = '';
    setPos(p.coords.latitude, p.coords.longitude, p.coords.accuracy, 'GPS');
    ui.toast(p.coords.accuracy > 60 ? 'Position enregistrée, précision ± ' + Math.round(p.coords.accuracy) + ' m : ajustez le point avec « Placer la pharmacie ».' : 'Position de la pharmacie enregistrée.');
  }, (x) => { busy.value = ''; err.value = gpsErr(x); }, { enableHighAccuracy: true, timeout: 20000, maximumAge: 0 });
}
function applyXY() {
  const la = parseFloat(String(latIn.value).replace(',', '.')), lo = parseFloat(String(lngIn.value).replace(',', '.'));
  if (isNaN(la) || isNaN(lo) || Math.abs(la) > 90 || Math.abs(lo) > 180) { err.value = 'Coordonnées invalides : latitude entre -90 et 90, longitude entre -180 et 180 (ex. 14.7442 et -17.3301).'; return; }
  setPos(la, lo, 0, 'Coordonnées saisies'); ui.toast('Coordonnées enregistrées.');
}
function fromText() {
  if (!can.value) return;
  let t = String(paste.value || '');
  try { t = decodeURIComponent(t); } catch (x) { /* texte brut */ }
  t = t.replace(/\s+/g, ' ');
  const pats = [/!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)/, /@(-?\d+\.\d+),(-?\d+\.\d+)/, /[?&](?:q|ll|query|destination|daddr|mlat)=(-?\d+\.\d+)(?:,\s?|&mlon=)(-?\d+\.\d+)/, /(-?\d{1,2}\.\d{3,})\s*[,; ]\s*(-?\d{1,3}\.\d{3,})/];
  for (const r of pats) { const m = r.exec(t); if (m) { const la = +m[1], lo = +m[2]; if (Math.abs(la) <= 90 && Math.abs(lo) <= 180) { setPos(la, lo, 0, 'Lien collé'); paste.value = ''; ui.toast('Position enregistrée depuis le lien.'); return; } } }
  err.value = /goo\.gl|maps\.app/.test(t) ? 'Ce lien court ne contient pas les coordonnées : ouvrez-le, puis copiez l\'adresse complète affichée dans le navigateur, ou les chiffres de la position (ex. 14.6693, -17.4370).' : 'Coordonnées introuvables dans ce texte. Exemple accepté : 14.6693, -17.4370';
}

/* ---------- carte : glisser pour déplacer, toucher pour placer ---------- */
let dragS = null;
function pDown(ev) { if (!has.value && !from.value) return; dragS = { x: ev.clientX, y: ev.clientY, p: { ...cpx.value }, moved: false }; try { ev.currentTarget.setPointerCapture(ev.pointerId); } catch (x) { /* ancien navigateur */ } }
function pMove(ev) {
  const s = dragS; if (!s) return;
  const dx = ev.clientX - s.x, dy = ev.clientY - s.y; if (!s.moved && Math.abs(dx) + Math.abs(dy) < 5) return;
  s.moved = true; drag.value = true; view.c = ll(s.p.x - dx, s.p.y - dy, z.value);
}
function pUp(ev) {
  const s = dragS; dragS = null; drag.value = false; if (!s || s.moved) return;
  const r = ev.currentTarget.getBoundingClientRect(), p = cpx.value, pt = ll(p.x + (ev.clientX - r.left - r.width / 2), p.y + (ev.clientY - r.top - r.height / 2), z.value);
  if (mode.value === 'place' && can.value) { setPos(pt.lat, pt.lng, 0, 'Placée sur la carte'); mode.value = 'view'; ui.toast('Position de la pharmacie enregistrée.'); }
  else if (mode.value === 'from') { from.value = { lat: +pt.lat.toFixed(6), lng: +pt.lng.toFixed(6), label: 'Point choisi sur la carte' }; mode.value = 'view'; fhits.value = []; if (has.value) calc(); }
}
let lastWheel = 0;
function wheel(ev) { const t = Date.now(); if (t - lastWheel < 250) return; lastWheel = t; zoom(ev.deltaY < 0 ? 1 : -1); }
function zoom(k) { const nz = Math.min(19, Math.max(3, z.value + k)); if (nz !== d.z) { d.z = nz; tileErr.value = 0; if (can.value) doc.save(); } }
function fit(r) {
  if (!r || !r.geom || !r.geom.length) return;
  const W = (mapEl.value && mapEl.value.clientWidth) || 600, H = (mapEl.value && mapEl.value.clientHeight) || 400;
  let a = { lat: 90, lng: 180 }, b = { lat: -90, lng: -180 };
  r.geom.concat(has.value ? [[d.lng, d.lat]] : []).forEach(([lng, lat]) => { a = { lat: Math.min(a.lat, lat), lng: Math.min(a.lng, lng) }; b = { lat: Math.max(b.lat, lat), lng: Math.max(b.lng, lng) }; });
  let k = 18; for (; k > 3; k--) { const p = px(a.lat, a.lng, k), qq = px(b.lat, b.lng, k); if (Math.abs(qq.x - p.x) < W - 70 && Math.abs(qq.y - p.y) < H - 90) break; }
  d.z = k; view.c = { lat: (a.lat + b.lat) / 2, lng: (a.lng + b.lng) / 2 }; tileErr.value = 0;
}

/* ---------- adresses (Nominatim, par le serveur) ---------- */
async function search(which) {
  const text = String((which === 'q' ? q : fq).value || '').trim();
  if (text.length < 3) { ui.toast('Tapez au moins 3 lettres.', true); return; }
  busy.value = which; err.value = ''; rerr.value = '';
  try {
    const list = await java.get('/geo/search', { q: text, near: has.value ? d.lat + ',' + d.lng : undefined });
    if (which === 'q') hits.value = list; else fhits.value = list;
    if (!list.length) ui.toast('Aucun lieu trouvé : précisez le quartier et la ville.', true);
  } catch (x) { if (which === 'q') err.value = x.message; else rerr.value = x.message; }
  busy.value = '';
}
function pickHit(h) {
  hits.value = []; q.value = '';
  if (!d.address) d.address = h.shortName || h.name;
  if (!d.city && h.city) d.city = h.city;
  setPos(h.lat, h.lng, 0, 'Adresse trouvée');
  ui.toast('Pharmacie placée sur « ' + h.name + ' » : vérifiez le repère sur la carte.');
}
async function reverse() {
  busy.value = 'rev';
  try {
    const r = await java.get('/geo/reverse', { lat: d.lat, lng: d.lng });
    const h = r && r.place;
    if (h) { d.address = h.shortName || h.full; if (h.city) d.city = h.city; doc.save(); ui.toast('Adresse remplie depuis la carte : vérifiez-la.'); } else ui.toast('Aucune adresse connue à cet endroit.', true);
  } catch (x) { err.value = x.message; }
  busy.value = '';
}

/* ---------- itinéraire réel (OSRM, par le serveur) ---------- */
const DIR = { left: 'à gauche', right: 'à droite', 'slight left': 'légèrement à gauche', 'slight right': 'légèrement à droite', 'sharp left': 'franchement à gauche', 'sharp right': 'franchement à droite', straight: 'tout droit', uturn: 'demi-tour' };
function stepFr(x) {
  const dir = DIR[x.modifier] || '', on = x.name ? ' sur ' + x.name : x.ref ? ' sur la ' + x.ref : '', tw = x.name ? ' vers ' + x.name : '';
  switch (x.type) {
    case 'depart': return 'Partez' + (x.name ? ' par ' + x.name : '');
    case 'arrive': return 'Vous êtes arrivé : ' + name.value + (x.modifier === 'left' ? ' sur votre gauche' : x.modifier === 'right' ? ' sur votre droite' : '');
    case 'roundabout': case 'rotary': return 'Au rond-point, prenez la ' + (x.exit ? (x.exit === 1 ? '1re' : x.exit + 'e') + ' sortie' : 'sortie') + tw;
    case 'roundabout turn': return 'Au rond-point, tournez ' + dir + tw;
    case 'exit roundabout': case 'exit rotary': return 'Sortez du rond-point' + tw;
    case 'fork': return 'À la bifurcation, gardez ' + (dir.includes('gauche') ? 'la gauche' : 'la droite') + tw;
    case 'end of road': return 'Au bout de la route, tournez ' + dir + on;
    case 'merge': return 'Rejoignez' + (x.name ? ' ' + x.name : ' la voie');
    case 'on ramp': return 'Prenez la bretelle' + tw;
    case 'off ramp': return 'Prenez la sortie' + tw;
    case 'continue': case 'new name': return x.modifier === 'uturn' ? 'Faites demi-tour' + on : 'Continuez ' + (dir && dir !== 'tout droit' ? dir : 'tout droit') + on;
    default: return x.modifier === 'uturn' ? 'Faites demi-tour' + on : x.modifier === 'straight' ? 'Continuez tout droit' + on : 'Tournez ' + (dir || '') + on;
  }
}
function fromGps() {
  if (!navigator.geolocation) { rerr.value = 'Ce navigateur ne donne pas la position.'; return; }
  busy.value = 'from'; rerr.value = '';
  navigator.geolocation.getCurrentPosition((p) => { busy.value = ''; from.value = { lat: +p.coords.latitude.toFixed(6), lng: +p.coords.longitude.toFixed(6), label: 'Ma position actuelle (± ' + Math.round(p.coords.accuracy) + ' m)' }; if (has.value) calc(); },
    (x) => { busy.value = ''; rerr.value = gpsErr(x); }, { enableHighAccuracy: true, timeout: 20000, maximumAge: 30000 });
}
function pickFrom(h) { fhits.value = []; fq.value = ''; from.value = { lat: h.lat, lng: h.lng, label: h.name }; if (!rname.value) rname.value = 'Depuis ' + h.name; if (has.value) calc(); }
async function calc() {
  if (!from.value || !has.value) return;
  rbusy.value = true; rerr.value = '';
  try {
    const r = await java.get('/geo/route', { from: from.value.lat + ',' + from.value.lng, to: d.lat + ',' + d.lng, mode: rmode.value });
    route.value = { id: uid('R'), from: { ...from.value }, mode: rmode.value, dist: r.dist, dur: r.dur, geom: simplify(r.geom, 400), steps: r.steps.map((x) => ({ t: stepFr(x), d: Math.round(x.distance || 0) })) };
    if (!rname.value) rname.value = 'Depuis ' + String(from.value.label || 'le point choisi').replace(/^Ma position actuelle.*/, 'votre position').replace(/^Point choisi sur la carte$/, 'le point choisi');
    show.value = ''; nextTick(() => fit(route.value));
  } catch (x) { rerr.value = x.message; route.value = null; }
  rbusy.value = false;
}
function saveRoute() {
  const r = route.value; if (!r) return;
  const n = String(rname.value || '').trim() || 'Itinéraire ' + (d.routes.length + 1);
  d.routes.unshift({ ...r, name: n, at: Date.now(), by: (session.user && session.user.name) || '' });
  doc.saveNow(); ui.toast('Itinéraire « ' + n + ' » enregistré.');
  show.value = d.routes[0].id; route.value = null; rname.value = '';
}
function delRoute(i) { const r = d.routes[i]; d.routes.splice(i, 1); if (show.value === r.id) show.value = ''; doc.save(); }
function toggleShow(r) { show.value = show.value === r.id ? '' : r.id; if (show.value) { route.value = null; nextTick(() => fit(r)); } }
function routeToSteps(r) {
  if (!r) return;
  const keep = r.steps.filter((x, i) => i === 0 || i === r.steps.length - 1 || x.d >= 60 || /rond-point|sortie|demi-tour/i.test(x.t)).slice(0, 12);
  d.steps = keep.map((x, i) => ({ id: uid('S') + i, t: x.t + (x.d && i < keep.length - 1 ? ' (' + km(x.d) + ')' : ''), photo: '' }));
  doc.save(); ui.toast('Visite guidée remplacée par ' + keep.length + ' étapes : ajoutez des photos des repères.');
}
const km = (m) => { m = +m || 0; return m < 950 ? Math.round(m / 10) * 10 + ' m' : (m / 1000).toFixed(m < 9950 ? 1 : 0).replace('.', ',') + ' km'; };
const min = (s) => { const m = Math.max(1, Math.round((+s || 0) / 60)); return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h ' + String(m % 60).padStart(2, '0'); };
const dirFrom = (f, md) => 'https://www.google.com/maps/dir/?api=1' + (f ? '&origin=' + f.lat + ',' + f.lng : '') + '&destination=' + d.lat + ',' + d.lng + '&travelmode=' + ((md || rmode.value) === 'foot' ? 'walking' : 'driving');
function routeText(r) {
  const steps = r.steps.slice(0, 15).map((x, i) => (i + 1) + '. ' + x.t + (x.d && i < r.steps.length - 1 ? ' (' + km(x.d) + ')' : ''));
  return ['📍 *' + name.value + '*', [addr.value, d.city].filter(Boolean).join(', '), '', '🛣️ *' + (r.name || 'Itinéraire') + '*', km(r.dist) + ' · environ ' + min(r.dur) + (r.mode === 'foot' ? ' à pied' : ' en voiture'),
    '🧭 Suivre l\'itinéraire : ' + dirFrom(r.from, r.mode), '', steps.join('\n'), r.steps.length > 15 ? '…' : '', '', phone.value && '📞 ' + phone.value].filter((x) => x !== false && x != null).join('\n').replace(/\n{3,}/g, '\n\n').trim();
}
const routeWa = (r, num) => 'https://wa.me/' + (num ? waNum(num) : '') + '?text=' + encodeURIComponent(routeText({ name: rname.value, ...r }));

/* ---------- visite guidée (étapes et photos) ---------- */
function addStep() { d.steps.push({ id: uid('S'), t: '', photo: '' }); doc.save(); nextTick(() => { const a = document.querySelectorAll('.locStep textarea'); if (a.length) a[a.length - 1].focus(); }); }
function move(i, k) { const a = d.steps, j = i + k; if (j < 0 || j >= a.length) return; [a[i], a[j]] = [a[j], a[i]]; doc.save(); }
async function photo(ev, i) {
  const f = ev.target.files && ev.target.files[0]; ev.target.value = ''; if (!f) return;
  try { d.steps[i].photo = await readImage(f, 720, 'image/jpeg', 0.7); doc.save(); ui.toast('Photo ajoutée à l\'étape ' + (i + 1) + '.'); } catch (x) { ui.error(x); }
}

/* ---------- message WhatsApp ---------- */
const garde = ref(null);
const text = computed(() => {
  if (!has.value) return 'Position de la pharmacie non enregistrée.';
  const L = links.value, g = d.garde && garde.value;
  const steps = d.steps.filter((x) => String(x.t || '').trim()).map((x, i) => (i + 1) + '. ' + String(x.t).trim());
  const rts = d.routes.slice(0, 3).map((r) => '🛣️ ' + r.name + ' : ' + km(r.dist) + ', ' + min(r.dur) + (r.mode === 'foot' ? ' à pied' : ' en voiture') + '\n' + dirFrom(r.from, r.mode));
  return ['📍 *' + name.value + '*', [addr.value, d.city].filter(Boolean).join(', '), d.landmark && '🧭 Repère : ' + d.landmark, '📌 GPS : ' + d.lat + ', ' + d.lng, '',
    '🗺️ Voir sur la carte : ' + L.maps, '🚗 Itinéraire depuis votre position : ' + L.dir, '🚙 Waze : ' + L.waze,
    rts.length ? '\n*Itinéraires depuis les lieux connus :*\n' + rts.join('\n') : '',
    steps.length ? '\n*Visite guidée pour nous trouver :*\n' + steps.join('\n') + '\n' : '', d.access && 'ℹ️ ' + d.access, d.hours && '🕒 ' + d.hours, g && '🌙 De garde aujourd\'hui' + (g.label ? ' (' + g.label + ')' : ''),
    phone.value && '📞 ' + phone.value, d.wa && '💬 WhatsApp : ' + d.wa, d.email && '✉️ ' + d.email]
    .filter((x, i, a) => x !== false && x !== null && x !== undefined && !(x === '' && (i === 0 || a[i - 1] === ''))).join('\n').replace(/\n{3,}/g, '\n\n').trim();
});
const waHref = (num) => 'https://wa.me/' + (num ? waNum(num) : '') + '?text=' + encodeURIComponent(text.value);
function sent() { msg.value = 'WhatsApp s\'ouvre avec le message : vérifiez le destinataire, puis appuyez sur Envoyer.'; }
function copy() {
  const done = () => { msg.value = 'Message copié : collez-le dans WhatsApp, un SMS ou un courriel.'; ui.toast('Message copié.'); };
  if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text.value).then(done, () => { msg.value = 'Copie bloquée par le navigateur : sélectionnez le texte de l\'aperçu.'; });
  else msg.value = 'Copie impossible ici : sélectionnez le texte de l\'aperçu.';
}
async function share() {
  const files = [];
  for (const [i, x] of d.steps.entries()) {
    if (!x.photo) continue;
    try { const b = await (await fetch(x.photo)).blob(); files.push(new File([b], 'Etape ' + (i + 1) + '.jpg', { type: 'image/jpeg' })); } catch (y) { /* photo illisible */ }
  }
  const data = { title: 'Position de ' + name.value, text: text.value };
  if (files.length && navigator.canShare && navigator.canShare({ files })) data.files = files;
  if (navigator.share) {
    try { await navigator.share(data); msg.value = data.files ? 'Partagé avec ' + files.length + ' photo(s) : choisissez WhatsApp dans la liste.' : 'Partagé.'; return; } catch (y) { if (y && y.name === 'AbortError') return; }
  }
  window.open(waHref(to.value), '_blank', 'noopener');
  msg.value = files.length ? 'Ce navigateur ne sait pas joindre les photos : le message part sans elles. Sur un téléphone, ce bouton envoie aussi les photos.' : 'WhatsApp s\'ouvre avec le message.';
}

/* ---------- plan d'accès A4 ---------- */
function printPlan() {
  const logo = S.value.LogoImageURL ? assetUrl(S.value.LogoImageURL) : '';
  const steps = d.steps.filter((x) => x.t || x.photo).map((x, i) => '<div class="st"><span class="n">' + (i + 1) + '</span><div><div>' + e(x.t) + '</div>' + (x.photo ? '<img src="' + x.photo + '">' : '') + '</div></div>').join('');
  printHtml('<!DOCTYPE html><html><head><meta charset="utf-8"><title>Plan d\'accès</title><style>@page{size:A4;margin:14mm}body{font-family:Arial,sans-serif;color:#16203A}h1{margin:0;font-size:22px}h2{font-size:16px;color:#1B475D;margin:18px 0 6px}.hd{display:flex;gap:16px;align-items:center;border-bottom:3px solid #1B475D;padding-bottom:10px}.hd img.lg{height:58px}.qr{display:flex;gap:18px;align-items:center;margin:16px 0;padding:14px;border:1px solid #ddd;border-radius:12px}.qr img{width:150px;height:150px}.st{display:flex;gap:12px;margin:10px 0;page-break-inside:avoid}.st .n{flex:none;width:26px;height:26px;border-radius:50%;background:#1B475D;color:#fff;text-align:center;line-height:26px;font-weight:bold}.st img{max-width:260px;max-height:170px;border-radius:8px;margin-top:6px;display:block}small{color:#666}</style></head><body>'
    + '<div class="hd">' + (logo ? '<img class="lg" src="' + e(logo) + '">' : '') + '<div><h1>' + e(name.value) + '</h1><div>' + e(addr.value) + (phone.value ? ' · Tél. ' + e(phone.value) : '') + '</div></div></div>'
    + '<h2>Plan d\'accès</h2><div class="qr"><img src="' + qrDir.value + '"><div><b>Scannez pour l\'itinéraire jusqu\'à la pharmacie</b><br>' + (d.landmark ? 'Repère : ' + e(d.landmark) + '<br>' : '') + (d.access ? e(d.access) + '<br>' : '') + (d.hours ? 'Horaires : ' + e(d.hours) + '<br>' : '') + '<small>' + d.lat + ', ' + d.lng + ' · ' + e(links.value.maps) + '</small></div></div>'
    + '<h2>Coordonnées</h2><div>' + [addr.value, d.city].filter(Boolean).map(e).join(', ') + '<br>' + (phone.value ? 'Tél. ' + e(phone.value) + ' · ' : '') + (d.wa ? 'WhatsApp ' + e(d.wa) + ' · ' : '') + (d.email ? e(d.email) + ' · ' : '') + 'GPS ' + d.lat + ', ' + d.lng + '</div>'
    + (d.routes.length ? '<h2>Itinéraires depuis les lieux connus</h2>' + d.routes.map((r) => '<div style="margin:6px 0"><b>' + e(r.name) + '</b> : ' + km(r.dist) + ', environ ' + min(r.dur) + (r.mode === 'foot' ? ' à pied' : ' en voiture') + '</div>').join('') : '')
    + (steps ? '<h2>Visite guidée</h2>' + steps : '') + '</body></html>');
}

/* ---------- visite guidée de l'écran ---------- */
const TOUR = [
  { s: 'locPos', t: '1. Placer la pharmacie sur la carte', d: 'À la pharmacie, touchez « prendre ma position » : le GPS donne le point exact. Sinon, choisissez « Placer la pharmacie » et touchez l\'entrée sur la carte. Glissez pour déplacer la carte, + et − pour zoomer.' },
  { s: 'locInfo', t: '2. Enregistrer vos coordonnées', d: 'Recherchez l\'adresse, ou remplissez-la depuis la carte. Téléphone, WhatsApp, e-mail, horaires et latitude/longitude sont gardés dans le logiciel et repris dans les messages.' },
  { s: 'locRoute', t: '3. Calculer un itinéraire réel', d: 'Choisissez un départ (votre position, une adresse ou un point sur la carte), en voiture ou à pied : le trajet par la route s\'affiche avec la distance, la durée et chaque virage. Enregistrez les trajets depuis les lieux connus.' },
  { s: 'locSteps', t: '4. Préparer la visite guidée', d: 'Reprenez les étapes d\'un itinéraire ou écrivez-les vous-même, avec une photo de chaque repère.' },
  { s: 'locSend', t: '5. Envoyer par WhatsApp', d: 'Le message contient la carte, le GPS, l\'itinéraire depuis la position du client, vos itinéraires enregistrés, la visite guidée et vos coordonnées.' },
  { s: 'locQr', t: '6. QR code et plan d\'accès', d: 'Affichez ce QR code au comptoir : le client scanne et son téléphone le guide. « Plan d\'accès à imprimer » prépare une feuille complète.' }];
const tour = reactive({ on: false, i: 0, box: null, tip: null });
function tourPlace() {
  const st = TOUR[tour.i]; if (!st) return;
  const el = document.querySelector('[data-tour="' + st.s + '"]'); if (!el) return;
  const r = el.getBoundingClientRect(), pad = 8, W = window.innerWidth, H = window.innerHeight, tw = Math.min(340, W - 24), th = 190;
  tour.box = { top: r.top - pad, left: r.left - pad, width: r.width + pad * 2, height: Math.min(r.height + pad * 2, H - 20) };
  let top = r.bottom + 14; if (top + th > H) top = Math.max(12, r.top - th - 14); if (top < 12 || r.height > H - th - 40) top = Math.max(12, Math.min(H - th - 12, r.top + 20));
  tour.tip = { top, left: Math.max(12, Math.min(W - tw - 12, r.left + Math.min(24, r.width / 4))) };
}
function tourGo(i) { tour.i = i; const el = document.querySelector('[data-tour="' + TOUR[i].s + '"]'); if (el) el.scrollIntoView({ block: 'center', behavior: 'smooth' }); tourPlace(); setTimeout(tourPlace, 380); }
function tourStart() { tour.on = true; nextTick(() => tourGo(0)); }
function tourEnd() { tour.on = false; tour.box = null; try { localStorage.setItem('igs.tour.position', '1'); } catch (x) { /* stockage indisponible */ } }
const onMoveTour = () => { if (tour.on) tourPlace(); };

onMounted(async () => {
  window.addEventListener('resize', onMoveTour); window.addEventListener('scroll', onMoveTour, true);
  await doc.load();
  try {
    const t = todayStr();
    const rows = await java.get('/duties', { from: t, to: t });
    const KIND = { DAY: 'garde de jour', NIGHT: 'garde de nuit', SUNDAY: 'garde du dimanche', FULL_DAY: '24 h / 24', WEEK: 'garde de la semaine' };
    const g = (Array.isArray(rows) ? rows : [])[0];
    garde.value = g ? { label: KIND[g.kind] || '' } : null;
  } catch (x) { garde.value = null; }
  if (!has.value && can.value) try { if (!localStorage.getItem('igs.tour.position')) tourStart(); } catch (x) { /* stockage indisponible */ }
});
onBeforeUnmount(() => { window.removeEventListener('resize', onMoveTour); window.removeEventListener('scroll', onMoveTour, true); });
</script>
