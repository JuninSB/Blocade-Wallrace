const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const cp = require('node:child_process');
const crypto = require('node:crypto');

if (process.argv.length !== 6) {
    console.error('Usage: node test-hermes.cjs HERMESC HERMES_DECOMP HERMES_VM ORIGINAL_BUNDLE');
    process.exit(2);
}
const [, , compiler, decomp, vm, original] = process.argv;
const root = path.join(__dirname, '..');
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'wallrace-hermes-test-'));
const sizes = require('../hasm-sizes.json');
function run(cmd, args, options = {}) {
    return cp.execFileSync(cmd, args, { encoding: 'utf8', ...options });
}
function configureFixtureHeader(filename, id) {
    const bytes = fs.readFileSync(filename);
    const header = 128 + id * 12;
    if (bytes[header + 11] & 0x20) throw new Error('Unexpected large fixture header');
    const w1 = bytes.readUInt32LE(header), w2 = bytes.readUInt32LE(header + 4);
    bytes.writeUInt32LE(((w1 & ~(31 << 25)) | (2 << 25)) >>> 0, header);
    bytes.writeUInt32LE(((w2 & ((1 << 22) - 1)) | (1 << 22) | (1 << 27)) >>> 0, header + 4);
    bytes[header + 8] = 24;
    bytes[header + 9] = 33;
    crypto.createHash('sha1').update(bytes.subarray(0, bytes.length - 20)).digest().copy(bytes, bytes.length - 20);
    fs.writeFileSync(filename, bytes);
}
try {
    const version = run(vm, ['-version']);
    if (!version.includes('Virtual Machine') || !/HBC bytecode version:\s*99\b/.test(version))
        throw new Error('A Hermes v99 virtual machine is required');
    const reference = path.join(work, 'reference.hbc');
    run(compiler, ['-O', '-emit-binary', '-out', reference, path.join(root, 'autoplay-reference.js')]);
    const emitted = run(decomp, ['disasm', '--function', '1', reference]).trim();
    const template = fs.readFileSync(path.join(root, 'autoplay-template.hasm'), 'utf8').trim();
    if (emitted !== template) throw new Error('Hermes template does not match the reference source');
    run(process.execPath, [path.join(root, 'patch-bundle.cjs'), decomp, original, path.join(work, 'game.bundle')]);
    const input = path.join(work, 'fixture.hbc');
    run(compiler, ['-O', '-emit-binary', '-out', input, path.join(__dirname, 'fixture.js')]);
    const functions = JSON.parse(run(decomp, ['dump', '--kind', 'functions', '--json', input]));
    const effects = functions.filter(item => item.name === 'effect');
    if (effects.length !== 1) throw new Error('Fixture effect function is ambiguous');
    const id = effects[0].id;
    const setup = functions.find(item => item.name === 'setup');
    const setupCode = run(decomp, ['disasm', '--function', String(setup.id), input]);
    for (const line of ['StoreToEnvironment r3, 0, r1', 'StoreToEnvironment r3, 1, r2',
                        'StoreToEnvironment r3, 2, r1']) {
        if (!setupCode.includes(line)) throw new Error('Fixture closure layout changed');
    }
    let lines = fs.readFileSync(path.join(work, 'wallrace-effect.hasm'), 'utf8').split('\n');
    const start = lines.findIndex((line, i) => /^L\d+:$/.test(line) &&
        lines[i + 1] === 'LoadConstUndefined r5' && lines[i + 2] === 'GetParentEnvironment r12, 0');
    if (start < 0) throw new Error('Patched effect prologue not found');
    lines = [...lines.slice(0, 4), ...lines.slice(start)];
    lines = lines.map(line => line
        .replace(/CreateClosure (r\d+), r11, 38693$/, 'CreateClosure $1, r11, ' + id)
        .replace(/LoadFromEnvironment (r\d+), r12, (35|1|91)$/,
            (_, register, slot) => 'LoadFromEnvironment ' + register + ', r12, ' + ({35: 1, 1: 0, 91: 2}[slot])));
    let offset = 0;
    const labels = new Map();
    for (const line of lines) {
        const label = line.match(/^(L\d+):$/);
        if (label) labels.set(label[1], offset);
        else if (line.trim()) {
            const op = line.trim().split(/\s/, 1)[0];
            if (!sizes[op]) throw new Error('Unknown opcode ' + op);
            offset += sizes[op];
        }
    }
    lines = lines.map(line => line.replace(/\bL\d+\b/g, label => {
        if (!labels.has(label)) throw new Error('Missing label ' + label);
        return 'L' + labels.get(label);
    }));
    const asm = path.join(work, 'fixture.hasm');
    fs.writeFileSync(asm, lines.join('\n'));
    const patched = path.join(work, 'fixture-patched.hbc');
    run(decomp, ['asm', '--function', String(id), '-o', patched, input, asm]);
    configureFixtureHeader(patched, id);
    const result = run(vm, ['-b', patched]).trim();
    if (result !== 'sent:move|clear:7') throw new Error('Unexpected Hermes result: ' + result);

    // Keep the original effect body and its exact 92-slot parent environment.
    let source = fs.readFileSync(path.join(__dirname, 'fixture.js'), 'utf8');
    const begin = source.indexOf('function setup(seat) {');
    const end = source.indexOf('\nvar h = setup(0);', begin);
    if (begin < 0 || end < 0) throw new Error('Fixture setup not found');
    const declarations = Array.from({length: 92}, (_, i) => `  let c${i} = slots[${i}];`).join('\n');
    const captures = Array.from({length: 92}, (_, i) => `c${i}`).join(',');
    const fullSetup = `function setup(seat) {
  let state={status:'active',pending:null,display:{turn:0,players:[],walls:[]}};
  let ref={current:state};
  let submit=function(action){output.push('sent:'+action.type)};
  let slots=Array(92).fill(null);
  slots[1]=seat;slots[2]=true;slots[4]=state;slots[35]=ref;
  slots[37]={current:[]};slots[88]=true;slots[91]=submit;
${declarations}
  function keep(){return [${captures}];}
  globalThis.keep=keep;
  function effect(value){return [c35,c1,c91,value];}
  return {effect:effect,ref:ref};
}`;
    source = source.slice(0, begin) + fullSetup + source.slice(end);
    source = source.replace("'status', 'state', 'active', 'pending', 'headers'",
        "'status', 'state', 'active', 'pending', 'headers', 'premoveDecision', 'kind', 'fire', 'cut', 'at', 'reason', 'rest', 'length', 'to'");
    const fullSource = path.join(work, 'full-fixture.js');
    const fullInput = path.join(work, 'full-fixture.hbc');
    fs.writeFileSync(fullSource, source);
    run(compiler, ['-O', '-emit-binary', '-out', fullInput, fullSource]);
    const fullFunctions = JSON.parse(run(decomp, ['dump', '--kind', 'functions', '--json', fullInput]));
    const fullEffects = fullFunctions.filter(item => item.name === 'effect');
    const fullSetupFunction = fullFunctions.find(item => item.name === 'setup');
    if (fullEffects.length !== 1 || !fullSetupFunction) throw new Error('Full fixture functions are ambiguous');
    const fullSetupCode = run(decomp, ['disasm', '--function', String(fullSetupFunction.id), fullInput]);
    if (!fullSetupCode.includes('CreateFunctionEnvironment r5, 92'))
        throw new Error('Full fixture closure layout changed');
    let fullAssembly = fs.readFileSync(path.join(work, 'wallrace-effect.hasm'), 'utf8');
    fullAssembly = fullAssembly.replace(/CreateClosure (r\d+), r11, 38693/g,
        (_, register) => `CreateClosure ${register}, r11, ${fullEffects[0].id}`);
    const fullAsm = path.join(work, 'full-fixture.hasm');
    const fullPatched = path.join(work, 'full-fixture-patched.hbc');
    fs.writeFileSync(fullAsm, fullAssembly);
    run(decomp, ['asm', '--function', String(fullEffects[0].id), '-o', fullPatched, fullInput, fullAsm]);
    configureFixtureHeader(fullPatched, fullEffects[0].id);
    const fullResult = run(vm, ['-b', fullPatched]).trim();
    if (fullResult !== 'sent:move|clear:7') throw new Error('Unexpected full effect result: ' + fullResult);
    console.log('Hermes v99 executou o patch, rejeitou estado antigo e cancelou a resposta após saída.');
} finally {
    fs.rmSync(work, { recursive: true, force: true });
}
