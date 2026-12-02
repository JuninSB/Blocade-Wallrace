const fs = require('node:fs');

if (process.argv.length !== 3) {
    console.error('Usage: node validate-session.cjs ANDROID_ARM64_SESSION');
    process.exit(2);
}
const bytes = fs.readFileSync(process.argv[2]);
function fail(message) { throw new Error('Executável da engine inválido: ' + message); }
function number64(offset) {
    const value = bytes.readBigUInt64LE(offset);
    if (value > BigInt(Number.MAX_SAFE_INTEGER)) fail('campo ELF fora do intervalo');
    return Number(value);
}
if (bytes.length < 64 || bytes.readUInt32LE(0) !== 0x464c457f ||
        bytes[4] !== 2 || bytes[5] !== 1 || bytes.readUInt16LE(16) !== 3 ||
        bytes.readUInt16LE(18) !== 183 || number64(24) === 0) {
    fail('é necessário um executável PIE ELF64 ARM64');
}
const offset = number64(32);
const entrySize = bytes.readUInt16LE(54);
const count = bytes.readUInt16LE(56);
if (entrySize < 56 || count === 0 || offset > bytes.length ||
        count > Math.floor((bytes.length - offset) / entrySize)) {
    fail('tabela de segmentos inválida');
}
let interpreter = false;
let loadSegments = 0;
for (let i = 0; i < count; i++) {
    const entry = offset + i * entrySize;
    const type = bytes.readUInt32LE(entry);
    const fileOffset = number64(entry + 8);
    const fileSize = number64(entry + 32);
    if (fileOffset > bytes.length || fileSize > bytes.length - fileOffset)
        fail('segmento fora do arquivo');
    if (type === 3) {
        const name = bytes.subarray(fileOffset, fileOffset + fileSize).toString('utf8').replace(/\0+$/, '');
        interpreter = name === '/system/bin/linker64';
    }
    if (type === 1) {
        const virtualAddress = number64(entry + 16);
        const alignment = number64(entry + 48);
        if (alignment < 16384 || fileOffset % 16384 !== virtualAddress % 16384)
            fail('segmentos sem alinhamento de página de 16 KiB');
        loadSegments++;
    }
}
if (!interpreter || loadSegments === 0) fail('interpretador Android ou segmentos ausentes');
console.log('Executável Android ARM64 validado.');
