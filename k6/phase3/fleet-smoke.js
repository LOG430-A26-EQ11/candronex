// UC-17/19 — sonde isolée préparatoire, sans modification du métier.
// Exécution explicite sur un environnement de test. Ne constitue pas le benchmark officiel.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';

const GW = __ENV.BASE_URL || 'http://api-gateway:8080';
const KC = __ENV.KEYCLOAK_URL || 'http://keycloak:8080';
const CLIENT = __ENV.CLIENT_ID || 'inspectra-demo';
const SECRET = __ENV.CLIENT_SECRET || __ENV.INSPECTRA_DEMO_SECRET;
const RUN = __ENV.RUN_ID || '';
const N = Number(__ENV.FLEET_SIZE || 10);
const VARIANT = __ENV.VARIANT || '';
const TIMEOUT = Number(__ENV.POLL_TIMEOUT_S || 120);
const POLL = Number(__ENV.POLL_INTERVAL_S || 1);
const DRONES = '/api/drone-service/v1/drone';
const FLEETS = '/api/drone-service/v1/flotte';
const ORDERS = '/api/commande-service/v1/commande';
const TERMINAL = ['COMPLETEE','PARTIELLE','ECHOUEE','ANNULEE','COMPLETED','PARTIALLY_COMPLETED','FAILED','CANCELLED'];
const CONFIGURED = ['ACTIF','CONFIGURED'];

export const options = {
  scenarios: { isolated: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: `${TIMEOUT+180}s` } },
  setupTimeout: '5m',
  thresholds: { checks: ['rate==1'], dropped_iterations: ['count==0'] },
};
function ensure(condition, message) {
  if (!check(condition, { [message]: x => x === true })) fail(message);
}
function parse(r) { try { return r.json(); } catch (_) { fail(`Réponse JSON invalide (${r.status})`); } }
function token() {
  const r = http.post(`${KC}/realms/candronex/protocol/openid-connect/token`,
    {grant_type:'client_credentials',client_id:CLIENT,client_secret:SECRET}, {tags:{name:'auth_setup'}});
  ensure(r.status === 200, 'jeton HTTP 200');
  const t = parse(r).access_token;
  ensure(typeof t === 'string' && t.length > 0, 'jeton disponible');
  return t;
}
function params(t,name,extra={}) { return {headers:{Authorization:`Bearer ${t}`,'Content-Type':'application/json',...extra},tags:{name}}; }
function post(path,body,t,name,extra={}) { return http.post(GW+path,JSON.stringify(body),params(t,name,extra)); }
function get(path,t,name) { return http.get(GW+path,params(t,name)); }
function emit(kind,payload) { console.log('P3_RECORD '+JSON.stringify({kind,run:RUN,variant:VARIANT,fleetSize:N,...payload})); }

export function setup() {
  ensure(__ENV.TEST_ENV === 'true', 'TEST_ENV=true obligatoire');
  ensure(/^[0-9]{6}$/.test(RUN), 'RUN_ID : six chiffres uniques sur la base de test');
  ensure([10,50,100].includes(N), 'FLEET_SIZE : 10, 50 ou 100');
  ensure(['A','B'].includes(VARIANT), 'VARIANT : A ou B');
  ensure(Boolean(SECRET), 'secret client fourni');
  ensure(Number.isFinite(TIMEOUT)&&TIMEOUT>0&&TIMEOUT<=180&&Number.isFinite(POLL)&&POLL>0, 'paramètres de suivi valides');
  const t = token();
  const f = post(FLEETS,{nom:`P3-${RUN}-${N}`},t,'setup_flotte');
  ensure(f.status===201,'création flotte HTTP 201');
  const fleetId = parse(f).id;
  ensure(Boolean(fleetId),'identifiant flotte disponible');
  const roster=[];
  for(let i=1;i<=N;i++) {
    const suffix=RUN+String(i).padStart(6,'0');
    const droneId=`P3-${RUN}-${i}`;
    const r=post(DRONES,{droneId,imsi:`999${suffix}`,iccid:`89${suffix}00000`,typeSim:'ESIM'},t,'setup_drone');
    ensure(r.status===201,'enregistrement drone HTTP 201');
    const add=http.put(`${GW}${FLEETS}/${fleetId}/drones/${droneId}`,null,params(t,'setup_ajout_drone'));
    ensure(add.status===204,'ajout drone HTTP 204');
    roster.push(droneId);
  }
  const f2=get(`${FLEETS}/${fleetId}`,t,'setup_verification_flotte');
  ensure(f2.status===200,'lecture flotte HTTP 200');
  const found=parse(f2).drones;
  ensure(Array.isArray(found)&&found.length===N&&roster.every(x=>found.includes(x)),'composition exacte de la flotte');
  return {fleetId,roster,token:t};
}
export default function(data) {
  const t=data.token; // Jeton partagé acquis en setup.
  const key=`p3-${RUN}-${N}`;
  const submittedAt=new Date().toISOString();
  const start=Date.now();
  const response=post(`${ORDERS}/flotte`,{flotteId:data.fleetId,typesService:['C2','IMAGERIE'],submittedAt},t,'uc17_soumission',{'Idempotency-Key':key});
  const httpReturnedAt=new Date().toISOString();
  const httpMs=Date.now()-start;
  emit('submission',{fleetId:data.fleetId,roster:data.roster,key,submittedAt,httpReturnedAt,httpMs,httpStatus:response.status});
  ensure(response.status===(VARIANT==='B'?202:201),`UC17 statut attendu pour ${VARIANT}`);
  const order=parse(response);
  ensure(Boolean(order.commandeId),'identifiant ordre disponible');
  const orderId=order.commandeId;
  emit('order',{fleetId:data.fleetId,orderId,expectedElements:2*N});
  let observedFirst=null, observedTerminal=null, lastState=null;
  const deadline=Date.now()+TIMEOUT*1000;
  while(Date.now()<deadline) {
    const r=get(`${ORDERS}/${orderId}`,t,'uc17_suivi_diagnostic');
    ensure(r.status===200,'lecture ordre HTTP 200');
    const body=parse(r);
    lastState=body.etat;
    if(!observedFirst&&Array.isArray(body.elements)&&body.elements.some(e=>CONFIGURED.includes(e.etat))) observedFirst=new Date().toISOString();
    if(TERMINAL.includes(lastState)) { observedTerminal=new Date().toISOString(); break; }
    sleep(POLL);
  }
  emit('observation',{orderId,observedFirst,observedTerminal,lastState,timeout:!observedTerminal,pollIntervalS:POLL});
  const follow=get(`${FLEETS}/${data.fleetId}/ordres/${orderId}/suivi?page=0&taille=${N}`,t,'uc19_diagnostic');
  emit('uc19',{orderId,httpStatus:follow.status});
  ensure(follow.status===200,'UC19 HTTP 200');
  const status=parse(follow);
  ensure(status.totalDrones===N,'UC19 nombre de drones exact');
  emit('uc19_state',{orderId,etatOrdre:status.etatOrdre,compteursConfiguration:status.compteursConfiguration,nombreDronesConnectes:status.nombreDronesConnectes,nombreDronesPrets:status.nombreDronesPrets,versionProjection:status.versionProjection,misAJourLe:status.misAJourLe});
  ensure(Boolean(observedTerminal),'ordre terminal observé avant expiration');
}
