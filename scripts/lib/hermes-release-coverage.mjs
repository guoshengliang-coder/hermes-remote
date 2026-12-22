import { candidateIdentity } from './missiongo-release-snapshot.mjs';

const sha = /^[0-9a-f]{40}$/;
const publishers = new Map([['android', 'android'], ['androidApp', 'android'], ['web', 'web'], ['macosApp', 'macosApp']]);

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
