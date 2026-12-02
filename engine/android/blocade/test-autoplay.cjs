const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

async function main() {
    const requests = [];
    const moves = [];
    let timer;
    let cleared = false;
    const game = { players: [{ pos: { r: 8, c: 4 } }, { pos: { r: 0, c: 4 } }], turn: 0 };
    const viewRef = { current: { status: 'active', pending: null, display: game } };
    const context = vm.createContext({
        viewRef, seat: 0, alive: true, inflight: false, intervalId: null,
        fetch(url) { return new Promise(resolve => requests.push({ url, resolve })); },
        setInterval(callback, delay, argument) {
            assert.equal(delay, 1000);
            timer = () => callback(argument);
            return 42;
        },
        clearInterval(id) { assert.equal(id, 42); cleared = true; },
        submit(action) { moves.push(action); },
        encodeURIComponent,
    });
    vm.runInContext(fs.readFileSync(path.join(__dirname, 'autoplay-reference.js'), 'utf8'), context);
    const cleanup = context.effect();
    assert.equal(requests.length, 1);
    timer();
    assert.equal(requests.length, 1, 'only one analysis may be in flight');
    function reply(request) {
        const state = request.url.split('/').pop().slice(1);
        request.resolve({ headers: { get(name) {
            if (name === 'status') return '{"type":"move","to":{"r":7,"c":4}}';
            if (name === 'state') return state;
            return null;
        } } });
    }
    requests[0].resolve({ headers: { get() { return ''; } } });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(moves.length, 0, 'disabled engine must not submit');
    timer();
    assert.equal(requests.length, 2);
    game.players[0].pos.r = 7;
    reply(requests[1]);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(moves.length, 0, 'stale position must not submit');

    timer();
    assert.equal(requests.length, 3);
    reply(requests[2]);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(moves.length, 1, 'current position submits once');

    timer();
    assert.equal(requests.length, 4);
    cleanup();
    assert.equal(cleared, true);
    reply(requests[3]);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(moves.length, 1, 'cleanup invalidates in-flight results');
    context.alive = true;
    context.inflight = false;
    game.turn = 1;
    context.effect(true);
    assert.equal(requests.length, 5, 'opponent turn triggers a ponder request');
    assert.ok(requests[4].url.split('/').pop().startsWith('0%7B'), 'request includes our seat');
    reply(requests[4]);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(moves.length, 1, 'opponent turn must never submit a move');
    console.log('Autoplay validado para posição atual, estado antigo e encerramento.');
}
main().catch(error => { console.error(error); process.exitCode = 1; });
