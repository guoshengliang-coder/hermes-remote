import { isDeepStrictEqual } from 'node:util';
import { candidateIdentity } from './missiongo-release-snapshot.mjs';

const sha = /^[0-9a-f]{40}$/;
const publishers = new Map([['android', 'android'], ['androidApp', 'android'], ['web', 'web'], ['website', 'website'], ['gateway', 'gateway'], ['macosApp', 'macosApp']]);

// loadBundleManifest has already validated the schema and the local archive hash.
export function gatewaySource(bundle, head, version) {
  if (bundle.schemaVersion !== 3 || bundle.sourceCommit !== head || bundle.serverVersion !== version) {
    throw new Error('Gateway bundle differs from the release checkout');
  }
  return { sourceCommit: bundle.sourceCommit };
}

export function verifyActiveGateway({ archivePath, ...expected }, active, publicVersion) {
  if (!isDeepStrictEqual(expected, active) || publicVersion !== expected.serverVersion) {
    throw new Error('Gateway publication has not been verified');
  }
}

export function verifyWebsiteChartFrame(headers, actual, expected, expectedPolicy) {
  const policies = headers.split(/\r?\n/)
    .filter(line => /^content-security-policy:/i.test(line))
    .map(line => line.slice(line.indexOf(':') + 1).trim());
  if (!actual.equals(expected) || !expectedPolicy || !isDeepStrictEqual(policies, [expectedPolicy])) {
    throw new Error('Public website chart frame differs from the reviewed release');
  }
}

export function verifyWebsiteChartRoute(headers, body) {
  if (!/^HTTP\/\S+ 404(?: |\r?$)/m.test(headers) ||
      !/^Referrer-Policy: no-referrer\r?$/im.test(headers) ||
      !/^Cache-Control: private, no-store\r?$/im.test(headers) ||
      JSON.parse(body)?.error?.code !== 'HR-SNAPSHOT-005') {
    throw new Error('Public website chart route is not active with its privacy headers');
  }
}

export function isTranscriptEdgeCandidate(candidate, repository) {
  const ref = candidate.completion;
  const url = ref?.kind === 'github' ? ref.url : !ref ? candidate.pullRequestUrl : undefined;
  return url === repository + '/pull/827';
}

// R5-F1 is an independent deployment. Verify it again after the Web build and switch.
export function publishClients({ gateway, web, android }) {
  if (gateway) {
    gateway();
    web?.();
    if (web && android) gateway();
    android?.();
  } else {
    android?.();
    web?.();
  }
}

export function releaseTargets(artifacts) {
  if (!Array.isArray(artifacts) || artifacts.length === 0) throw new Error('Missing required release artifacts');
  const targets = new Set();
  for (const artifact of artifacts) {
    const publisher = publishers.get(artifact);
    if (!publisher || targets.has(publisher)) throw new Error(`Unsupported or duplicate release artifact: ${artifact}`);
    targets.add(publisher);
  }
  return [...targets];
}

// The resolver verifies GitHub state and binds the commit to the candidate, including its exact
// PR and repository. A missing result stays unresolved; it never becomes a no-release exclusion.
export async function checkReleaseCoverage({ snapshot, repository, targetHead, artifacts, resolveIntegration, contains }) {
  if (!sha.test(targetHead ?? '')) throw new Error('Coverage requires the exact target commit');
  const results = [];
  for (const candidate of snapshot.candidates) {
    const identity = candidateIdentity(candidate);
    try {
      const targets = releaseTargets(candidate.requiredArtifacts);
      const integration = await resolveIntegration(candidate);
      if (!integration || integration.repository !== repository || integration.branch !== 'main' ||
          !sha.test(integration.commit ?? '') || !await contains(targetHead, integration.commit)) {
        throw new Error('Candidate integration is not verified on the target commit');
      }
      const checks = [];
      for (const artifact of targets) {
        const source = artifacts[artifact]?.sourceCommit;
        const covered = sha.test(source ?? '') && await contains(targetHead, source) && await contains(source, integration.commit);
        checks.push({ artifact, sourceCommit: source ?? null, covered });
      }
      results.push({ identity, integrationCommit: integration.commit, checks, covered: checks.every(check => check.covered) });
    } catch (error) {
      results.push({ identity, covered: false, reason: error.message });
    }
  }
  return { ready: results.every(result => result.covered), results };
}

// Only pass the six documented operator inputs to the internal publisher.
export function desktopPublication(config, receipt, head, version) {
  const keys = ['receipt', 'dmg', 'notes-file', 'evidence-dir', 'ssh-target', 'compatibility'];
  if (Object.keys(config).length !== keys.length ||
      keys.some(key => typeof config[key] !== 'string' ||
        !(key === 'ssh-target' ? /^[A-Za-z0-9._-]+@[A-Za-z0-9.-]+$/.test(config[key]) : config[key].startsWith('/'))) ||
      !sha.test(head) || receipt.sourceCommit !== head || receipt.stage !== 'internal-test-package-verified' ||
      !/^\d+\.\d+\.\d+$/.test(version) || receipt.version !== version ||
      !/^[a-f0-9]{64}$/.test(receipt.sha256)) throw new Error('Invalid Desktop publication inputs');
  return ['website/scripts/publish-desktop-internal.mjs', '--expected-sha256', receipt.sha256,
    ...keys.flatMap(key => ['--' + key, config[key]])];
}
