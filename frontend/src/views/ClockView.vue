<template>
  <!-- Borne de pointage : poste ou tablette de la pharmacie, ouvert par un responsable. Chaque salarié touche son nom et tape son code. -->
  <div class="borne">
    <header class="bHead">
      <img src="/logo-tuile.png" alt="">
      <div><b>{{ session.settings.BusinessName || 'IGS Pharma' }}</b><small>Pointage</small></div>
      <span class="spacer"></span>
      <div class="bClock"><b>{{ now }}</b><small>{{ longDate }}</small></div>
      <button class="btn ghost sm" @click="router.back()"><AppIcon name="x" :size="15" />Quitter</button>
    </header>

    <div v-if="done" class="doneBox" :class="done.kind">
      <div class="doneIc"><AppIcon :name="done.kind === 'in' ? 'check' : 'out'" :size="46" /></div>
      <h2>{{ done.kind === 'in' ? 'Bonjour' : 'Au revoir' }}, {{ done.name }} !</h2>
      <p>{{ done.kind === 'in' ? 'Arrivée' : 'Départ' }} enregistré(e) à <b>{{ done.at.slice(11, 16) }}</b><template v-if="done.kind === 'out'"> · {{ fmtH(done.day.minutes) }} aujourd'hui</template><template v-if="done.kind === 'in' && done.day.late"> · retard {{ done.day.late }} min</template></p>
    </div>

    <div v-else-if="!owner && !sel" class="pad">
      <h2>Pointer avec mon code</h2>
      <p class="bHint">Le même geste note l'arrivée, puis le départ.</p>
      <div class="dots"><span v-for="i in 6" :key="i" :class="{ on: pin.length >= i }"></span></div>
      <div v-if="err" class="pErr">{{ err }}</div>
      <div class="keys"><button v-for="k in ['1', '2', '3', '4', '5', '6', '7', '8', '9', 'C', '0', 'OK']" :key="k" :class="{ ok: k === 'OK', c: k === 'C' }" @click="key(k)">{{ k === 'C' ? '⌫' : k }}</button></div>
    </div>
    <template v-else-if="!sel">
      <p class="bHint">Touchez un nom puis tapez le code. Pas de code : voir le responsable.</p>
      <div class="people">
        <button v-for="e in rows" :key="e.EmployeeID" class="person" :class="e.State" :disabled="!e.HasPin" @click="pick(e)">
          <span class="av">{{ initials(e.Name) }}</span>
          <b>{{ e.Name }}</b><small>{{ e.Position || ' ' }}</small>
          <span class="st">{{ !e.HasPin ? 'code à définir' : e.State === 'in' ? 'présent depuis ' + e.Since : e.State === 'out' ? 'parti à ' + e.Since : 'non pointé' }}</span>
        </button>
        <div v-if="!rows.length" class="empty">Aucun salarié actif avec un code de pointage. Définissez les codes dans RH → Salariés.</div>
      </div>
    </template>

    <div v-else class="pad">
      <h2>{{ sel.Name }}</h2>
      <p class="bHint">{{ sel.State === 'in' ? 'Départ' : 'Arrivée' }} · tapez votre code</p>
      <div class="dots"><span v-for="i in 6" :key="i" :class="{ on: pin.length >= i }"></span></div>
      <div v-if="err" class="pErr">{{ err }}</div>
      <div class="keys">
        <button v-for="k in ['1', '2', '3', '4', '5', '6', '7', '8', '9', 'C', '0', 'OK']" :key="k" :class="{ ok: k === 'OK', c: k === 'C' }" @click="key(k)">{{ k === 'C' ? '⌫' : k }}</button>
      </div>
      <button class="btn ghost" @click="sel = null; pin = ''; err = ''">Retour</button>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue';
import { useRouter } from 'vue-router';
import AppIcon from '../components/AppIcon.vue';
import { useSession } from '../stores/session.js';
import { useUi } from '../stores/ui.js';
import { api } from '../api.js';
import { num } from '../utils/format.js';

const router = useRouter();
const session = useSession();
const ui = useUi();
const rows = ref([]), sel = ref(null), pin = ref(''), err = ref(''), done = ref(null);
const owner = session.has('hr') || session.has('hrstaff');
const now = ref(''), longDate = ref('');
const fmtH = (min) => `${Math.floor(num(min) / 60)} h ${String(Math.round(num(min) % 60)).padStart(2, '0')}`;
const initials = (n) => String(n || '?').split(/\s+/).map((x) => x[0]).slice(0, 2).join('').toUpperCase();
let t1 = null, t2 = null, t3 = null;
function tick() { const t = new Date(); now.value = t.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' }); longDate.value = t.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' }); }
async function load() { if (!owner) return; try { rows.value = (await api.get('/clock/employees')).rows; } catch (e) { ui.error(e); } }
onMounted(() => { tick(); t1 = setInterval(tick, 1000); load(); t2 = setInterval(() => { if (!sel.value && !done.value) load(); }, 60000); window.addEventListener('keydown', onKey); });
onBeforeUnmount(() => { clearInterval(t1); clearInterval(t2); clearTimeout(t3); window.removeEventListener('keydown', onKey); });
function pick(e) { sel.value = e; pin.value = ''; err.value = ''; clearTimeout(t3); t3 = setTimeout(() => { sel.value = null; pin.value = ''; }, 30000); }
function onKey(ev) { if (!sel.value && owner) return; if (/^\d$/.test(ev.key)) key(ev.key); else if (ev.key === 'Backspace') key('C'); else if (ev.key === 'Enter') key('OK'); }
async function key(k) {
  err.value = '';
  if (k === 'C') { pin.value = pin.value.slice(0, -1); return; }
  if (k !== 'OK') { if (pin.value.length < 6) pin.value += k; if (pin.value.length < 6) return; }
  if (pin.value.length < 4) { err.value = 'Code de 4 à 6 chiffres.'; return; }
  try {
    const r = await api.post('/clock/punch', { employeeId: sel.value ? sel.value.EmployeeID : '', pin: pin.value });
    done.value = r; sel.value = null; pin.value = '';
    clearTimeout(t3); t3 = setTimeout(() => { done.value = null; load(); }, 3500);
  } catch (e) { err.value = e.message; pin.value = ''; }
}
</script>

<style scoped>
.borne { position: fixed; inset: 0; z-index: 60; overflow-y: auto; padding: 18px 22px 30px; color: var(--ink);
  background: radial-gradient(70% 50% at 100% 0%, rgba(250, 213, 100, .16), transparent 70%), radial-gradient(60% 50% at 0% 100%, rgba(142, 189, 157, .2), transparent 70%), var(--page); }
.bHead { display: flex; align-items: center; gap: 12px; margin-bottom: 18px; }
.bHead img { width: 48px; height: 48px; border-radius: 14px; }
.bHead b { display: block; font-family: 'Sora', sans-serif; font-size: 18px; }
.bHead small { color: var(--muted); }
.bClock { text-align: right; } .bClock b { font-family: 'Sora', sans-serif; font-size: 30px; color: var(--brand); } .bClock small { display: block; text-transform: capitalize; }
.bHint { text-align: center; color: var(--muted); font-size: 15px; margin: 6px 0 18px; }
.people { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 14px; max-width: 1100px; margin: 0 auto; }
.person { display: grid; justify-items: center; gap: 4px; padding: 20px 12px 14px; border-radius: 18px; border: 1.5px solid var(--line2); background: var(--card); cursor: pointer; box-shadow: var(--shadow-sm); transition: transform .15s, box-shadow .2s; }
.person:hover:not(:disabled) { transform: translateY(-3px); box-shadow: 0 12px 26px rgba(27, 71, 93, .16); }
.person:disabled { opacity: .5; cursor: not-allowed; }
.person .av { width: 64px; height: 64px; border-radius: 50%; display: grid; place-items: center; font-size: 22px; font-weight: 800; color: #1B475D; background: linear-gradient(135deg, #8EBD9D, #FAD564); margin-bottom: 6px; }
.person b { font-size: 15px; } .person small { color: var(--muted); }
.person .st { margin-top: 6px; font-size: 11.5px; font-weight: 700; border-radius: 99px; padding: 3px 10px; background: var(--softer); color: var(--muted); }
.person.in { border-color: #3E8A86; } .person.in .st { background: var(--ok-bg); color: var(--ok-ink); }
.pad { max-width: 360px; margin: 10px auto; text-align: center; }
.pad h2 { font-family: 'Sora', sans-serif; margin: 0; }
.dots { display: flex; justify-content: center; gap: 12px; margin: 14px 0; }
.dots span { width: 16px; height: 16px; border-radius: 50%; border: 2px solid var(--brand); }
.dots span.on { background: var(--brand); }
.pErr { color: var(--danger); font-weight: 700; margin-bottom: 8px; animation: shake .4s; }
@keyframes shake { 20%, 60% { transform: translateX(-6px); } 40%, 80% { transform: translateX(6px); } }
.keys { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px; margin-bottom: 14px; }
.keys button { height: 72px; border-radius: 18px; border: 1.5px solid var(--line2); background: var(--card); font-size: 26px; font-weight: 800; color: var(--ink); cursor: pointer; }
.keys button:active { transform: scale(.96); background: var(--soft); }
.keys button.ok { background: var(--brand); color: #fff; border-color: var(--brand); font-size: 20px; }
.keys button.c { font-size: 22px; }
.doneBox { max-width: 520px; margin: 50px auto; text-align: center; padding: 34px 20px; border-radius: 24px; background: var(--card); box-shadow: 0 20px 40px rgba(27, 71, 93, .15); animation: pop .4s ease; }
.doneIc { width: 96px; height: 96px; border-radius: 50%; margin: 0 auto 14px; display: grid; place-items: center; color: #fff; background: linear-gradient(135deg, #1B475D, #3E8A86); }
.doneBox.out .doneIc { background: linear-gradient(135deg, #B45309, #D97706); }
.doneBox h2 { font-family: 'Sora', sans-serif; margin: 0 0 6px; }
@keyframes pop { from { transform: scale(.9); opacity: 0; } to { transform: none; opacity: 1; } }
</style>
