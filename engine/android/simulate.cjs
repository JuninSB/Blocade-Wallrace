const fs = require('node:fs');
const { spawn } = require('node:child_process');
const readline = require('node:readline');

if (process.argv.length !== 5) {
    console.error('Uso: node simulate.cjs ENGINE_ANTERIOR ENGINE_REVISADA RESULTADOS.json');
    process.exit(2);
}
const [, , oldEngine, newEngine, output] = process.argv;
const openings = [['e2', 'e8'], ['d1', 'e8'], ['f1', 'e8'], ['e2', 'd9'], ['e2', 'f9']];

class Session {
    constructor(binary) {
        this.child = spawn(binary, [], { stdio: ['pipe', 'pipe', 'inherit'] });
        this.lines = [];
        this.waiter = null;
        readline.createInterface({ input: this.child.stdout }).on('line', line => {
            if (this.waiter) { const resolve = this.waiter; this.waiter = null; resolve(line); }
            else this.lines.push(line);
        });
        this.child.on('error', error => { console.error(error); process.exitCode = 1; });
    }
    async send(command) {
        this.child.stdin.write(command + '\n');
        const line = this.lines.length ? this.lines.shift() : await new Promise(resolve => { this.waiter = resolve; });
        const parts = line.split('\t');
        if (parts.length !== 9 || parts[0] !== 'ok') throw new Error(command + ': ' + line);
        return parts;
    }
    close() { this.child.stdin.end(); }
}

function square(board, player) {
    const rows = board.split('/');
    for (let row = 0; row < 9; row++) {
        const col = rows[row * 2].indexOf(player);
        if (col >= 0) return [row, col / 2];
    }
    throw new Error('Peão ausente no tabuleiro');
}

async function match(index) {
    const revisedSeat = index % 2;
    const sessions = [new Session(oldEngine), new Session(newEngine)];
    const history = [null, null];
    const moves = [];
    const seen = new Map();
    let revision = 0, state;
    try {
        state = await sessions[0].send('state');
        const initial = await sessions[1].send('state');
        if (state.join('\t') !== initial.join('\t')) throw new Error('Estados iniciais divergentes');
        async function apply(move) {
            const [a, b] = await Promise.all(sessions.map(session => session.send('move ' + revision + ' ' + move)));
            if (a.join('\t') !== b.join('\t')) throw new Error('Regras divergentes: ' + move);
            state = a;
            revision++;
        }
        for (const move of openings[Math.floor(index / 2)]) { await apply(move); moves.push({ move, opening: true }); }
        while (revision < 200 && state[3] === '-1') {
            const turn = Number(state[2]);
            const revised = turn === revisedSeat;
            const player = revised ? 1 : 0;
            const own = square(state[8], turn === 0 ? 'A' : 'B');
            const wallKey = state[4] + ':' + state[5];
            let command = 'suggest ' + revision + ' 8 2500';
            const previous = history[turn];
            if (revised && previous && previous.to[0] === own[0] && previous.to[1] === own[1] && previous.walls === wallKey)
                command += ' avoid ' + previous.from.join(' ');
            const start = Date.now();
            const answer = await sessions[player].send(command);
            const move = answer[6];
            if (!/^[a-i][1-9][hv]?$/.test(move)) throw new Error('Jogada inválida: ' + move);
            if (move.length === 2)
                history[turn] = { from: own, to: [9 - Number(move[1]), move.charCodeAt(0) - 97], walls: wallKey };
            else history[turn] = null;
            moves.push({ move, turn, engine: revised ? 'revisada' : 'anterior', depth: Number(answer[7]), ms: Date.now() - start });
            await apply(move);
            const key = state[2] + ':' + state[4] + ':' + state[5] + ':' + state[8];
            seen.set(key, (seen.get(key) || 0) + 1);
            if (seen.get(key) >= 4) return { index, revisedSeat, result: 'repeticao', moves };
        }
        return { index, revisedSeat, result: state[3] === '-1' ? 'limite' :
            Number(state[3]) === revisedSeat ? 'revisada' : 'anterior', moves };
    } finally { sessions.forEach(session => session.close()); }
}

Promise.all(Array.from({ length: 10 }, (_, i) => match(i).then(result => {
    console.log('Partida ' + (i + 1) + ': ' + result.result + ', ' + result.moves.length + ' jogadas');
    return result;
}))).then(results => {
    fs.writeFileSync(output, JSON.stringify({ budgetMs: 2500, depth: 8, results }, null, 2));
    console.log('Resultados gravados em ' + output);
}, error => { console.error(error); process.exitCode = 1; });
