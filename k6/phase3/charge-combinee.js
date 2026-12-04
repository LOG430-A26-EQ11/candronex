// UC-17 : plusieurs ordres concurrents + consultations pendant une fenêtre explicite.
import http from 'k6/http';
import exec from 'k6/execution';
import { Counter, Rate, Trend } from 'k6/metrics';
import { configCombined, checkCombinedPool } from './combined-plan.mjs';
import { verifierEnvironnement, consultationPour, cheminConsultation, cleOrdre } from '../soutenu/plan.mjs';

verifierEnvironnement(__ENV);
const c=configCombined(__ENV), pool=checkCombinedPool(JSON.parse(open(__ENV.POOL_FILE)),c);
const base=__ENV.BASE_URL, relay=__ENV.TOKEN_RELAY_URL;
if (!base||__ENV.CLIENT_ID!=='inspectra-demo'||!__ENV.SUMMARY_FILE||
    !/^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(relay||'')||!__ENV.TOKEN_RELAY_KEY)
    throw new Error('Base, Inspectra, relais local et résumé requis');
const latency=new Trend('combine_http_ms',true), errors=new Rate('combine_erreurs'),
    attempts=new Counter('combine_operations'), accepted=new Counter('combine_ordres_acceptes');
const authRequests=new Counter('combine_relais_appels');
export const options={
    scenarios:{
        ordres:{executor:'per-vu-iterations',vus:c.orders,iterations:1,maxDuration:'20s',exec:'ordre'},
        consultations:{executor:'constant-arrival-rate',rate:c.rate,timeUnit:'1s',duration:c.seconds+'s',
            preAllocatedVUs:c.vus,maxVUs:c.vus,gracefulStop:'10s',exec:'consultation'}
    },
    thresholds:{dropped_iterations:['count==0'],
        'combine_operations{scenario:ordres}':['count=='+c.orders],
        // k6 0.54 peut inclure l'arrivée à la frontière de la fenêtre.
        // Conserver le compte réel, refuser les manques et plus d'une arrivée supplémentaire.
        'combine_operations{scenario:consultations}':['count>='+(c.rate*c.seconds),'count<='+(c.rate*c.seconds+1)],
        'combine_http_ms{consultation:drone}':['p(95)>=0'],
        'combine_http_ms{consultation:suivi}':['p(95)>=0']},
};
let token;
function headers(initial, extra={}) {
    if(!token&&initial) token=initial;
    if(!token||Date.now()>=token.refresh_at) {
        authRequests.add(1);
        const r=http.get(relay+'/token',{headers:{'X-Relay-Key':__ENV.TOKEN_RELAY_KEY},tags:{name:'OAuth relais local',nature:'auth'},timeout:'10s',redirects:0});
        if(r.status!==200) throw new Error('Relais OAuth indisponible');
        token=r.json();
        if(!token.access_token||!(token.refresh_at>Date.now())) throw new Error('Jeton invalide');
    }
    return {Authorization:'Bearer '+token.access_token,'Content-Type':'application/json',...extra};
}
const fleet='/api/drone-service/v1/flotte', order='/api/commande-service/v1/commande/flotte';
export function setup(){
    for(const f of pool.flottes){
        const r=http.get(base+fleet+'/'+f.id,{headers:headers(),tags:{name:'preflight',nature:'setup'},timeout:'10s'});
        if(r.status!==200||JSON.stringify([...r.json('drones')].sort())!==JSON.stringify([...f.drones].sort()))
            throw new Error('Composition réelle non conforme');
    }
    for(const q of pool.consultations){
        const r=http.get(base+cheminConsultation(q),{headers:headers(),tags:{name:'preflight',nature:'setup'},timeout:'10s'});
        if(r.status!==200) throw new Error('Fixture inaccessible');
    }
    headers(); return token;
}
function record(r,expected,tags){
    const ok=r.status===expected;
    attempts.add(1,tags);errors.add(!ok,tags);latency.add(r.timings.duration,tags);
    return ok;
}
export function ordre(initial){
    const i=exec.scenario.iterationInTest;
    const f=pool.flottes[i];
    if(!f)throw new Error('Indice flotte invalide');
    const tags={name:'ordre flotte',nature:'b2b'};
    const key=cleOrdre(c.run,i);
    const submittedAt=new Date().toISOString();
    const r=http.post(base+order,JSON.stringify({flotteId:f.id,typesService:['C2','IMAGERIE'],submittedAt}),
        {headers:headers(initial,{'Idempotency-Key':key}),tags,timeout:'10s',redirects:0});
    const ok=record(r,c.variant==='A'?201:202,tags);
    if(ok)accepted.add(1);
    let id=null;try{id=r.json('commandeId')||r.json('ordreId');}catch(_){}
    console.log('P3_COMBINED '+JSON.stringify({variant:c.variant,run:c.run,fleetId:f.id,
        key,submittedAt,httpStatus:r.status,httpMs:r.timings.duration,orderId:id}));
}
export function consultation(initial){
    const q=consultationPour(pool.consultations,exec.scenario.iterationInTest);
    const tags={name:'consultation '+q.type,consultation:q.type,nature:'b2b'};
    const r=http.get(base+cheminConsultation(q),{headers:headers(initial),tags,timeout:'10s',redirects:0});
    record(r,200,tags);
}
export function handleSummary(data){
    return {[__ENV.SUMMARY_FILE]:JSON.stringify({configuration:c,metrics:data.metrics},null,2)};
}
