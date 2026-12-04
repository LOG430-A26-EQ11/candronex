import http from 'k6/http';
import exec from 'k6/execution';
import { Counter, Rate, Trend } from 'k6/metrics';
import { configuration, indexGlobal, operation, flottePour, dronePour, cleOrdre, verifierPool, verifierReutilisation, consultationPour, cheminConsultation, verifierEnvironnement, boundaryIteration } from './plan.mjs';

const c = configuration(__ENV);
verifierEnvironnement(__ENV);
const pool = verifierPool(JSON.parse(open(__ENV.POOL_FILE)), c);
verifierReutilisation(c, __ENV.REUSE_EVIDENCE_FILE ? JSON.parse(open(__ENV.REUSE_EVIDENCE_FILE)) : null);
const base = __ENV.BASE_URL, relais = __ENV.TOKEN_RELAY_URL;
if (!base || !__ENV.CLIENT_ID || !__ENV.SUMMARY_FILE ||
    !/^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(relais||'') || !__ENV.TOKEN_RELAY_KEY)
    throw new Error('BASE_URL, CLIENT_ID, SUMMARY_FILE et relais OAuth loopback avec clé obligatoires');
if (__ENV.CLIENT_ID !== 'inspectra-demo')
    throw new Error('Campagne validée : client inspectra-demo uniquement');
const operations = new Counter('b2b_operations');
const boundary = new Counter('boundary_iterations_skipped');
const erreurs = new Rate('b2b_erreurs');
const latence = new Trend('b2b_latence_ms', true);
const ordres = new Counter('ordres_acceptes');
const elements = new Counter('elements_demandes_acceptes');
const authErreurs = new Counter('auth_erreurs');
const authAppels = new Counter('auth_relais_appels');
export const options = {
    scenarios: {
        montee: { executor:'ramping-arrival-rate', startRate:0, timeUnit:'1s',
            stages:[{target:c.debit,duration:c.montee+'s'}], preAllocatedVUs:c.pre,maxVUs:c.max,gracefulStop:c.timeout+'s' },
        palier: { executor:'constant-arrival-rate', rate:c.debit,timeUnit:'1s',
            startTime:c.montee+'s',duration:c.palier+'s',preAllocatedVUs:c.pre,maxVUs:c.max,
            gracefulStop:c.timeout+'s' },
    },
    thresholds: { dropped_iterations:['count==0'], b2b_erreurs:['rate<0.01'],
        boundary_iterations_skipped:['count<=1'],
        auth_erreurs:['count==0'],
        'b2b_erreurs{scenario:palier}':['rate<0.01'],
        'b2b_operations{scenario:palier}':['count=='+(c.debit*c.palier)],
        'ordres_acceptes{scenario:palier}':['count>=0'],
        'elements_demandes_acceptes{scenario:palier}':['count>=0'],
        'b2b_latence_ms{scenario:palier,operation:commande}':['p(95)>=0'],
        'b2b_latence_ms{scenario:palier,consultation:drone}':['p(95)>=0'],
        'b2b_latence_ms{scenario:palier,consultation:suivi}':['p(95)>=0'] },
    setupTimeout: __ENV.SETUP_TIMEOUT || '10m',
};
let jeton = null;
function headers(extra = {}, initial = null) {
    if (!jeton && initial) jeton = initial;
    if (!jeton || Date.now() >= jeton.refresh_at) {
        authAppels.add(1);
        const r = http.get(relais+'/token',
            {headers:{'X-Relay-Key':__ENV.TOKEN_RELAY_KEY},tags:{name:'OAuth relais local',nature:'auth'},
                timeout:c.timeout+'s',redirects:0});
        if (r.status !== 200) { authErreurs.add(1); throw new Error('Authentification refusée'); }
        jeton = r.json();
        if (!jeton.access_token || !(jeton.refresh_at > Date.now())) {
            authErreurs.add(1); throw new Error('Jeton invalide');
        }
        authErreurs.add(0);
    }
    return {Authorization:'Bearer '+jeton.access_token,'Content-Type':'application/json',...extra};
}
const drone = '/api/drone-service/v1/drone';
const commande = '/api/commande-service/v1/commande';
const flotte = '/api/drone-service/v1/flotte';
export function setup() {
    headers();
    // Vérification en lecture seule de la composition fiable, hors mesure.
    for (const f of pool.flottes) {
        const r = http.get(base+flotte+'/'+f.id,{headers:headers(),tags:{name:'preflight flotte',nature:'setup'}});
        if (r.status !== 200 || JSON.stringify([...r.json('drones')].sort()) !== JSON.stringify([...f.drones].sort()))
            throw new Error('Composition réelle non conforme au pool');
    }
    for (const q of pool.consultations) {
        const r = http.get(base+cheminConsultation(q),
            {headers:headers(),tags:{name:'preflight consultation',nature:'setup'}});
        if (r.status !== 200) throw new Error('Consultation de référence inaccessible');
    }
    headers(); // jeton commun encore valide au démarrage
    return jeton;
}
export default function (initial) {
    if (boundaryIteration(exec.scenario.name,exec.scenario.iterationInTest,c)) {
        boundary.add(1);return;
    }
    const i = indexGlobal(exec.scenario.name, exec.scenario.iterationInTest, c);
    const op = operation(i), tags = {operation:op.type,nature:'b2b',name:op.type};
    const params = {headers:headers(op.type==='commande'?{'Idempotency-Key':cleOrdre(c.run,i)}:{},initial),
        tags,timeout:c.timeout+'s',redirects:0};
    let r, attendu;
    if (op.type === 'commande') {
        const f = flottePour(pool.flottes,op.ordinal,c.politique);
        r = http.post(base+commande+'/flotte',JSON.stringify({flotteId:f.id,
            typesService:['C2','IMAGERIE'],submittedAt:new Date().toISOString()}),params);
        attendu = c.variante==='A'?201:202;
    } else if (op.type === 'enregistrement') {
        r = http.post(base+drone,JSON.stringify(dronePour(c.run,i)),params);
        attendu = 201;
    } else {
        const q = consultationPour(pool.consultations,op.ordinal);
        tags.consultation=q.type;
        tags.name='consultation '+q.type;
        r = http.get(base+cheminConsultation(q),params);
        attendu = 200;
    }
    const ok = r.status === attendu;
    operations.add(1,tags); erreurs.add(!ok,tags); latence.add(r.timings.duration,tags);
    if (op.type==='commande' && ok) { ordres.add(1,tags); elements.add(20,tags); }
}
export function handleSummary(data) {
    return {[__ENV.SUMMARY_FILE]:JSON.stringify({configuration:c,metrics:data.metrics},null,2)};
}
