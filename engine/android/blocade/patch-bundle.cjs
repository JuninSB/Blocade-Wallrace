const fs = require('node:fs');
const cp = require('node:child_process');
const crypto = require('node:crypto');
const path = require('node:path');

if (process.argv.length !== 5) {
    console.error('Usage: node patch-bundle.cjs HERMES_DECOMP INPUT_BUNDLE OUTPUT_BUNDLE');
    process.exit(2);
}
const [, , tool, input, output] = process.argv;
const folder = path.dirname(output);
const urlBundle = path.join(folder, 'wallrace-with-url.bundle');
const assembly = path.join(folder, 'wallrace-effect.hasm');
const oldDebug = '[game] learned bot failed, Kof plays this move';
const url = 'http://127.0.0.1:37461/';
const hash = crypto.createHash('sha256').update(fs.readFileSync(input)).digest('hex');
const expected = 'b8e20243c379130af4ebff0572efb9bce52d51d12694befb12d2c921e5b48323';
if (hash !== expected) throw new Error('Bundle diferente da versão analisada: ' + hash);
function run(args) {
    cp.execFileSync(tool, args, { stdio: 'inherit' });
}
run(['patch-string', input, '--old', oldDebug, '--new', url, '-o', urlBundle]);
const raw = cp.execFileSync(tool, ['disasm', '--function', '38693', input], { encoding: 'utf8' });
let original = raw.replace(/^;.*\n/gm, '').trim();
original = original.replace(/^Ret r1$/gm, 'JmpLong L90000');
let code = fs.readFileSync(path.join(__dirname, 'autoplay-template.hasm'), 'utf8').trim();
code = code.replace(/^LoadParam r5, 1\n/, '');
code = code.replace(/\bL(\d+)\b/g, (_, n) => 'L' + (100000 + Number(n)));
code = code.replace('LoadConstString r6, "http://127.0.0.1:37461/"',
    'LoadConstStringLongIndex r6, "http://127.0.0.1:37461/"');
const substitutions = [
    [/TryGetById r6, r4, \d+, "inflight"/g, 'LoadFromEnvironment r6, r11, 2'],
    [/PutByIdLoose r4, r3, \d+, "inflight"/g, 'StoreNPToEnvironment r11, 2, r3'],
    [/PutByIdLoose r4, r2, \d+, "inflight"/g, 'StoreNPToEnvironment r11, 2, r2'],
    [/TryGetById r4, r4, \d+, "alive"/g, 'LoadFromEnvironment r4, r11, 0'],
    [/TryGetById r6, r4, \d+, "alive"/g, 'LoadFromEnvironment r6, r11, 0'],
    [/PutByIdLoose r4, r2, \d+, "alive"/g, 'StoreNPToEnvironment r11, 0, r2'],
    [/PutByIdLoose r4, r6, \d+, "intervalId"/g, 'StoreToEnvironment r11, 1, r6'],
    [/TryGetById r4, r4, \d+, "intervalId"/g, 'LoadFromEnvironment r4, r11, 1'],
    [/TryGetById r6, r4, \d+, "viewRef"/g, 'LoadFromEnvironment r6, r12, 35'],
    [/TryGetById r5, r4, \d+, "viewRef"/g, 'LoadFromEnvironment r5, r12, 35'],
    [/TryGetById r9, r4, \d+, "seat"/g, 'LoadFromEnvironment r9, r12, 1'],
    [/TryGetById r6, r4, \d+, "seat"/g, 'LoadFromEnvironment r6, r12, 1'],
    [/GetByIdShort r7, r4, \d+, "effect"/g, 'CreateClosure r7, r11, 38693'],
    [/GetByIdShort r6, r4, \d+, "effect"/g, 'CreateClosure r6, r11, 38693'],
    [/TryGetById r4, r4, \d+, "submit"/g, 'LoadFromEnvironment r4, r12, 91'],
];
for (const [pattern, replacement] of substitutions) {
    if (!pattern.test(code)) throw new Error('Padrão ausente: ' + pattern);
    code = code.replace(pattern, replacement);
}
code = code.replace(/^(GetByIdShort|GetById|TryGetById) (r\d+), (r\d+), (\d+), "([^"]+)"$/gm,
    (_, op, dest, source, cache, name) => {
        const wide = op === 'GetByIdShort' && ['display', 'pending', 'bind', 'parse', 'winner'].includes(name);
        return (wide ? 'GetById' : op) + ' ' + dest + ', ' + source + ', ' + (+cache + 9) + ', "' + name + '"';
    });
let result = [
    'LoadParam r5, 1',
    'LoadConstUndefined r2',
    'StrictEq r2, r5, r2',
    'JmpFalseLong L90001, r2',
    original,
    'L90000:',
    'LoadConstUndefined r5',
    'GetParentEnvironment r12, 0',
    'CreateFunctionEnvironment r11, 3',
    'LoadConstTrue r2',
    'StoreNPToEnvironment r11, 0, r2',
    'LoadConstFalse r2',
    'StoreNPToEnvironment r11, 2, r2',
    'JmpLong L90002',
    'L90001:',
    'GetParentEnvironment r11, 0',
    'GetParentEnvironment r12, 1',
    'L90002:',
    code,
    '',
].join('\n');
// The assembler treats numeric label names as absolute offsets. Resolve labels
// after widening branches so inserted instructions cannot invalidate jumps.
// Operand widths are derived from hermes-decomp 0.2.2 Bytecode99.json.
const sizes = require('./hasm-sizes.json');
let lines = result.split('\n').map(line => {
    const match = line.match(/^(J\w+)(\s.*)$/);
    if (match && !match[1].endsWith('Long') && sizes[match[1] + 'Long'])
        return match[1] + 'Long' + match[2];
    return line;
});
const offsets = new Map();
let offset = 0;
for (const line of lines) {
    const label = line.match(/^(L\d+):$/);
    if (label) offsets.set(label[1], offset);
    else if (line.trim()) {
        const name = line.trim().split(/\s/, 1)[0];
        if (!sizes[name]) throw new Error('Opcode desconhecido: ' + name);
        offset += sizes[name];
    }
}
lines = lines.map(line => line.replace(/\bL\d+\b/g, label => {
    if (!offsets.has(label)) throw new Error('Rótulo ausente: ' + label);
    return 'L' + offsets.get(label);
}));
result = lines.join('\n');
fs.writeFileSync(assembly, result);
run(['asm', '--function', '38693', '-o', output, urlBundle, assembly]);
const bundle = fs.readFileSync(output);
const entry = 128 + 38693 * 12;
const first = bundle.readUInt32LE(entry);
const second = bundle.readUInt32LE(entry + 4);
if (!(bundle[entry + 11] & 0x20)) throw new Error('Cabeçalho Hermes inesperado');
const large = (first & 0xffffff) + (((second >>> 14) & 255) * 0x1000000);
if (bundle.readUInt32LE(large + 4) !== 1 || bundle.readUInt32LE(large + 28) !== 19)
    throw new Error('Metadados Hermes inesperados');
bundle.writeUInt32LE(2, large + 4);
// Keep the original register classifications. The existing effect stores
// object references in r2 and r3, so those registers must remain pointer-capable.
bundle.writeUInt32LE(1, large + 24);
bundle.writeUInt32LE(24, large + 28);
bundle[large + 32] = 33;
const footer = bundle.length - 20;
crypto.createHash('sha1').update(bundle.subarray(0, footer)).digest().copy(bundle, footer);
fs.writeFileSync(output, bundle);
