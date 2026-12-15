<template>
  <Teleport to="body">
    <!-- appel entrant : visible sur tous les écrans -->
    <div v-if="chat.incoming && !chat.call" class="callRing" role="alertdialog" aria-live="assertive" :aria-label="'Appel de ' + chat.incoming.call.callerName">
      <div class="crAv">{{ ini(chat.incoming.call.callerName) }}</div>
      <div class="crTx">
        <b>{{ chat.incoming.call.callerName }}</b>
        <small>{{ chat.incoming.call.video ? 'Appel vidéo' : 'Appel audio' }}{{ chat.incoming.call.group ? ' · ' + (chat.incoming.title || 'groupe') : '' }}</small>
      </div>
      <button class="crBtn no" type="button" title="Refuser" @click="chat.reject()"><AppIcon name="x" :size="20" /></button>
      <button class="crBtn yes" type="button" title="Décrocher" @click="chat.accept()"><AppIcon :name="chat.incoming.call.video ? 'eye' : 'check'" :size="20" /></button>
    </div>

    <!-- appel en cours -->
    <div v-if="chat.call" class="callBox" :class="{ min: minimized, video: chat.call.video }">
      <header class="cbHead">
        <b>{{ chat.call.title || 'Appel' }}</b>
        <small>{{ status }}</small>
        <span style="flex:1"></span>
        <button class="cbIc" type="button" :title="minimized ? 'Agrandir' : 'Réduire'" @click="minimized = !minimized"><AppIcon :name="minimized ? 'fullscreen' : 'minus'" :size="15" /></button>
      </header>
      <div v-show="!minimized" class="cbStage" :class="'n' + Math.min(4, peerList.length || 1)">
        <div v-for="p in peerList" :key="p.id" class="cbTile">
          <video v-if="chat.call.video" :ref="(el) => bind(el, p.stream)" autoplay playsinline></video>
          <audio v-else :ref="(el) => bind(el, p.stream)" autoplay></audio>
          <div v-if="!chat.call.video || !p.stream" class="cbAv">{{ ini(p.name) }}</div>
          <span class="cbName">{{ p.name || 'Participant' }} · {{ p.state }}</span>
        </div>
        <div v-if="!peerList.length" class="cbTile wait"><div class="cbAv">{{ ini(chat.call.title) }}</div><span class="cbName">Sonnerie...</span></div>
        <video v-if="chat.call.video && chat.localStream" :ref="(el) => bind(el, chat.localStream)" class="cbSelf" autoplay playsinline muted></video>
      </div>
      <footer class="cbBar">
        <button class="cbBtn" :class="{ off: chat.call.muted }" type="button" :title="chat.call.muted ? 'Réactiver le micro' : 'Couper le micro'" @click="chat.toggleMute()">{{ chat.call.muted ? '🔇' : '🎤' }}</button>
        <button v-if="chat.call.video" class="cbBtn" :class="{ off: chat.call.camOff }" type="button" :title="chat.call.camOff ? 'Réactiver la caméra' : 'Couper la caméra'" @click="chat.toggleCam()">{{ chat.call.camOff ? '🚫' : '📷' }}</button>
        <span class="cbTime">{{ elapsed }}</span>
        <button class="cbBtn hang" type="button" title="Raccrocher" @click="chat.hangup()"><AppIcon name="x" :size="18" /></button>
      </footer>
    </div>
  </Teleport>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue';
import AppIcon from '../AppIcon.vue';
import { useChat } from '../../stores/chat.js';

const chat = useChat();
const minimized = ref(false);
const now = ref(Date.now());
let t = null;
onMounted(() => { t = setInterval(() => { now.value = Date.now(); }, 1000); });
onBeforeUnmount(() => clearInterval(t));
const ini = (n) => String(n || '?').split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0].toUpperCase()).join('');
const peerList = computed(() => (chat.call ? Object.entries(chat.call.peers).map(([id, p]) => ({ id, ...p })) : []));
const status = computed(() => {
  const c = chat.call;
  if (!c) return '';
  if (c.status === 'out') return c.video ? 'Appel vidéo · sonnerie...' : 'Appel · sonnerie...';
  return (c.video ? 'Vidéo' : 'Audio') + ' · ' + (peerList.value.length + 1) + ' participant(s)';
});
const elapsed = computed(() => {
  const c = chat.call;
  if (!c || !c.startedAt) return '';
  const s = Math.max(0, Math.floor((now.value - c.startedAt) / 1000));
  return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0');
});
function bind(el, stream) {
  if (el && stream && el.srcObject !== stream) el.srcObject = stream;
}
</script>

<style scoped>
.callRing { position: fixed; z-index: 200; right: 18px; top: 18px; display: flex; align-items: center; gap: 12px; padding: 12px 14px; min-width: 300px; background: #10313f; color: #fff; border-radius: 16px; box-shadow: 0 16px 40px rgba(0,0,0,.35); animation: crPulse 1.6s infinite; }
@keyframes crPulse { 0%, 100% { box-shadow: 0 16px 40px rgba(0,0,0,.35), 0 0 0 0 rgba(142,189,157,.6); } 50% { box-shadow: 0 16px 40px rgba(0,0,0,.35), 0 0 0 10px rgba(142,189,157,0); } }
.crAv, .cbAv { width: 44px; height: 44px; border-radius: 50%; background: #8EBD9D; color: #10313f; display: grid; place-items: center; font-weight: 800; font-family: 'Sora', sans-serif; }
.crTx { flex: 1; display: grid; }
.crTx small { opacity: .8; }
.crBtn { width: 44px; height: 44px; border-radius: 50%; border: none; display: grid; place-items: center; color: #fff; cursor: pointer; }
.crBtn.no { background: #d64545; }
.crBtn.yes { background: #2f9e5b; }
.callBox { position: fixed; z-index: 190; right: 18px; bottom: 18px; width: min(560px, calc(100vw - 36px)); background: #0e2530; color: #fff; border-radius: 16px; box-shadow: 0 18px 50px rgba(0,0,0,.4); overflow: hidden; display: grid; }
.callBox:not(.video) { width: min(360px, calc(100vw - 36px)); }
.callBox.min { width: 300px; }
.cbHead { display: flex; align-items: center; gap: 8px; padding: 9px 12px; background: rgba(255,255,255,.06); }
.cbHead small { opacity: .75; font-size: 12px; }
.cbIc { border: none; background: none; color: #fff; cursor: pointer; padding: 4px; border-radius: 6px; }
.cbStage { position: relative; display: grid; gap: 6px; padding: 8px; min-height: 120px; }
.callBox.video .cbStage { min-height: 280px; }
.cbStage.n2 { grid-template-columns: 1fr 1fr; }
.cbStage.n3, .cbStage.n4 { grid-template-columns: 1fr 1fr; }
.cbTile { position: relative; background: #133744; border-radius: 12px; overflow: hidden; display: grid; place-items: center; min-height: 110px; }
.cbTile video { width: 100%; height: 100%; object-fit: cover; }
.cbTile .cbAv { position: absolute; }
.cbName { position: absolute; left: 8px; bottom: 6px; font-size: 11.5px; background: rgba(0,0,0,.45); padding: 2px 7px; border-radius: 8px; }
.cbSelf { position: absolute; right: 14px; bottom: 14px; width: 120px; height: 90px; object-fit: cover; border-radius: 10px; border: 2px solid rgba(255,255,255,.6); background: #000; transform: scaleX(-1); }
.cbBar { display: flex; align-items: center; gap: 8px; padding: 9px 12px; background: rgba(255,255,255,.06); }
.cbBtn { width: 40px; height: 40px; border-radius: 50%; border: none; background: rgba(255,255,255,.14); color: #fff; font-size: 17px; cursor: pointer; display: grid; place-items: center; }
.cbBtn.off { background: #f0b429; }
.cbBtn.hang { background: #d64545; margin-left: auto; }
.cbTime { font-variant-numeric: tabular-nums; opacity: .85; font-size: 13px; }
/* téléphone : appel entrant en haut sur toute la largeur, fenêtre d'appel au-dessus des onglets du bas */
@media (max-width: 600px) {
  .callRing { left: 8px; right: 8px; top: 8px; min-width: 0; }
  .callBox, .callBox:not(.video), .callBox.min { left: 8px; right: 8px; width: auto; bottom: calc(72px + env(safe-area-inset-bottom)); }
  .callBox.video .cbStage { min-height: 200px; }
  .cbSelf { width: 84px; height: 64px; }
}
</style>
