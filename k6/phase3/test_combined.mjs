import {test} from 'node:test';
import assert from 'node:assert/strict';
import {configCombined,checkCombinedPool} from './combined-plan.mjs';
const env={VARIANTE:'A',FLEET_SIZE:'50',ORDER_COUNT:'5',CONSULT_RATE:'3',CONSULT_SECONDS:'5',CONSULT_VUS:'2',RUN:'12345'};
const c=configCombined(env);
const f=i=>({id:'00000000-0000-4000-8000-'+String(i).padStart(12,'0'),drones:Array.from({length:50},(_,j)=>'D-'+i+'-'+j)});
const pool={flottes:Array.from({length:5},(_,i)=>f(i+1)),consultations:[{type:'drone',id:'D-1-0'},
    {type:'suivi',flotteId:f(1).id,id:f(6).id}]};
test('aucun niveau de charge implicite',()=>{
    for(const k of ['CONSULT_RATE','CONSULT_SECONDS','CONSULT_VUS'])
        assert.throws(()=>configCombined({...env,[k]:undefined}));
});
test('profil approuvé verrouillé',()=>{
    assert.deepEqual([c.orders,c.size],[5,50]);
    assert.throws(()=>configCombined({...env,ORDER_COUNT:'3'}));
    assert.throws(()=>configCombined({...env,FLEET_SIZE:'100'}));
});
test('flottes distinctes et deux types de consultation',()=>{
    assert.equal(checkCombinedPool(pool,c),pool);
    assert.throws(()=>checkCombinedPool({...pool,flottes:[f(1),f(1),f(3),f(4),f(5)]},c));
    assert.throws(()=>checkCombinedPool({...pool,flottes:[f(1),{...f(2),drones:f(1).drones},f(3),f(4),f(5)]},c));
    assert.throws(()=>checkCombinedPool({...pool,consultations:pool.consultations.slice(0,1)},c));
});
