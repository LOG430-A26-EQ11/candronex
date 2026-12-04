import assert from 'node:assert/strict';
import {test} from 'node:test';
import {operationAt, workloadCounts} from './workload.mjs';
test('cycle 60/30/10',()=>assert.deepEqual(workloadCounts(10),{read:6,order:3,register:1}));
test('palier 300000 opérations',()=>assert.deepEqual(workloadCounts(300000),{read:180000,order:90000,register:30000}));
test('préfixe incomplet',()=>assert.deepEqual(workloadCounts(4),{read:2,order:1,register:1}));
test('index invalide',()=>assert.throws(()=>operationAt(-1)));
test('zéro',()=>assert.deepEqual(workloadCounts(0),{read:0,order:0,register:0}));
