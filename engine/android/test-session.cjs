const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');

if (process.argv.length !== 3) {
    console.error('Uso: node test-session.cjs /caminho/libwallrace-session.so');
    process.exit(2);
}
const requests = [
    'state',
    'move 0 e9',
    'move 0 e2',
    'move 0 e8',
    'suggest 1',
    'move 1 e8',
    'move 2 d4h',
    'move 3 d4v',
    'reset',
];
const run = spawnSync(process.argv[2], [], {
    input: requests.join('\n') + '\n',
    encoding: 'utf8',
    timeout: 10000,
});
assert.ifError(run.error);
assert.equal(run.status, 0, run.stderr);
const rows = run.stdout.trimEnd().split('\n').map(line => line.split('\t'));
assert.equal(rows.length, requests.length);
for (const row of rows) assert.equal(row.length, 9);
assert.deepEqual(rows.map(row => row.slice(0, 3)), [
    ['ok', '0', '0'], ['illegal', '0', '0'], ['ok', '1', '1'],
    ['stale', '1', '1'], ['ok', '1', '1'], ['ok', '2', '0'],
    ['ok', '3', '1'], ['illegal', '3', '1'], ['ok', '4', '0'],
]);
assert.equal(rows[0][8], rows[1][8]);
assert.equal(rows[2][8], rows[3][8]);
assert.equal(rows[2][8], rows[4][8]);
assert.match(rows[4][6], /^[a-i][1-9][hv]?$/);
assert.equal(rows[5][6], 'e8');
assert.deepEqual(rows[6].slice(4, 6), ['9', '10']);
assert.equal(rows[6][8], rows[7][8]);
assert.equal(rows[0][8], rows[8][8]);
console.log('Sessão validada: movimentos, parede, rejeições, revisão e reinício.');

const snapshots = [
    'snapshot 1 7 4 1 4 9 10 1 5 5 h',
    'suggest 1',
    'snapshot 1 7 4 1 4 9 10 1 5 5 v extra',
    'snapshot 0 7 4 1 4 9 9 2 5 5 h 5 5 v',
    'state',
];
const snapshotRun = spawnSync(process.argv[2], [], {
    input: snapshots.join('\n') + '\n', encoding: 'utf8', timeout: 10000,
});
assert.ifError(snapshotRun.error);
assert.equal(snapshotRun.status, 0, snapshotRun.stderr);
const snapshotRows = snapshotRun.stdout.trimEnd().split('\n').map(line => line.split('\t'));
assert.deepEqual(snapshotRows.map(row => row.slice(0, 3)), [
    ['ok', '1', '1'], ['ok', '1', '1'], ['invalid', '1', '1'],
    ['invalid', '1', '1'], ['ok', '1', '1'],
]);
assert.equal(snapshotRows[0][8], snapshotRows[4][8]);
assert.match(snapshotRows[1][6], /^[a-i][1-9][hv]?$/);
const bothWalls = spawnSync(process.argv[2], [], {
    input: 'snapshot 0 6 4 2 4 9 9 2 5 5 h 2 1 v\nstate\n',
    encoding: 'utf8', timeout: 10000,
});
assert.ifError(bothWalls.error);
assert.equal(bothWalls.status, 0, bothWalls.stderr);
const wallsRows = bothWalls.stdout.trimEnd().split('\n').map(line => line.split('\t'));
assert.deepEqual(wallsRows[0].slice(0, 6), ['ok', '1', '0', '-1', '9', '9']);
assert.equal(wallsRows[0][8], wallsRows[1][8]);
assert.match(wallsRows[0][8], /\|/);
assert.match(wallsRows[0][8], /-/);
console.log('Snapshots validados: importação, análise e rejeição sem mutação.');

const profileRequests = ['suggest 0 8 25', 'suggest 0 12 25', 'suggest 0 13 25',
    'suggest 0 6', 'suggest 0 6 0', 'suggest 0 6 10001', 'suggest 0 6 25 extra'];
const profileRun = spawnSync(process.argv[2], [], {
    input: profileRequests.join('\n') + '\n', encoding: 'utf8', timeout: 10000,
});
assert.ifError(profileRun.error);
assert.equal(profileRun.status, 0, profileRun.stderr);
assert.deepEqual(profileRun.stdout.trimEnd().split('\n').map(line => line.split('\t')[0]),
    ['ok', 'ok', 'invalid', 'invalid', 'invalid', 'invalid', 'invalid']);
console.log('Perfis validados: limites de busca e rejeição de comandos inválidos.');

const historyRequests = ['suggest 0 2 25 avoid 8 4', 'suggest 0 2 25 avoid -1 4',
    'suggest 0 2 25 avoid 4 9', 'suggest 0 2 25 avoid 4', 'suggest 0 2 25 avoid 4 4 extra'];
const historyRun = spawnSync(process.argv[2], [], {
    input: historyRequests.join('\n') + '\n', encoding: 'utf8', timeout: 10000,
});
assert.ifError(historyRun.error);
assert.equal(historyRun.status, 0, historyRun.stderr);
assert.deepEqual(historyRun.stdout.trimEnd().split('\n').map(line => line.split('\t')[0]),
    ['ok', 'invalid', 'invalid', 'invalid', 'invalid']);
console.log('Histórico validado: casa anterior e rejeição de parâmetros inválidos.');

const ponderRun = spawnSync(process.argv[2], [], {
    input: 'ponder 0 3 200\nstate\nponder 0 3 120001\n', encoding: 'utf8', timeout: 10000,
});
assert.ifError(ponderRun.error);
assert.equal(ponderRun.status, 0, ponderRun.stderr);
const ponderRows = ponderRun.stdout.trimEnd().split('\n').map(line => line.split('\t'));
assert.ok(ponderRows.some(row => row[0] === 'info' && Number(row[7]) >= 1), 'ponder streams completed depths');
assert.deepEqual(ponderRows.slice(-3).map(row => row[0]), ['ok', 'ok', 'invalid']);
assert.equal(ponderRows.at(-2)[1], '0', 'ponder must not change the position');
console.log('Ponder validado: resultados intermediários, limite e estado preservado.');
