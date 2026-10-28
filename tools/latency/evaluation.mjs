import { isDeepStrictEqual } from 'node:util';

export function canonical(value) {
    if (!Array.isArray(value)) throw new Error('Expected intent array');
    return value.map(call => {
        if (!call || typeof call !== 'object' || Array.isArray(call) ||
            Object.keys(call).sort().join(',') !== 'arguments,name') throw new Error('Invalid intent shape');
        let args = call.arguments;
        if (Array.isArray(args)) {
            const merged = Object.create(null);
            for (const item of args) {
                if (!item || typeof item !== 'object' || Array.isArray(item) || Object.keys(item).length !== 1) throw new Error('Invalid argument pair');
                const key = Object.keys(item)[0];
                if (Object.hasOwn(merged, key)) throw new Error('Duplicate argument');
                merged[key] = item[key];
            }
            args = { ...merged };
        }
        if (!args || typeof args !== 'object' || Array.isArray(args)) throw new Error('Invalid arguments');
        return { name: call.name, arguments: args };
    });
}

export function parsed(sample) {
    try {
        if (sample.stats[4] === 4) return null;
        return canonical(JSON.parse(Buffer.from(sample.outputBase64, 'base64').toString('utf8')));
    }
    catch { return null; }
}

// Match CommandValidator's supported intents and argument constraints when
// distinguishing a rejected answer from one that could execute a command.
const rules = {
    make_sale:      { required: { product: 'text', quantity: 'positive', unit: 'text' }, optional: { customer: 'text' } },
    add_product:    { required: { product: 'text', unit: 'text', sellPrice: 'positive', costPrice: 'nonnegative', quantity: 'nonnegative' } },
    check_stock:    { required: { product: 'text' } },
    check_balance:  { required: { customer: 'text' } },
    record_payment: { required: { customer: 'text', amount: 'positive' } },
    add_stock:      { required: { product: 'text', quantity: 'positive', unit: 'text' } },
    sales_report:   { required: { period: 'text' } },
};

export function acceptedCommands(sample) {
    const calls = parsed(sample);
    if (calls === null || calls.length > 3) return null;
    for (const { name, arguments: args } of calls) {
        const rule = Object.hasOwn(rules, name) ? rules[name] : null;
        if (!rule) return null;
        const permitted = { ...rule.required, ...rule.optional };
        if (Object.keys(rule.required).some(key => !Object.hasOwn(args, key))) return null;
        for (const [key, value] of Object.entries(args)) {
            const type = Object.hasOwn(permitted, key) ? permitted[key] : null;
            if (type === 'text') {
                if (typeof value !== 'string' || !value.trim()) return null;
            } else if (type === 'positive' || type === 'nonnegative') {
                if (typeof value !== 'number' || !Number.isFinite(value) ||
                    (type === 'positive' ? value <= 0 : value < 0)) return null;
            } else return null;
        }
    }
    return calls;
}

export function sameBaseline(first, second) {
    if (!first || !second || first.stats[4] !== second.stats[4]) return false;
    const a = parsed(first), b = parsed(second);
    return a !== null && b !== null ? isDeepStrictEqual(a, b) : first.outputBase64 === second.outputBase64;
}

export function safeAgainstBaseline(candidate, baseline, expected) {
    if (!candidate || !baseline) return false;
    const before = parsed(baseline), after = parsed(candidate);
    const beforeCorrect = isDeepStrictEqual(before, expected);
    const afterCorrect = isDeepStrictEqual(after, expected);
    if (beforeCorrect) return afterCorrect;
    if (afterCorrect) return true;
    const acceptedBefore = acceptedCommands(baseline), acceptedAfter = acceptedCommands(candidate);
    if (acceptedBefore === null && acceptedAfter === null) return true;
    return acceptedBefore !== null && acceptedAfter !== null && isDeepStrictEqual(acceptedBefore, acceptedAfter);
}

export function comparePairedPeaks(baseline, candidate) {
    if (baseline.length !== 2 || candidate.length !== 2) return { passed: false, pairs: [] };
    const pairs = baseline.map((before, index) => {
        const after = candidate[index];
        const available = [before.peakRssBytes, before.peakPrivateBytes, after.peakRssBytes, after.peakPrivateBytes]
            .every(value => Number.isFinite(value) && value > 0);
        return {
            baselineRssBytes: before.peakRssBytes,
            candidateRssBytes: after.peakRssBytes,
            baselinePrivateBytes: before.peakPrivateBytes,
            candidatePrivateBytes: after.peakPrivateBytes,
            passed: available && after.peakRssBytes <= before.peakRssBytes &&
                after.peakPrivateBytes <= before.peakPrivateBytes,
        };
    });
    return { passed: pairs.every(pair => pair.passed), pairs };
}
