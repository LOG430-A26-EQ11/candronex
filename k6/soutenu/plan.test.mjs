import { test } from 'node:test';
import assert from 'node:assert/strict';
import { configuration, operation, indexGlobal, flottePour, dronePour, cleOrdre, verifierPool, verifierReutilisation, consultationPour, cheminConsultation, verifierEnvironnement, boundaryIteration } from './plan.mjs';
const env = { MODE:'officiel', PRE_VUS:'2', MAX_VUS:'2', POLITIQUE_FLOTTES:'cycle',
    RUN:'12345', VARIANTE:'A', TIMEOUT_S:'10' }; // VU et RUN synthétiques
const config = configuration(env);
test('charge interdite sans confirmation explicite de sécurité',()=>{
    const keys=['TEST_ENV','RESET_VERIFIED','MOCK_RESTARTED','SUPERVISION_CONFIRMED'];
    const confirmed=Object.fromEntries(keys.map(k=>[k,'true']));
    verifierEnvironnement(confirmed);
    for(const k of keys) assert.throws(()=>verifierEnvironnement({...confirmed,[k]:'false'}));
});
test('contraintes officielles', () => {
    assert.deepEqual([config.debit,config.montee,config.palier],[1000,60,300]);
    assert.throws(()=>configuration({...env, DEBIT:'999'}));
    assert.throws(()=>configuration({...env, PALIER_S:'20'}));
});
test('caractérisation explicite', () => {
    assert.throws(()=>configuration({...env, MODE:'caracterisation'}));
    const p = configuration({...env, MODE:'caracterisation',DEBIT:'25'});
    assert.deepEqual([p.debit,p.montee,p.palier],[25,30,120]);
    assert.throws(()=>configuration({...env, MODE:'caracterisation',DEBIT:'17'}));
    assert.throws(()=>configuration({...env, MODE:'caracterisation',DEBIT:'1000'}));
    assert.throws(()=>configuration({...env, MODE:'caracterisation',DEBIT:'25',MONTEE_S:'15'}));
    assert.throws(()=>configuration({...env, MODE:'caracterisation',DEBIT:'25',PALIER_S:'30'}));
});
test('aucune politique ou capacité implicite',()=>{
    for(const k of ['POLITIQUE_FLOTTES','PRE_VUS','MAX_VUS','RUN','VARIANTE'])
        assert.throws(()=>configuration({...env,[k]:undefined}));
    assert.throws(()=>configuration({...env,PRE_VUS:'4'}));
});
test('timeout HTTP validé distinct du timeout réseau',()=>{
    assert.equal(configuration({...env,TIMEOUT_S:undefined}).timeout,10);
    assert.throws(()=>configuration({...env,TIMEOUT_S:'5'}));
    assert.throws(()=>configuration({...env,TIMEOUT_S:'30'}));
});
test('préallocation fixe en mesure, dynamique uniquement pour dimensionnement',()=>{
    assert.throws(()=>configuration({...env, MAX_VUS:'3'}));
    assert.throws(()=>configuration({...env, DIMENSIONNEMENT:'true'}));
    assert.equal(configuration({...env, MODE:'caracterisation',DEBIT:'1',MAX_VUS:'3',DIMENSIONNEMENT:'true'}).dimensionnement,true);
    assert.equal(config.dimensionnement,false);
});
test('mélange exact sur le palier officiel',()=>{
    const compte = {consultation:0,commande:0,enregistrement:0};
    for(let i=0;i<300000;i++) compte[operation(indexGlobal('palier',i,config)).type]++;
    assert.deepEqual(compte,{consultation:180000,commande:90000,enregistrement:30000});
});
test('séparation montée / palier et bornes',()=>{
    assert.equal(indexGlobal('palier',0,config),60000);
    assert.equal(indexGlobal('montee',59999,config),59999);
    assert.throws(()=>indexGlobal('palier',300000,config));
});
test('frontière k6 identifiée séparément, aucune opération métier de plus',()=>{
    assert.equal(boundaryIteration('palier',300000,config),true);
    assert.equal(boundaryIteration('palier',299999,config),false);
    assert.equal(boundaryIteration('montee',60000,config),false);
});
test('identités reproductibles, uniques et conformes',()=>{
    const a=dronePour(config.run,5), b=dronePour(config.run,6);
    assert.match(a.imsi,/^\d{15}$/); assert.match(a.iccid,/^\d{19}$/);
    assert.notEqual(a.imsi,b.imsi); assert.notEqual(a.droneId,b.droneId);
    assert.equal(cleOrdre(config.run,5),cleOrdre(configuration({...env,VARIANTE:'B'}).run,5));
    assert.notEqual(cleOrdre(config.run,5),cleOrdre(config.run,6));
});
test('politique explicite, pas de réutilisation silencieuse',()=>{
    assert.equal(flottePour(['a','b'],2,'cycle'),'a');
    assert.throws(()=>flottePour(['a','b'],2,'unique'));
});
const f={id:'00000000-0000-4000-8000-000000000001',drones:Array.from({length:10},(_,i)=>'DRONE-'+i)};
const pool={flottes:[f],consultations:[{type:'drone',id:'DRONE-0'},
    {type:'suivi',flotteId:f.id,id:'00000000-0000-4000-8000-000000000002'}]};
test('consultations 30/30 et route UC-19',()=>{
    const counts={drone:0,suivi:0};
    for(let i=0;i<300000;i++){
        const op=operation(indexGlobal('palier',i,config));
        if(op.type==='consultation') counts[consultationPour(pool.consultations,op.ordinal).type]++;
    }
    assert.deepEqual(counts,{drone:90000,suivi:90000});
    assert.equal(cheminConsultation(pool.consultations[1]),'/api/drone-service/v1/flotte/'+f.id+'/ordres/'+pool.consultations[1].id+'/suivi');
    assert.throws(()=>verifierPool({...pool,consultations:pool.consultations.slice(0,1)},config));
});
test('pool exact, refus des compositions invalides',()=>{
    assert.equal(verifierPool(pool,config),pool);
    assert.throws(()=>verifierPool({...pool,flottes:[{...f,drones:f.drones.slice(1)}]},config));
    assert.throws(()=>verifierPool({...pool,flottes:[f,f]},config));
    assert.throws(()=>verifierPool(pool,{...config,politique:'unique'}));
});
test('réutilisation officielle bloquée sans preuves A/B',()=>{
    assert.throws(()=>verifierReutilisation(config,null));
    verifierReutilisation({...config,mode:'caracterisation'},null);
    verifierReutilisation({...config,politique:'unique'},null);
    const preuve={status:'verified',sameConditions:true,overlapTested:true,reviewedBy:'test synthétique',
        variants:['A','B'].map(variant=>({variant,orders:[1,2].map(id=>({id:String(id),
            elements:20,networkCalls:20,configured:20,evidence:'fixture synthétique'}))}))};
    verifierReutilisation(config,preuve);
    assert.throws(()=>verifierReutilisation(config,{...preuve,variants:[preuve.variants[0]]}));
    preuve.variants[1].orders[1].networkCalls=0;
    assert.throws(()=>verifierReutilisation(config,preuve));
});
