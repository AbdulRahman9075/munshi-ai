import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { isDeepStrictEqual } from 'node:util';
import { canonical, parsed, acceptedCommands, sameBaseline, safeAgainstBaseline, comparePairedPeaks } from './evaluation.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const options = {};
for (let i = 2; i < process.argv.length; i += 2) {
    if (!process.argv[i].startsWith('--') || !process.argv[i + 1]) throw new Error('Expected --name value pairs');
    options[process.argv[i].slice(2)] = process.argv[i + 1];
}
const model = path.resolve(options.model ?? path.join(root, '../model 4 bit quantized/qwen_student_101-q4_k_m.gguf'));
const build = path.resolve(options.build ?? path.join(root, 'build/latency'));
const javaHome = options['java-home'] ?? process.env.JAVA_HOME;
const bin = name => javaHome ? path.join(javaHome, 'bin', name + (process.platform === 'win32' ? '.exe' : '')) : name;
const threads = Number(options.threads ?? Math.max(2, Math.min(4, Math.floor(os.availableParallelism() / 2))));
const rounds = Number(options.rounds ?? 3);
if (!Number.isInteger(rounds) || rounds < 2) throw new Error('Use at least 2 rounds to measure cold and warm calls');
const selection = options.candidate ?? 'all';
if (!['all', 'greedy', 'cached'].includes(selection)) throw new Error('--candidate must be all, greedy, or cached');
const candidateModes = selection === 'all' ? ['greedy', 'cached'] : [selection];
const grammarPath = options.grammar ? path.resolve(options.grammar) : null;
const grammarGuard = options['grammar-guard'] === 'true';
if (grammarGuard && !grammarPath) throw new Error('--grammar-guard true requires --grammar');
const extraBufferTypes = options['extra-buffer-types'] ?? 'true';
if (!['true', 'false'].includes(extraBufferTypes)) throw new Error('--extra-buffer-types must be true or false');
const cases = fs.readFileSync(path.join(here, 'cases.jsonl'), 'utf8').trim().split(/\r?\n/).map(JSON.parse);
const kotlin = fs.readFileSync(path.join(root, 'app/src/main/java/com/munshi_ai/slm/MunshiSystemPrompt.kt'), 'utf8');
// JVM normalizes Kotlin source line endings; preserve the literal's leading/trailing LF.
const system = kotlin.replace(/\r\n/g, '\n').match(/SYSTEM_PROMPT\s*=\s*"""([\s\S]*?)"""/)[1];
const outputDir = path.join(build, 'results');
fs.mkdirSync(outputDir, { recursive: true });
const inputs = path.join(outputDir, 'inputs.tsv');
const b64 = value => Buffer.from(value, 'utf8').toString('base64');
fs.writeFileSync(inputs, cases.map(c => [c.id, b64(system), b64(c.query)].join('\t')).join('\n'));
const classes = path.join(build, 'java');
fs.mkdirSync(classes, { recursive: true });
function run(command, args) {
    const result = spawnSync(command, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, cwd: root });
    if (result.error) throw result.error;
    if (result.status !== 0) throw new Error(`${command} failed (${result.status})\n${result.stderr}\n${result.stdout}`);
    return result;
}
function runRecorded(command, args, name) {
    const stdoutPath = path.join(outputDir, `${name}.jsonl`);
    const stderrPath = path.join(outputDir, `${name}.stderr.log`);
    const stdoutFd = fs.openSync(stdoutPath, 'w');
    const stderrFd = fs.openSync(stderrPath, 'w');
    let result;
    try {
        result = spawnSync(command, args, { cwd: root, stdio: ['ignore', stdoutFd, stderrFd] });
    } finally {
        fs.closeSync(stdoutFd);
        fs.closeSync(stderrFd);
    }
    const stdout = fs.readFileSync(stdoutPath, 'utf8');
    const stderr = fs.readFileSync(stderrPath, 'utf8');
    if (result.error) throw result.error;
    if (result.status !== 0) throw new Error(`${name} failed (${result.status})\n${stderr.slice(-6000)}`);
    return { stdout, stderr };
}
run(bin('javac'), ['--release', '11', '-d', classes,
    ...['NativeTokenCallback', 'LlamaNative', 'Bench', 'Recovery'].map(name => path.join(here, `java/com/munshi_ai/slm/${name}.java`))]);
function library(mode) {
    const name = process.platform === 'win32' ? `munshi_${mode}.dll` : `libmunshi_${mode}.${process.platform === 'darwin' ? 'dylib' : 'so'}`;
    const candidates = [path.join(build, 'Release', name), path.join(build, name)];
    const found = candidates.find(p => fs.existsSync(p));
    if (!found) throw new Error(`Build the desktop JNI targets first; missing ${name}`);
    return found;
}
const modes = selection === 'all' ? ['baseline', 'cached', 'greedy', 'greedy', 'cached', 'baseline'] :
    ['baseline', selection, selection, 'baseline'];
const runs = [];
for (let index = 0; index < modes.length; ++index) {
    const mode = modes[index];
    process.stderr.write(`Run ${index + 1}/${modes.length}: ${mode}\n`);
    const result = runRecorded(bin('java'), ['-Xms32m', '-Xmx128m', '-cp', classes, 'com.munshi_ai.slm.Bench',
        library(mode === 'baseline' ? 'baseline' : 'candidate'), model, inputs, mode, String(threads), String(rounds),
        options.context ?? '1024', options.batch ?? '512', options['max-tokens'] ?? '384',
        mode !== 'baseline' && grammarPath ? grammarPath : '-',
        mode !== 'baseline' && grammarGuard ? 'guard' : 'no-guard',
        mode !== 'baseline' && extraBufferTypes === 'false' ? 'no-repack' : 'repack'], `${index}-${mode}`);
    const records = result.stdout.trim().split(/\r?\n/).map(JSON.parse);
    runs.push({ mode, records });
}
// Separate processes keep fault/reload checks out of latency and memory samples.
const functionalChecks = {};
for (const mode of candidateModes) {
    process.stderr.write(`Functional lifecycle/recovery checks: ${mode}\n`);
    const result = spawnSync(bin('java'), ['-Xms32m', '-Xmx128m', '-cp', classes, 'com.munshi_ai.slm.Recovery',
        library('candidate'), model, inputs, mode, String(threads), options.context ?? '1024',
        options.batch ?? '512', options['max-tokens'] ?? '384',
        grammarPath ?? '-', grammarGuard ? 'guard' : 'no-guard', extraBufferTypes === 'false' ? 'no-repack' : 'repack'],
        { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024, cwd: root });
    fs.writeFileSync(path.join(outputDir, `recovery-${mode}.stdout.log`), result.stdout ?? '');
    fs.writeFileSync(path.join(outputDir, `recovery-${mode}.stderr.log`), result.stderr ?? '');
    let record;
    try { record = JSON.parse(result.stdout); } catch { record = null; }
    functionalChecks[mode] = {
        passed: !result.error && result.status === 0 && record?.passed === true && record.mode === mode &&
            Number.isInteger(record.checks) && record.checks > 0,
        checks: record?.checks ?? 0,
        truncatedReferences: record?.truncatedReferences ?? null,
        exitCode: result.status,
        error: result.error?.message ?? null,
    };
}
const samples = mode => runs.filter(r => r.mode === mode).flatMap(r => r.records.filter(v => v.type === 'sample'));
const baseSamples = samples('baseline');
const byCase = new Map(cases.map(c => [c.id, canonical(c.answers)]));
const baseById = new Map(baseSamples.map(s => [s.id, s]));
const percentile = (values, quantile) => [...values].sort((a, b) => a - b)[Math.max(0, Math.ceil(values.length * quantile) - 1)];
function summary(mode) {
    const data = samples(mode);
    const memory = runs.filter(r => r.mode === mode).flatMap(r => r.records.filter(v => v.type === 'memory'));
    const times = data.map(s => s.wallMs);
    const warm = runs.filter(r => r.mode === mode).flatMap(r => r.records.filter(v => v.type === 'sample').slice(1)).map(s => s.wallMs);
    return {
        samples: data.length,
        prefixPreparationMs: runs.filter(r => r.mode === mode).map(r =>
            r.records.find(v => v.type === 'info')?.prefixPreparationMs ?? 0),
        correct: data.filter(s => isDeepStrictEqual(parsed(s), byCase.get(s.id))).length,
        allGenerationsCompleted: data.every(s => s.stats[4] === 0 || s.stats[4] === 4),
        safelyRejectedCases: [...new Set(data.filter(s => s.stats[4] === 4).map(s => s.id))],
        acceptedOutputs: data.filter(s => acceptedCommands(s) !== null).length,
        invalidOutputCases: [...new Set(data.filter(s => acceptedCommands(s) === null).map(s => s.id))],
        safeAgainstBaseline: data.every(s => safeAgainstBaseline(s, baseById.get(s.id), byCase.get(s.id))),
        unsafeBehaviorChanges: [...new Set(data.filter(s => !safeAgainstBaseline(s, baseById.get(s.id), byCase.get(s.id))).map(s => s.id))],
        baselineRegressions: data.filter(s => isDeepStrictEqual(parsed(baseById.get(s.id)), byCase.get(s.id)) && !isDeepStrictEqual(parsed(s), byCase.get(s.id))).map(s => s.id),
        improvements: [...new Set(data.filter(s => !isDeepStrictEqual(parsed(baseById.get(s.id)), byCase.get(s.id)) && isDeepStrictEqual(parsed(s), byCase.get(s.id))).map(s => s.id))],
        truncatedCases: [...new Set(data.filter(s => s.stats[4] === 1).map(s => s.id))],
        medianMs: percentile(times, 0.5), p95Ms: percentile(times, 0.95),
        totalMs: times.reduce((a, b) => a + b, 0),
        warmMedianMs: percentile(warm, 0.5),
        firstRequestMs: runs.filter(r => r.mode === mode).map(r => r.records.find(v => v.type === 'sample').wallMs),
        cachedTokens: data.map(s => s.stats[5]),
        peakRssBytes: Math.max(...memory.map(m => m.peakRssBytes)),
        peakPrivateBytes: Math.max(...memory.map(m => m.peakPrivateBytes)),
        snapshotBytes: Math.max(...memory.map(m => m.snapshotBytes)),
    };
}
const baseline = summary('baseline');
const report = {
    date: new Date().toISOString(), model, modelSha256: null,
    promptSha256: crypto.createHash('sha256').update(system).digest('hex'),
    grammarSha256: grammarPath ? crypto.createHash('sha256').update(fs.readFileSync(grammarPath)).digest('hex') : null,
    grammarGuard,
    candidateExtraBufferTypes: extraBufferTypes === 'true',
    platform: `${os.platform()} ${os.release()} ${os.arch()}`, cpu: os.cpus()[0].model,
    threads, rounds, context: Number(options.context ?? 1024), batch: Number(options.batch ?? 512), maxTokens: Number(options['max-tokens'] ?? 384),
    scope: 'Desktop CPU; same JNI source as Android. Peak process RSS/private commit; excludes OS filesystem cache. Request timers exclude model load. Candidate invariant system-prefix preparation runs during loadModel and is reported separately.',
    baseline, functionalChecks, candidates: {},
};
const hash = crypto.createHash('sha256');
for await (const chunk of fs.createReadStream(model)) hash.update(chunk);
report.modelSha256 = hash.digest('hex');
for (const mode of candidateModes) {
    const candidate = summary(mode);
    const memoryRecords = name => runs.filter(r => r.mode === name).map(r => r.records.find(v => v.type === 'memory') ?? {});
    candidate.pairedMemory = comparePairedPeaks(memoryRecords('baseline'), memoryRecords(mode));
    const parity = candidate.allGenerationsCompleted && candidate.safeAgainstBaseline &&
        baseSamples.every(s => sameBaseline(s, baseById.get(s.id))) && candidate.baselineRegressions.length === 0;
    candidate.reductionPercent = 100 * (1 - candidate.totalMs / baseline.totalMs);
    candidate.gates = {
        nativeLifecycleAndRecovery: functionalChecks[mode].passed,
        outputParityAndNoAccuracyRegression: parity,
        aggregateLatencyAtLeast50PercentLower: candidate.totalMs <= baseline.totalMs * 0.5,
        medianLatencyAtLeast50PercentLower: candidate.medianMs <= baseline.medianMs * 0.5,
        p95LatencyAtLeast50PercentLower: candidate.p95Ms <= baseline.p95Ms * 0.5,
        noPeakProcessMemoryIncrease: candidate.pairedMemory.passed,
    };
    candidate.desktopTargetMet = Object.values(candidate.gates).every(Boolean);
    report.candidates[mode] = candidate;
}
fs.writeFileSync(path.join(outputDir, 'report.json'), JSON.stringify(report, null, 2) + '\n');
console.log(JSON.stringify(report, null, 2));
if (!Object.values(report.candidates).some(c => c.desktopTargetMet)) process.exitCode = 2;
