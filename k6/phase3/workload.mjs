// Planificateur pur, indépendant du transport k6 et de la variante.
// Un indice global par scénario; aucun hasard partagé entre VU.
export function operationAt(index) {
  if (!Number.isSafeInteger(index) || index < 0) throw new Error('index invalide');
  // Cycle de dix : six consultations, trois commandes, un enregistrement.
  return ['read','order','read','register','read','order','read','read','order','read'][index % 10];
}
export function workloadCounts(count) {
  if (!Number.isSafeInteger(count) || count < 0) throw new Error('count invalide');
  const counts = {read:0, order:0, register:0};
  for (let i=0; i<10; i++) counts[operationAt(i)] += Math.floor(count/10)+(i<count%10?1:0);
  return counts;
}
