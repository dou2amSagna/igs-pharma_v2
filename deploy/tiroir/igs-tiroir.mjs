#!/usr/bin/env node
// igs-tiroir : agent local qui ouvre le tiroir-caisse branché sur l'imprimante de tickets (prise RJ11/RJ12 « DK »).
// IGS Pharma (bouton « Tiroir », mode « Agent local ») appelle POST http://127.0.0.1:17777/open?pin=2|5 ; l'agent
// envoie la commande ESC/POS d'impulsion (ESC p m t1 t2) à l'imprimante. Il n'écoute que sur 127.0.0.1 : rien
// n'est joignable depuis le réseau.
//
// Utilisation (Node 18 ou plus) :
//   node igs-tiroir.mjs --printer "\\localhost\TICKET"   imprimante Windows partagée sous le nom TICKET
//   node igs-tiroir.mjs --com COM3                        imprimante (ou tiroir) sur un port série / USB-série
//   node igs-tiroir.mjs --device /dev/usb/lp0             Linux
// Options : --port 17777 (port d'écoute), --origin https://app.igs-pharma.tech (adresse autorisée, sinon toutes).
// Démarrage automatique sous Windows : raccourci vers « node igs-tiroir.mjs --printer ... » dans shell:startup.
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFile } from 'node:child_process';

const args = Object.fromEntries(process.argv.slice(2).reduce((acc, a, i, all) => {
  if (a.startsWith('--')) acc.push([a.slice(2), all[i + 1] && !all[i + 1].startsWith('--') ? all[i + 1] : 'true']);
  return acc;
}, []));
const PORT = Number(args.port || 17777);
const ORIGIN = args.origin || '*';
const target = args.printer ? { kind: 'printer', name: args.printer } : args.com ? { kind: 'com', name: args.com }
  : args.device ? { kind: 'device', name: args.device } : null;
if (!target) {
  console.error('Précisez la sortie : --printer "\\\\localhost\\TICKET", --com COM3 ou --device /dev/usb/lp0');
  process.exit(1);
}

/** Impulsion d'ouverture : broche 2 (m = 0) ou 5 (m = 1), 50 ms puis 500 ms. */
const pulse = (pin) => Buffer.from([0x1b, 0x70, pin === 5 ? 1 : 0, 25, 250]);

function send(buf) {
  return new Promise((resolve, reject) => {
    if (target.kind === 'printer') {
      // impression « brute » vers l'imprimante partagée : copy /b fichier \\poste\partage
      const f = path.join(os.tmpdir(), 'igs-tiroir-' + process.pid + '.bin');
      fs.writeFileSync(f, buf);
      execFile('cmd.exe', ['/c', 'copy', '/b', f, target.name], { windowsHide: true }, (err, out, errOut) => {
        fs.rmSync(f, { force: true });
        if (err) reject(new Error((errOut || out || err.message).toString().trim()));
        else resolve();
      });
      return;
    }
    const dev = target.kind === 'com' && process.platform === 'win32' ? '\\\\.\\' + target.name : target.name;
    fs.writeFile(dev, buf, (err) => (err ? reject(err) : resolve()));
  });
}

const server = http.createServer(async (req, res) => {
  res.setHeader('Access-Control-Allow-Origin', ORIGIN);
  res.setHeader('Access-Control-Allow-Methods', 'POST, GET, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type');
  // page HTTPS publique qui appelle 127.0.0.1 : Chrome demande cette autorisation (Private Network Access)
  res.setHeader('Access-Control-Allow-Private-Network', 'true');
  const url = new URL(req.url, 'http://127.0.0.1');
  if (req.method === 'OPTIONS') { res.writeHead(204); res.end(); return; }
  if (req.method === 'GET' && url.pathname === '/') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true, agent: 'igs-tiroir', target: target.kind }));
    return;
  }
  if (req.method === 'POST' && url.pathname === '/open') {
    const pin = Number(url.searchParams.get('pin')) === 5 ? 5 : 2;
    try {
      await send(pulse(pin));
      console.log(new Date().toLocaleString('fr-FR'), 'tiroir ouvert (broche ' + pin + ')');
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: true }));
    } catch (e) {
      console.error(new Date().toLocaleString('fr-FR'), 'échec :', e.message);
      res.writeHead(500, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ ok: false, error: e.message }));
    }
    return;
  }
  res.writeHead(404); res.end();
});
server.listen(PORT, '127.0.0.1', () => console.log('igs-tiroir prêt sur http://127.0.0.1:' + PORT + ' → ' + target.kind + ' ' + target.name));
