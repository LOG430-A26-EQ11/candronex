// Exécution synthétique hors réseau : vérifie les fonctions partagées
// dans le moteur JavaScript réel de k6, sans appel HTTP.
import {check} from 'k6';
import {configuration,operation,indexGlobal,consultationPour,verifierPool} from '../soutenu/plan.mjs';
import {configCombined,checkCombinedPool} from './combined-plan.mjs';
export const options={vus:1,iterations:1,thresholds:{checks:['rate==1']}};
const pool=JSON.parse(open('./pool.synthetic.json'));
export default function(){
    const c=configuration({MODE:'caracterisation',DEBIT:'1',PRE_VUS:'1',MAX_VUS:'1',
        POLITIQUE_FLOTTES:'cycle',RUN:'12345',VARIANTE:'A'});
    const combined=configCombined({VARIANTE:'A',FLEET_SIZE:'50',ORDER_COUNT:'5',
        CONSULT_RATE:'2',CONSULT_SECONDS:'10',CONSULT_VUS:'1',RUN:'12345'});
    const cp={consultations:pool.consultations,flottes:Array.from({length:5},(_,i)=>({
        id:'00000000-0000-4000-8000-'+String(i+1).padStart(12,'0'),
        drones:Array.from({length:50},(_,j)=>'D-'+(i+1)+'-'+j)}))};
    check(c,{
        'profil 30/120':x=>x.montee===30&&x.palier===120,
        'pool soutenu valide':()=>verifierPool(pool,c)===pool,
        'pool combine valide':()=>checkCombinedPool(cp,combined)===cp,
        'index du palier':()=>indexGlobal('palier',0,c)===30,
        'mix et route de lecture':()=>operation(2).type==='consultation'&&consultationPour(pool.consultations,1).type==='suivi',
    });
}
