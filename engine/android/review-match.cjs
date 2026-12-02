const fs = require('node:fs');
const { spawnSync } = require('node:child_process');

const [, , engine, file, time = '2500'] = process.argv;
if (!engine || !file || !/^\d+$/.test(time) || Number(time) < 1 || Number(time) > 10000) {
    console.error('Uso: node review-match.cjs MOTOR_DE_SESSÃO PARTIDA.jsonl [1–10000 ms por posição]');
    process.exit(2);
}

function notation(row, column, suffix = '') {
    return String.fromCharCode(97 + column) + (9 - row) + suffix;
}

function observedMove(before, after) {
    if (!after || before.turn === after.turn) return null;
    const side = before.turn;
    if (before.pawns[1 - side] !== after.pawns[1 - side]) return null;
    if (before.reserves.join() === after.reserves.join() && before.walls.join() === after.walls.join())
        return before.pawns[side] === after.pawns[side] ? null : after.pawns[side];
    const added = after.walls.filter(wall => !before.walls.includes(wall));
    if (added.length === 1 && after.walls.length === before.walls.length + 1 &&
        before.walls.every(wall => after.walls.includes(wall)) &&
        before.pawns.join() === after.pawns.join() &&
        before.reserves[side] === after.reserves[side] + 1 &&
        before.reserves[1 - side] === after.reserves[1 - side]) return added[0];
    return null;
}

function parseSnapshot(command) {
    if (!/^snapshot [01] (?:[0-8] ){4}(?:10|[0-9]) (?:10|[0-9]) (?:20|1[0-9]|[0-9])(?: [0-7] [0-7] [hv]){0,20}$/.test(command))
        throw new Error('Posição inválida no histórico');
    const [, turn, r0, c0, r1, c1, w0, w1, count, ...walls] = command.split(' ');
    if (walls.length !== Number(count) * 3) throw new Error('Contagem de paredes inválida');
    const anchors = [];
    for (let i = 0; i < walls.length; i += 3)
        anchors.push(notation(Number(walls[i]), Number(walls[i + 1]), walls[i + 2]));
    return { turn: Number(turn), pawns: [notation(Number(r0), Number(c0)), notation(Number(r1), Number(c1))],
        reserves: [Number(w0), Number(w1)], walls: anchors.sort() };
}

try {
    const positions = [];
    for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/).filter(Boolean)) {
        const row = JSON.parse(line);
        if (typeof row.snapshot === 'string') positions.push({ ...row, parsed: parseSnapshot(row.snapshot) });
        else if (row.suggestion && positions.length) positions.at(-1).suggestion = row.suggestion;
    }
    if (!positions.length) throw new Error('Nenhuma posição registrada');
    let failures = 0;
    for (const [index, row] of positions.entries()) {
        if ('winner' in row) {
            console.log(JSON.stringify({ position: index + 1, winner: row.winner }));
            continue;
        }
        const result = spawnSync(engine, [], { input: row.snapshot + '\nsuggest 1 12 ' + time + '\n',
            encoding: 'utf8', timeout: Number(time) + 5000 });
        const [imported, suggested] = (result.stdout || '').trimEnd().split('\n').map(s => s.split('\t'));
        if (result.status !== 0 || imported?.[0] !== 'ok' || suggested?.[0] !== 'ok') {
            console.error('Falha na posição ' + (index + 1) + ': ' + (result.error?.message || 'motor rejeitou a posição'));
            failures++;
            continue;
        }
        console.log(JSON.stringify({ position: index + 1, turn: row.parsed.turn,
            observedMove: observedMove(row.parsed, positions[index + 1]?.parsed),
            liveSuggestion: row.suggestion ?? null, reviewSuggestion: suggested[6], depth: Number(suggested[7]) }));
    }
    if (failures) process.exitCode = 1;
} catch (error) {
    console.error(error.message);
    process.exitCode = 1;
}
