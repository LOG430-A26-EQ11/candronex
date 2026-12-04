// Profil combiné validé : cinq flottes de 50 drones. Consultations à calibrer.
export function configCombined(env) {
    const positive = k => {
        const n=Number(env[k]);
        if (!/^\d+$/.test(env[k]||'') || !Number.isSafeInteger(n) || n<1) throw new Error(k+' obligatoire');
        return n;
    };
    if ((env.FLEET_SIZE && positive('FLEET_SIZE')!==50)||(env.ORDER_COUNT && positive('ORDER_COUNT')!==5))
        throw new Error('Profil combiné validé : 5 flottes de 50 drones');
    const c={variant:env.VARIANTE,size:50,orders:5,
        rate:positive('CONSULT_RATE'),seconds:positive('CONSULT_SECONDS'),vus:positive('CONSULT_VUS'),
        run:env.RUN};
    if (!['A','B'].includes(c.variant)||![10,50,100].includes(c.size)||!/^\d{5}$/.test(c.run||''))
        throw new Error('Variante, taille ou RUN invalide');
    return c;
}
export function checkCombinedPool(pool,c) {
    const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
    if (!Array.isArray(pool?.flottes)||pool.flottes.length!==c.orders||
        !Array.isArray(pool.consultations)||!pool.consultations.length) throw new Error('Pool incomplet');
    const ids=new Set(), drones=new Set();
    for(const f of pool.flottes) {
        if (!uuid.test(f.id)||ids.has(f.id)||!Array.isArray(f.drones)||f.drones.length!==c.size)
            throw new Error('Composition invalide');
        ids.add(f.id);
        for(const d of f.drones){
            if (!/^[A-Za-z0-9-]{1,64}$/.test(d)||drones.has(d)) throw new Error('Drone invalide ou partagé');
            drones.add(d);
        }
    }
    for (const q of pool.consultations) {
        if (!q || !['drone','suivi'].includes(q.type) ||
            (q.type==='drone'&&!/^[A-Za-z0-9-]{1,64}$/.test(q.id)) ||
            (q.type==='suivi'&&(!uuid.test(q.id)||!uuid.test(q.flotteId)))) throw new Error('Consultation invalide');
    }
    if (!['drone','suivi'].every(t=>pool.consultations.some(q=>q.type===t))) throw new Error('Les deux consultations sont requises');
    return pool;
}
