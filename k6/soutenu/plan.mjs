// Fonctions pures, communes aux variantes et vérifiables sans infrastructure.
import { operationAt } from '../phase3/workload.mjs';
export const TAILLE = 10;
export const PALIERS = Object.freeze([1,5,10,25,50,100,300,600,1000]);
export function verifierEnvironnement(env) {
    for (const key of ['TEST_ENV','RESET_VERIFIED','MOCK_RESTARTED','SUPERVISION_CONFIRMED'])
        if (env[key] !== 'true') throw new Error(key+' : confirmation explicite requise avant charge');
}
const TRADUCTION = {read:'consultation',order:'commande',register:'enregistrement'};
const MIX = Array.from({length:10},(_,i)=>TRADUCTION[operationAt(i)]);
const entier = (value, name) => {
    if (!/^\d+$/.test(String(value)) || !Number.isSafeInteger(Number(value)) || Number(value) < 1)
        throw new Error(name + ' doit être un entier positif explicite');
    return Number(value);
};
export function configuration(env) {
    const mode = env.MODE;
    if (!['caracterisation','officiel'].includes(mode)) throw new Error('MODE obligatoire');
    const debit = mode === 'officiel' ? 1000 : entier(env.DEBIT, 'DEBIT');
    if (mode === 'caracterisation' && !PALIERS.slice(0,-1).includes(debit))
        throw new Error('Palier hors campagne validée ; 1000 réservé au profil officiel');
    if (mode === 'officiel' && env.DEBIT && Number(env.DEBIT) !== 1000) throw new Error('Débit officiel imposé');
    const montee = mode === 'officiel' ? 60 : 30;
    const palier = mode === 'officiel' ? 300 : 120;
    if ((env.MONTEE_S && Number(env.MONTEE_S) !== montee) ||
        (env.PALIER_S && Number(env.PALIER_S) !== palier)) throw new Error('Durée du profil validé imposée');
    const pre = entier(env.PRE_VUS,'PRE_VUS'), max = entier(env.MAX_VUS,'MAX_VUS');
    if (pre > max) throw new Error('PRE_VUS > MAX_VUS');
    if (pre !== max && env.DIMENSIONNEMENT !== 'true')
        throw new Error('Mesure : préallouer tous les VU (PRE_VUS = MAX_VUS)');
    if (mode === 'officiel' && env.DIMENSIONNEMENT === 'true')
        throw new Error('Le profil officiel ne sert pas au dimensionnement');
    if (env.DIMENSIONNEMENT && env.DIMENSIONNEMENT !== 'true')
        throw new Error('DIMENSIONNEMENT : true ou absent');
    if (!['unique','cycle'].includes(env.POLITIQUE_FLOTTES)) throw new Error('POLITIQUE_FLOTTES obligatoire');
    if (!/^\d{5}$/.test(env.RUN || '')) throw new Error('RUN : cinq chiffres réservés');
    if (!['A','B'].includes(env.VARIANTE)) throw new Error('VARIANTE obligatoire');
    const offset = debit * montee; // borne supérieure de la montée, indices disjoints
    if (!Number.isSafeInteger(offset + debit * palier) || offset + debit * palier >= 1000000)
        throw new Error('Espace des identifiants dépassé');
    if (env.TIMEOUT_S && entier(env.TIMEOUT_S,'TIMEOUT_S') !== 10) throw new Error('Timeout HTTP validé : 10 s');
    return { mode, debit, montee, palier, pre, max, offset, run: env.RUN,
        variante: env.VARIANTE, politique: env.POLITIQUE_FLOTTES, timeout: 10,
        dimensionnement: env.DIMENSIONNEMENT === 'true' };
}
export function operation(index) {
    if (!Number.isSafeInteger(index) || index < 0) throw new Error('Index invalide');
    const position = index % 10;
    const type = MIX[position];
    const ordinal = Math.floor(index / 10) * MIX.filter(x => x === type).length +
        MIX.slice(0, position).filter(x => x === type).length;
    return { type, ordinal };
}
export function consultationPour(consultations, ordinal) {
    if (!Number.isSafeInteger(ordinal) || ordinal < 0) throw new Error('Indice consultation invalide');
    const type = ordinal % 2 === 0 ? 'drone' : 'suivi';
    const choix = consultations.filter(q=>q.type===type);
    if (!choix.length) throw new Error('Pool de consultation incomplet : '+type);
    return choix[Math.floor(ordinal/2)%choix.length];
}
export function cheminConsultation(q) {
    if (q.type==='drone') return '/api/drone-service/v1/drone/'+q.id;
    if (q.type==='suivi') return '/api/drone-service/v1/flotte/'+q.flotteId+'/ordres/'+q.id+'/suivi';
    throw new Error('Type de consultation invalide');
}
export function indexGlobal(scenario, iteration, config) {
    if (!['montee','palier'].includes(scenario)) throw new Error('Scénario inconnu');
    const limite = scenario === 'montee' ? config.offset : config.debit * config.palier;
    if (!Number.isSafeInteger(iteration) || iteration < 0 || iteration >= limite) throw new Error('Itération hors plan');
    return iteration + (scenario === 'palier' ? config.offset : 0);
}
// k6 0.54 peut appeler une dernière itération exactement à la frontière.
// Ne pas émettre une requête supplémentaire hors de la fenêtre officielle.
export function boundaryIteration(scenario, iteration, config) {
    return scenario==='palier' && iteration===config.debit*config.palier;
}
export function flottePour(flotttes, ordinal, politique) {
    if (!flotttes.length || (politique === 'unique' && ordinal >= flotttes.length))
        throw new Error('Pool de flottes insuffisant');
    return flotttes[ordinal % flotttes.length];
}
export function dronePour(run, index) {
    const cle = run + String(index).padStart(6,'0');
    return { droneId: 'SOUT-' + cle, imsi: '9999' + cle, iccid: '89' + cle + '000000', typeSim:'ESIM' };
}
export function cleOrdre(run, index) {
    return '00000000-0000-4000-8000-' + run + String(index).padStart(7,'0');
}
export function verifierPool(pool, config) {
    if (!pool || !Array.isArray(pool.flottes) || !pool.flottes.length ||
        !Array.isArray(pool.consultations) || !pool.consultations.length)
        throw new Error('Pool incomplet');
    const ids = new Set(), drones = new Set();
    for (const f of pool.flottes) {
        if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(f.id) ||
            ids.has(f.id) || !Array.isArray(f.drones) || f.drones.length !== TAILLE ||
            new Set(f.drones).size !== TAILLE || f.drones.some(d => !/^[A-Za-z0-9-]{1,64}$/.test(d)))
            throw new Error('Flotte invalide : dix drones distincts obligatoires');
        ids.add(f.id);
        for (const d of f.drones) {
            if (config.politique === 'unique' && drones.has(d)) throw new Error('Drone partagé en mode unique');
            drones.add(d);
        }
    }
    const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
    for (const c of pool.consultations) {
        if (!c || !['drone','suivi'].includes(c.type) ||
            (c.type==='drone' && !/^[A-Za-z0-9-]{1,64}$/.test(c.id)) ||
            (c.type==='suivi' && (!uuid.test(c.id) || !uuid.test(c.flotteId))))
            throw new Error('Consultation invalide');
    }
    for (const type of ['drone','suivi'])
        if (!pool.consultations.some(q=>q.type===type)) throw new Error('Pool de consultation incomplet : '+type);
    const maxIndex = config.offset + config.debit * config.palier;
    const minimum = Math.ceil(maxIndex / 10) * 3;
    if (config.politique === 'unique' && pool.flottes.length < minimum)
        throw new Error('Pool unique insuffisant (borne conservative : ' + minimum + ')');
    return pool;
}

// Contrôle déclaratif : les pièces brutes référencées doivent être revues
// avant l'essai officiel. Un statut HTTP seul ne constitue pas une preuve.
export function verifierReutilisation(config, preuve) {
    if (config.mode !== 'officiel' || config.politique !== 'cycle') return;
    if (!preuve || preuve.status !== 'verified' || !Array.isArray(preuve.variants) ||
        preuve.variants.length !== 2 ||
        new Set(preuve.variants.map(v=>v.variant)).size !== 2)
        throw new Error('Réutilisation officielle interdite sans preuve validée A/B');
    for (const v of preuve.variants) {
        if (!['A','B'].includes(v.variant) || !Array.isArray(v.orders) || v.orders.length < 2 ||
            new Set(v.orders.map(o=>o.id)).size !== v.orders.length ||
            v.orders.some(o=> !o.id || o.elements !== 20 || o.networkCalls !== 20 ||
                o.configured !== 20 || !o.evidence))
            throw new Error('Preuve de provisionnement renouvelé incomplète');
    }
    if (!preuve.sameConditions || !preuve.overlapTested || !preuve.reviewedBy)
        throw new Error('Parité, chevauchement et validation humaine à confirmer');
}
