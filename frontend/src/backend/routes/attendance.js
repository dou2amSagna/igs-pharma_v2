// Pointage : présences du jour (titulaire). En v2, chaque employé pointe depuis son téléphone en scannant le QR
// tournant affiché sur la caisse principale, avec contrôle de la position (et non par code PIN sur le poste).
import { route } from '../registry.js';
import { java } from '../http.js';
import { dt } from '../mappers.js';

route('GET', '/clock/employees', async () => {
  const rows = await java.get('/attendance/presence');
  return {
    rows: rows.map((p) => ({
      EmployeeID: p.userId, Name: p.userName, Position: '', HasPin: 'NO', State: p.present ? 'IN' : 'OUT', Since: dt(p.lastEvent || p.firstIn),
      FirstIn: dt(p.firstIn), WorkedMinutes: p.workedMinutes, Anomalies: p.anomalies
    }))
  };
});

route('POST', '/clock/punch', async () => {
  throw new Error('Sur IGS Pharma v2, le pointage se fait depuis le téléphone de l\'employé : il scanne le QR code affiché sur la caisse principale (position contrôlée).');
});
