import { test } from 'node:test';
import assert from 'node:assert/strict';
import { canonical, parsed, acceptedCommands, safeAgainstBaseline, sameBaseline, comparePairedPeaks } from './evaluation.mjs';

const sample = (text, status = 0) => ({ outputBase64: Buffer.from(text).toString('base64'), stats: [0, 0, 0, 0, status] });
const good = sample('[{"name":"record_payment","arguments":{"customer":"Ali","amount":100}}]');
const same = sample('[{"name":"record_payment","arguments":[{"amount":100},{"customer":"Ali"}]}]');
const wrong = sample('[{"name":"record_payment","arguments":{"customer":"Ali","amount":50}}]');
const missing = sample('[{"name":"record_payment","arguments":{"customer":"Ali"}}]');
const broken = sample('[{"name":');
const expected = parsed(good);

test('no correct baseline command can be lost', () => {
    assert.equal(safeAgainstBaseline(same, good, expected), true);
    assert.equal(safeAgainstBaseline(wrong, good, expected), false);
    assert.equal(safeAgainstBaseline(missing, good, expected), false);
});
test('a rejected answer cannot turn into an incorrect executable action', () => {
    assert.equal(acceptedCommands(missing), null);
    assert.equal(safeAgainstBaseline(wrong, missing, expected), false);
    assert.equal(safeAgainstBaseline(good, missing, expected), true);
    assert.equal(safeAgainstBaseline(broken, missing, expected), true);
    const guardedCompletePrefix = sample(Buffer.from(good.outputBase64, 'base64').toString(), 4);
    assert.equal(acceptedCommands(guardedCompletePrefix), null);
    assert.equal(safeAgainstBaseline(guardedCompletePrefix, good, expected), false);
});
test('an existing incorrect executable action cannot silently change', () => {
    const different = sample('[{"name":"record_payment","arguments":{"customer":"Sara","amount":50}}]');
    assert.equal(safeAgainstBaseline(wrong, wrong, expected), true);
    assert.equal(safeAgainstBaseline(different, wrong, expected), false);
    assert.equal(safeAgainstBaseline(good, wrong, expected), true);
});
test('validator constraints cover required fields, types and command count', () => {
    assert.notEqual(acceptedCommands(good), null);
    assert.equal(acceptedCommands(sample('[{"name":"record_payment","arguments":{"customer":"Ali","amount":"100"}}]')), null);
    assert.equal(acceptedCommands(sample('[{"name":"record_payment","arguments":{"customer":"Ali","amount":0}}]')), null);
    assert.equal(acceptedCommands(sample('[{"name":"check_stock","arguments":{"product":"x","unit":"kg"}}]')), null);
    assert.equal(acceptedCommands(sample('[{"name":"check_stock","arguments":{"product":"x"}},{"name":"check_stock","arguments":{"product":"x"}},{"name":"check_stock","arguments":{"product":"x"}},{"name":"check_stock","arguments":{"product":"x"}}]')), null);
    assert.deepEqual(acceptedCommands(sample('[]')), []);
});
test('baseline stability includes finish status and invalid output bytes', () => {
    assert.equal(sameBaseline(good, same), true);
    assert.equal(sameBaseline(good, sample(Buffer.from(good.outputBase64, 'base64').toString(), 1)), false);
    assert.equal(sameBaseline(broken, sample('[{"name":x')), false);
    assert.throws(() => canonical([{ name: 'x', arguments: [{ x: 1 }, { x: 2 }] }]));
});
test('memory must not rise in either matched comparison', () => {
    const baseline = [{ peakRssBytes: 100, peakPrivateBytes: 300 }, { peakRssBytes: 200, peakPrivateBytes: 300 }];
    const candidate = [{ peakRssBytes: 101, peakPrivateBytes: 200 }, { peakRssBytes: 150, peakPrivateBytes: 200 }];
    assert.equal(comparePairedPeaks(baseline, candidate).passed, false);
    candidate[0].peakRssBytes = 100;
    assert.equal(comparePairedPeaks(baseline, candidate).passed, true);
    candidate[1].peakPrivateBytes = -1;
    assert.equal(comparePairedPeaks(baseline, candidate).passed, false);
});
