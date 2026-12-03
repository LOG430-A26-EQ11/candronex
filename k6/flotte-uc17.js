// UC-17 : UN ordre de flotte (C2 + Imagerie par drone), passé par la passerelle puis suivi jusqu'à sa fin.
// Même script pour la version A (REST, 201) et la version B (chorégraphie, 202). Lancé par banc-uc17.py.
// Les IMSI sont fixes (taille + répétition) : avec MOCK_GRAINE, A et B reçoivent les mêmes latences et pannes.
import http from 'k6/http';
import { sleep } from 'k6';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

const PASSERELLE = __ENV.BASE_URL || 'http://api-gateway:8080';
const KEYCLOAK = __ENV.KEYCLOAK_URL || 'http://keycloak:8080';
const TAILLE = Number(__ENV.TAILLE || 10);            // drones dans la flotte
const REPETITION = Number(__ENV.REPETITION || 1);
const ATTENTE_MAX_S = Number(__ENV.ATTENTE_MAX_S || 180);
const INTERVALLE_S = 0.5;                             // période de consultation du suivi (UC-19)
const FLOTTE = '/api/drone-service/v1/flotte';
const ELEMENTS = TAILLE * 2;

export const options = { vus: 1, iterations: 1, setupTimeout: '5m' };

function entetes(jeton, extra = {}) {
    return { headers: Object.assign({ Authorization: `Bearer ${jeton}`, 'Content-Type': 'application/json' }, extra) };
}

function exiger(r, statut, quoi) {
    if (r.status !== statut) throw new Error(`${quoi} : ${r.status} ${r.body}`);
    return r;
}

const hex = (n) => Array.from({ length: n }, () => Math.floor(Math.random() * 16).toString(16)).join('');

// Préparation, hors mesure : drones, puis flotte remplie drone par drone (une requête courte à la fois).
export function setup() {
    const r = exiger(http.post(`${KEYCLOAK}/realms/candronex/protocol/openid-connect/token`, {
        grant_type: 'client_credentials', client_id: 'inspectra-demo', client_secret: __ENV.INSPECTRA_DEMO_SECRET,
    }), 200, 'jeton');
    const jeton = r.json('access_token');
    const flotteId = exiger(http.post(`${PASSERELLE}${FLOTTE}`, JSON.stringify({ nom: `UC17-${TAILLE}-${REPETITION}` }),
        entetes(jeton)), 201, 'flotte').json('id');
    for (let i = 0; i < TAILLE; i++) {
        const cle = String(TAILLE).padStart(3, '0') + String(REPETITION).padStart(2, '0') + String(i).padStart(5, '0');
        const droneId = `UC17-${TAILLE}-${REPETITION}-${i}`;
        exiger(http.post(`${PASSERELLE}/api/drone-service/v1/drone`, JSON.stringify({
            droneId, imsi: `20893${cle}`, iccid: `89${cle}0000000`, typeSim: 'ESIM',
        }), entetes(jeton)), 201, 'drone');
        exiger(http.put(`${PASSERELLE}${FLOTTE}/${flotteId}/drones/${droneId}`, null, entetes(jeton)), 204, 'ajout');
    }
    return { jeton, flotteId };
}

export default function ({ jeton, flotteId }) {
    const traceId = hex(32);
    const param = Object.assign(entetes(jeton, {
        'Idempotency-Key': uuidv4(), traceparent: `00-${traceId}-${hex(16)}-01`,
    }), { timeout: '120s' });

    const submittedAt = Date.now();
    const corps = JSON.stringify({
        flotteId, typesService: ['C2', 'IMAGERIE'], submittedAt: new Date(submittedAt).toISOString(),
    });
    let r = http.post(`${PASSERELLE}/api/commande-service/v1/commande/flotte`, corps, param);
    const premiere = { statut: r.status, dureeMs: r.timings.duration };
    // La première réponse est LE résultat mesuré. Si elle est perdue (délai de la passerelle), on renvoie la même
    // clé d'idempotence, comme un vrai client, seulement pour retrouver l'identifiant de l'ordre.
    let renvois = 0;
    while (![200, 201, 202].includes(r.status) && renvois < 30) {
        sleep(1);
        renvois++;
        r = http.post(`${PASSERELLE}/api/commande-service/v1/commande/flotte`, corps, param);
    }
    if (![200, 201, 202].includes(r.status)) throw new Error(`ordre refusé : ${r.status} ${r.body}`);
    const ordreId = r.json('commandeId') || r.json('ordreId');

    const suivi = [];
    let termine = false;
    while (!termine && Date.now() - submittedAt < ATTENTE_MAX_S * 1000) {
        const s = http.get(`${PASSERELLE}${FLOTTE}/${flotteId}/ordres/${ordreId}/suivi`, entetes(jeton));
        const compteurs = s.status === 200 ? s.json('compteursConfiguration') : null;
        suivi.push({ ms: Date.now() - submittedAt, statut: s.status, dureeMs: s.timings.duration, compteurs });
        if (compteurs) {
            const total = Object.values(compteurs).reduce((a, b) => a + b, 0);
            termine = total === ELEMENTS && !compteurs.PENDING && !compteurs.CONFIGURING;
        }
        if (!termine) sleep(INTERVALLE_S);
    }
    console.log('RESULTAT ' + JSON.stringify({
        taille: TAILLE, repetition: REPETITION, flotteId, ordreId, traceId, submittedAt, premiere, renvois, termine, suivi,
    }));
}
