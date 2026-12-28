import assert from 'node:assert/strict';
import test from 'node:test';
import { checkReleaseCoverage, releaseTargets, verifyWebsiteChartFrame, verifyWebsiteChartRoute, isTranscriptEdgeCandidate } from '../lib/hermes-release-coverage.mjs';

const repository = 'https://github.com/guoshengliang-coder/hermes-remote';
const main = 'a'.repeat(40);
const merged = 'b'.repeat(40);
const previous = 'c'.repeat(40);
const first = { itemKey: 'HG-259', developmentEventId: 'one', requiredArtifacts: ['android', 'web'] };
const second = { ...first, developmentEventId: 'two', requiredArtifacts: ['unknown'] };
const evaluate = (candidates, artifacts, resolveIntegration = async () => ({ repository, branch: 'main', commit: merged })) =>
  checkReleaseCoverage({ snapshot: { candidates }, artifacts, repository, targetHead: main, resolveIntegration,
    contains: async (descendant, ancestor) => descendant === main || descendant === ancestor });

test('requires both artifact source commits to contain the candidate merge', async () => {
  const android = { sourceCommit: main };
  const partial = await evaluate([first], { android, web: { sourceCommit: previous } });
  assert.equal(partial.ready, false);
  assert.deepEqual(partial.results[0].checks.map(check => check.covered), [true, false]);
  assert.equal((await evaluate([first], { android, web: android })).ready, true);
});

test('preserves every delivery and fails closed for unknown targets or unverified merges', async () => {
  const result = await evaluate([first, second], {}, async () => null);
  assert.equal(result.ready, false);
  assert.deepEqual(result.results.map(entry => entry.identity), ['HG-259:one', 'HG-259:two']);
  assert.match(result.results[0].reason, /integration/);
  assert.match(result.results[1].reason, /Unsupported/);
  assert.throws(() => releaseTargets(['androidApp', 'android']), /duplicate/);
});

test('requires distinct website source coverage', async () => {
  const candidate = { ...first, requiredArtifacts: ['web', 'website'] };
  const web = { sourceCommit: main };
  assert.equal((await evaluate([candidate], { web })).ready, false);
  assert.equal((await evaluate([candidate], { web, website: web })).ready, true);
});

test('checks website chart bytes and sandbox policy', () => {
  const body = Buffer.from('<html></html>');
  const policy = "sandbox allow-scripts; default-src 'none'; frame-ancestors 'self'";
  const header = 'Content-Security-Policy: ' + policy;
  verifyWebsiteChartFrame(header, body, body, policy);
  assert.throws(() => verifyWebsiteChartFrame(header, Buffer.from('old'), body, policy));
  assert.throws(() => verifyWebsiteChartFrame(header + '; script-src *', body, body, policy));
  assert.throws(() => verifyWebsiteChartFrame('', body, body, policy));
});

test('requires a live chart route and scopes website coverage to PR 827', () => {
  const response = 'HTTP/2 404\r\nReferrer-Policy: no-referrer\r\nCache-Control: private, no-store\r\n';
  const body = JSON.stringify({ error: { code: 'HR-SNAPSHOT-005' } });
  verifyWebsiteChartRoute(response, body);
  assert.throws(() => verifyWebsiteChartRoute(response, '{}'));
  assert.throws(() => verifyWebsiteChartRoute('HTTP/2 404\r\n'));
  assert.throws(() => verifyWebsiteChartRoute(response.replace('404', '200'), body));
  for (const number of [827, 828]) {
    assert.equal(isTranscriptEdgeCandidate({ completion: { kind: 'github', url: repository + '/pull/' + number } }, repository), number === 827);
  }
});

test('post-merge readiness verifies both the chosen head and real merge on live main', async () => {
  const { verifyPullRequestState } = await import('../lib/hermes-release-tools.mjs');
  const calls = [];
  const mergedPr = { state: 'MERGED', mergeCommit: { oid: merged } };
  const options = { expectedHead: previous, base: main, git: (...args) => calls.push(args) };
  verifyPullRequestState(mergedPr, options);
  assert.deepEqual(calls, [
    ['merge-base', '--is-ancestor', merged, main],
    ['merge-base', '--is-ancestor', previous, merged],
  ]);
  assert.throws(() => verifyPullRequestState(mergedPr, { ...options, git: () => { throw new Error('wrong history'); } }), /wrong history/);
  assert.throws(() => verifyPullRequestState(mergedPr, { ...options, reference: { commit: main } }), /does not match/);
});

test('Android alone cannot cover a separate macOS delivery', async () => {
  const desktop = { kind: 'delivery', deliveryId: 'd76929ef-cf46-4ee2-95f4-dfec07ecc65e',
    expectedRevision: 'f'.repeat(64), requiredArtifacts: ['macosApp'] };
  const rows = [{ ...first, requiredArtifacts: ['android'] }, desktop];
  const android = { sourceCommit: main };
  assert.equal((await evaluate(rows, { android })).ready, false);
  assert.equal((await evaluate(rows, { android, macosApp: { sourceCommit: previous } })).ready, false);
  assert.equal((await evaluate(rows, { android, macosApp: android })).ready, true);
});

test('internal publication pins the verified DMG, approved version and current source', async () => {
  const { desktopPublication } = await import('../lib/hermes-release-coverage.mjs');
  const config = { receipt: '/receipt', dmg: '/dmg', compatibility: '/evidence', 'notes-file': '/notes',
    'evidence-dir': '/output', 'ssh-target': 'tester@example.test' };
  const receipt = { sourceCommit: main, stage: 'internal-test-package-verified', version: '0.2.55', sha256: 'a'.repeat(64) };
  const args = desktopPublication(config, receipt, main, receipt.version);
  assert.equal(args[0], 'website/scripts/publish-desktop-internal.mjs');
  assert.equal(args[args.indexOf('--expected-sha256') + 1], receipt.sha256);
  for (const change of [{ sourceCommit: previous }, { stage: 'legacy' }, { version: '0.2.54' }, { sha256: '' }])
    assert.throws(() => desktopPublication(config, { ...receipt, ...change }, main, receipt.version));
  assert.throws(() => desktopPublication({ ...config, help: true }, receipt, main, receipt.version));
});

test('publication failures are bilingual and do not echo operator input', async () => {
  const { spawnSync } = await import('node:child_process');
  const result = spawnSync(process.execPath, ['scripts/hermes-release-publish.mjs', '--private-example'], { encoding: 'utf8' });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /HR-RELEASE-009 发布检查.*Release incomplete.*Retryable/);
  assert.doesNotMatch(result.stderr, /private-example/);
});

test('a Gateway delivery requires the actual Gateway source alongside both clients', async () => {
  const rows = [{ ...first, requiredArtifacts: ['androidApp', 'gateway', 'web'] }];
  const source = { sourceCommit: main };
  const clients = { android: source, web: source };
  assert.equal((await evaluate(rows, clients)).ready, false);
  assert.equal((await evaluate(rows, { ...clients, gateway: { sourceCommit: previous } })).ready, false);
  assert.equal((await evaluate(rows, { ...clients, gateway: source })).ready, true);
});

test('Gateway publication checks exact source, version, active bundle and public version', async () => {
  const { gatewaySource, verifyActiveGateway } = await import('../lib/hermes-release-coverage.mjs');
  const bundle = { schemaVersion: 3, sourceCommit: main, serverVersion: '0.4.46', archiveSha256: '1'.repeat(64) };
  assert.deepEqual(gatewaySource(bundle, main, '0.4.46'), { sourceCommit: main });
  assert.throws(() => gatewaySource(bundle, previous, '0.4.46'));
  assert.throws(() => gatewaySource(bundle, main, '0.4.45'));
  verifyActiveGateway({ ...bundle, archivePath: '/local' }, bundle, '0.4.46');
  assert.throws(() => verifyActiveGateway(bundle, { ...bundle, archiveSha256: '2'.repeat(64) }, '0.4.46'));
  assert.throws(() => verifyActiveGateway(bundle, bundle, '0.4.45'));
});

test('clients wait for the Gateway and a failed Web check stops Android', async () => {
  const { publishClients } = await import('../lib/hermes-release-coverage.mjs');
  const calls = [];
  const steps = { gateway: () => calls.push('gateway'), web: () => calls.push('web'), android: () => calls.push('android') };
  publishClients(steps);
  assert.deepEqual(calls.splice(0), ['gateway', 'web', 'gateway', 'android']);
  assert.throws(() => publishClients({ ...steps, web: () => { throw new Error('public mismatch'); } }));
  assert.deepEqual(calls.splice(0), ['gateway']);
  assert.throws(() => publishClients({ ...steps, gateway: () => { throw new Error('inactive'); } }));
  assert.deepEqual(calls, []);
  publishClients({ ...steps, gateway: undefined });
  assert.deepEqual(calls, ['android', 'web']);
});
