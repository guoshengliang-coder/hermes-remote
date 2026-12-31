import assert from 'node:assert/strict';
import {readdir, readFile} from 'node:fs/promises';
import path from 'node:path';
import test from 'node:test';
import {fileURLToPath} from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const WORKFLOWS = path.join(ROOT, '.github', 'workflows');
const read = async name => readFile(path.join(WORKFLOWS, name), 'utf8');
const readRoot = async name => readFile(path.join(ROOT, name), 'utf8');

test('every action is pinned to a full commit SHA with a readable version comment', async () => {
  const files = (await readdir(WORKFLOWS)).filter(name => name.endsWith('.yml'));
  assert.ok(files.length >= 3);
  for (const file of files) {
    for (const line of (await read(file)).split('\n')) {
      const used = /^\s*(?:-\s*)?uses:\s*(\S+)/.exec(line);
      if (!used) continue;
      assert.match(used[1], /^[\w.-]+\/[\w./-]+@[0-9a-f]{40}$/, `${file}: unpinned action ${used[1]}`);
      assert.match(line, /#\s*v\d+\.\d+\.\d+/, `${file}: pinned action without a version comment: ${line.trim()}`);
    }
  }
});

test('ordinary CI, SAST, and the Gateway image gates stay unprivileged and never require signing material', async () => {
  for (const file of ['ci.yml', 'sast.yml', 'gateway-oci.yml', 'gateway-r5e-recovery.yml']) {
    const text = await read(file);
    assert.equal(/gradlew[^\n]*assemble/.test(text), false, `${file}: packages an APK, which needs the canonical debug key`);
    assert.equal(/KEYSTORE|RELEASE_SSH/.test(text), false, `${file}: references release signing or deployment secrets`);
  }
  // Ordinary CI may hold exactly one secret: the key that lets setup-gradle persist the
  // configuration cache. Anything else appearing here means the unprivileged property was lost.
  const ciSecrets = new Set([...(await read('ci.yml')).matchAll(/secrets\.([A-Z0-9_]+)/g)].map(match => match[1]));
  assert.deepEqual([...ciSecrets].sort(), ['GITHUB_TOKEN', 'GRADLE_ENCRYPTION_KEY']);
  const ci = await read('ci.yml');
  assert.match(ci, /run: \.\/gradlew :app:testDebugUnitTest --no-daemon/);
  assert.match(ci, /run: \.\/gradlew :app:lintDebug --no-daemon/);

  const sast = await read('sast.yml');
  assert.match(sast, /semgrep\/semgrep:1\.176\.0@sha256:[0-9a-f]{64}/);
  assert.match(sast, /semgrep scan[\s\S]*--config p\/default[\s\S]*--error[\s\S]*--metrics off/);
  assert.match(sast, /permissions:\n  contents: read/);
  assert.equal(/security-events|SEMGREP_APP_TOKEN|secrets\./.test(sast), false, 'SAST must not upload source or receive secrets');

  const gatewayOci = await read('gateway-oci.yml');
  assert.match(gatewayOci, /runs-on: ubuntu-24\.04/);
  assert.match(gatewayOci, /run: \.\/scripts\/test-gateway-image\.sh/);
  assert.match(gatewayOci, /run: \.\/scripts\/package-gateway-bundle\.sh outputs\/gateway-bundle/);
  assert.match(gatewayOci, /run: node scripts\/package-production-baseline-bundle\.mjs outputs\/production-baseline-bundle/);
  assert.match(gatewayOci, /if: github\.event_name == 'push' && github\.ref == 'refs\/heads\/main'/);
  assert.match(gatewayOci, /uses: actions\/upload-artifact@[0-9a-f]{40} # v7\.0\.1/);
  assert.match(gatewayOci, /name: gateway-bundle-\$\{\{ github\.sha \}\}/);
  assert.match(gatewayOci, /path: \|[\s\S]*outputs\/gateway-bundle\/[\s\S]*outputs\/production-baseline-bundle\//);
  assert.match(gatewayOci, /if-no-files-found: error/);
  assert.match(gatewayOci, /retention-days: 7/);
  assert.match(gatewayOci, /permissions:\n  contents: read/);
  assert.equal(/docker\s+(?:push|login)|packages: write|secrets\./.test(gatewayOci), false, 'Gateway OCI gate must not publish images or receive secrets');
});

test('lint is its own job and the Android build gate keeps its caches and its signing check', async () => {
  const ci = await read('ci.yml');
  // Lint used to run at the tail of the unit-test task graph, where nothing waited on its result.
  // It is a separate job so it no longer sits on the critical path.
  assert.match(
    ci,
    /  android-lint:\n    needs: changes\n    if: needs\.changes\.outputs\.android == 'true'/,
    'android-lint must stay gated on the same tested path selection as android'
  );
  const androidJob = ci.slice(ci.indexOf('\n  android:'), ci.indexOf('\n  android-lint:'));
  assert.equal(
    androidJob.includes('lintDebug'),
    false,
    'lint belongs to android-lint; keeping it here puts it back on the critical path'
  );
  const ciCommands = ci.split('\n').filter(line => /^\s*(?:-\s*)?run:/.test(line));
  assert.equal(
    ciCommands.some(line => line.includes('compileDebugSources')),
    false,
    ':app:compileDebugSources is a lifecycle task already contained in the testDebugUnitTest graph'
  );

  // Both caches are what make a PR, the main run and the release job stop repeating each other's
  // compilation. Losing either silently returns CI to "45 actionable tasks: 45 executed".
  const gradleProperties = await readRoot(path.join('android', 'gradle.properties'));
  assert.match(gradleProperties, /^org\.gradle\.caching=true$/m);
  assert.match(gradleProperties, /^org\.gradle\.configuration-cache=true$/m);

  // The build cache must never be able to satisfy the debug-signing check. A task with no declared
  // outputs is neither cacheable nor up-to-date-able, so it re-runs on every build.
  const buildScript = await readRoot(path.join('android', 'app', 'build.gradle.kts'));
  const verifyTask = buildScript.slice(buildScript.indexOf('tasks.register("verifyDebugSigningKey")'));
  const verifyBody = verifyTask.slice(0, verifyTask.indexOf('\ntasks.matching'));
  assert.ok(verifyBody.includes('doLast'), 'verifyDebugSigningKey must still perform its check');
  assert.equal(
    /\b(outputs\.(file|dir)|@OutputFile|@OutputDirectory|outputs\.cacheIf)\b/.test(verifyBody),
    false,
    'declaring outputs would let the build cache skip the signing check'
  );
});

test('every Gradle job is given the key that makes the configuration cache survive the runner', async () => {
  // setup-gradle: "Configuration-cache data will not be saved/restored without an encryption key
  // being provided." Without this the entry is stored at the end of each job and thrown away with
  // the runner, which is what every Android run logged before it was wired up.
  for (const file of ['ci.yml', 'android-release.yml']) {
    const text = await read(file);
    const gradleSetups = text.split('gradle/actions/setup-gradle@').length - 1;
    assert.ok(gradleSetups > 0, `${file}: expected at least one setup-gradle step`);
    const keyed = text.split('cache-encryption-key: ${{ secrets.GRADLE_ENCRYPTION_KEY }}').length - 1;
    assert.equal(keyed, gradleSetups, `${file}: ${gradleSetups - keyed} setup-gradle step(s) without the key`);
  }
});

test('Android CI preserves sanitized stall evidence only on failure without changing the test gate', async () => {
  const ci = await read('ci.yml');
  const unit = ci.split('\n  android:\n')[1].split('\n  android-lint:\n')[0];
  const lint = ci.split('\n  android-lint:\n')[1].split('\n  desktop:\n')[0];
  const release = await read('android-release.yml');
  assert.match(unit, /HERMES_TEST_DIAGNOSTICS_DIR: \$\{\{ runner\.temp \}\}\/android-test-diagnostics/);
  assert.match(unit, /run: \.\/gradlew :app:testDebugUnitTest --no-daemon --console=plain/);
  assert.match(unit, /if: failure\(\)\n        uses: actions\/upload-artifact@/);
  assert.match(unit, /path: \$\{\{ runner\.temp \}\}\/android-test-diagnostics\/\*\.txt/);
  assert.match(unit, /if-no-files-found: ignore\n          retention-days: 7/);
  assert.doesNotMatch(unit, /continue-on-error|--no-configuration-cache|--tests|hermesTestWorkerTimeoutSeconds|ignoreFailures/);
  assert.doesNotMatch(lint + release, /HERMES_TEST_DIAGNOSTICS_DIR|android-test-diagnostics/);
  const wiring = await readRoot('android/test-watchdog.gradle.kts');
  assert.match(wiring, /providers\.environmentVariable\("HERMES_TEST_DIAGNOSTICS_DIR"\)/);
  assert.match(wiring, /systemProperty\("hermes\.test\.diagnostics\.dir", diagnosticsDirectory\)/);
  assert.match(wiring, /testLogging.events\(TestLogEvent.STARTED, TestLogEvent.PASSED/);
  assert.match(wiring, /testLogging.exceptionFormat = TestExceptionFormat.FULL/);
  assert.doesNotMatch(wiring, /addTestListener|beforeTest\s*\{|afterTest\s*\{/);
});

test('routine workflows cancel stale PR runs and bound every job', async () => {
  for (const file of ['ci.yml', 'sast.yml', 'gateway-oci.yml', 'gateway-r5e-recovery.yml']) {
    const workflow = await read(file);
    assert.match(workflow, /group: .+\$\{\{ github\.event\.pull_request\.number \|\| github\.ref \}\}/);
    assert.match(workflow, /cancel-in-progress: \$\{\{ github\.event_name == 'pull_request' \}\}/);
    const jobsText = workflow.slice(workflow.indexOf('\njobs:\n') + '\njobs:\n'.length);
    const headers = [...jobsText.matchAll(/^  ([a-z][\w-]*):$/gm)];
    assert.ok(headers.length > 0, `${file}: no jobs found`);
    for (const [index, header] of headers.entries()) {
      const body = jobsText.slice(header.index, headers[index + 1]?.index ?? jobsText.length);
      assert.match(body, /^    timeout-minutes: \d+$/m, `${file}: ${header[1]} has no timeout`);
    }
  }
});

test('CI keeps secret scanning universal while component builds use tested path selection', async () => {
  const ci = await read('ci.yml');
  assert.match(ci, /run: node scripts\/ci\/changed-components\.mjs/);
  for (const component of ['node', 'android', 'desktop', 'web']) {
    assert.match(ci, new RegExp(`  ${component}:[\\s\\S]*?needs: changes[\\s\\S]*?if: needs\\.changes\\.outputs\\.${component} == 'true'`));
  }
  assert.match(ci, /  secrets:\n    runs-on:/, 'secret scanning must not depend on the path-selection job');
  assert.match(ci, /if: steps\.filter\.outputs\.assets == 'true'[\s\S]*?run: cmp android\/app\/src\/main\/ic_launcher-playstore\.png desktop\/Packaging\/AppIcon\.png/);
  const desktopJob = ci.slice(ci.indexOf('\n  desktop:'), ci.indexOf('\n  secrets:'));
  assert.equal(desktopJob.includes('desktop:assets:test'), false, 'icon parity must not require a macOS runner');

  const sast = await read('sast.yml');
  assert.match(sast, /pull_request:\n    paths-ignore:[\s\S]*?docs\/\*\*/);
  assert.match(sast, /schedule:\n    - cron:/, 'weekly full SAST scan must remain enabled');
});

test('Desktop unit tests and app build run independently with equal component selection', async () => {
  const ci = await read('ci.yml');
  const bodies = Object.fromEntries(['desktop', 'desktop-build'].map(name =>
    [name, ci.split(`\n  ${name}:\n`)[1]?.split(/\n  [a-z][\w-]*:\n/)[0]]));
  for (const [name, command] of [['desktop', 'desktop:test'], ['desktop-build', 'desktop:app']]) {
    const body = bodies[name];
    assert.ok(body, `${name}: separate job required`);
    assert.match(body, /^    needs: changes$/m, 'both jobs can start as soon as component selection completes');
    assert.match(body, /^    if: needs\.changes\.outputs\.desktop == 'true'$/m);
    assert.match(body, /^    runs-on: macos-15$/m);
    assert.match(body, /^    timeout-minutes: 15$/m);
    assert.equal((body.match(/      - run:/g) ?? []).length, 1);
    assert.ok(body.includes(`      - run: npm run ${command}\n`));
    assert.doesNotMatch(body, /environment:|secrets\.|upload-artifact|publish|notari/);
  }
  assert.doesNotMatch(bodies.desktop, /desktop:app/);
  assert.doesNotMatch(bodies['desktop-build'], /desktop:test/);
});

test('CI and releases build Node workspaces once before running the full test gate', async () => {
  for (const file of ['ci.yml', 'android-release.yml', 'connector-release.yml', 'desktop-managed-release-package.yml']) {
    const workflow = await read(file);
    assert.match(workflow, /npm run test:ci/);
    assert.equal(/npm run build\s*(?:&&|\n)\s*npm test/.test(workflow), false, `${file}: repeats builds through npm test`);
  }

  const rootPackage = JSON.parse(await readRoot('package.json'));
  assert.equal(rootPackage.scripts['test:ci'], 'npm run build && npm run test:built');
  assert.match(rootPackage.scripts['test:built'], /@hermes-remote\/protocol/);
  assert.match(rootPackage.scripts['test:built'], /@hermes-remote\/connector/);
  assert.match(rootPackage.scripts['test:built'], /@hermes-remote\/gateway/);
  assert.match(rootPackage.scripts['test:built'], /@hermes-remote\/release-server/);
  assert.match(rootPackage.scripts['test:built'], /test:scripts/);
});

test('Gateway ephemeral staging is manual, bounded, secretless, and production-isolated', async () => {
  const workflow = await read('gateway-ephemeral-staging.yml');
  assert.match(workflow, /^on:\n  workflow_dispatch:\s*$/m);
  assert.equal(/\n\s+(?:push|pull_request|schedule):/.test(workflow), false);
  assert.match(workflow, /permissions:\n  contents: read/);
  assert.match(workflow, /runs-on: ubuntu-24\.04/);
  assert.match(workflow, /timeout-minutes: 30/);
  assert.match(workflow, /group: gateway-r4-ephemeral-staging/);
  assert.match(workflow, /fetch-depth: 0/);
  assert.match(workflow, /image: postgres:18-alpine@sha256:[0-9a-f]{64}/);
  assert.match(workflow, /cancel-in-progress: false/);
  assert.match(workflow, /run: \.\/scripts\/test-gateway-staging-bootstrap\.sh/);
  assert.equal(/secrets\.|docker\s+(?:push|login)|packages: write|ssh\b|mrlgs\.net/.test(workflow), false);
});

test('R5-D managed baseline runs only on a disposable secretless host', async () => {
  const workflow = await read('gateway-r5d-managed-baseline.yml');
  assert.match(workflow, /^on:\n  workflow_dispatch:\s*$/m);
  assert.equal(/\n\s+(?:push|pull_request|schedule):/.test(workflow), false);
  assert.match(workflow, /permissions:\n  contents: read/);
  assert.match(workflow, /runs-on: ubuntu-24\.04/);
  assert.match(workflow, /timeout-minutes: 30/);
  assert.match(workflow, /group: gateway-r5d-managed-baseline/);
  assert.match(workflow, /image: postgres:18-alpine@sha256:[0-9a-f]{64}/);
  assert.match(workflow, /HERMES_R5D_ONLY: "1"/);
  assert.match(workflow, /run: \.\/scripts\/test-gateway-staging-bootstrap\.sh/);
  assert.equal(/secrets\.|docker\s+(?:push|login)|packages: write|ssh\b|mrlgs\.net|47\.239\./.test(workflow), false);
  const harness = await readRoot('scripts/test-gateway-staging-bootstrap.sh');
  assert.match(harness, /GATEWAY_R5D_MANAGED_BASELINE_OK/);
  assert.match(harness, /GATEWAY_R5F1_PRODUCTION_RELEASE_OK/);
  // Five explicit public verifications in the staging round trip plus the shared helper the
  // R5-F1 release and rollback both call.
  assert.equal((harness.match(/GATEWAY_SMOKE_ROUTE=public/g) || []).length, 6);
  assert.match(harness, /node "\$r5f1_entrypoint"/);
  assert.doesNotMatch(harness, /node scripts\/production-release\.mjs/);
  assert.match(harness, /package-production-baseline-bundle\.mjs/);
  assert.match(harness, /r5d_ops_root\/scripts\/verify-production-baseline-bundle\.mjs/);
  assert.match(harness, /node "\$r5d_ops_entrypoint"/);
  assert.doesNotMatch(harness, /node scripts\/production-baseline\.mjs/);
  const entrypoint = await readRoot('scripts/production-baseline.mjs');
  assert.match(entrypoint, /withProductionSmokeRuntime/);
  assert.match(entrypoint, /\.\.\/connector\/dist\/index\.js/);
  const packager = await readRoot('scripts/package-production-baseline-bundle.mjs');
  assert.match(packager, /\.\/ops\/lib\/production-smoke-runtime\.mjs/);
  assert.match(packager, /"scripts\/verify-production-baseline-bundle\.mjs"/);
  assert.match(packager, /"scripts\/postgresql-recovery\.mjs"/);
  assert.match(packager, /"scripts\/postgresql-automation\.mjs"/);
  assert.match(packager, /"scripts\/lib\/release-errors\.mjs"/);
  assert.match(packager, /"scripts\/lib\/gateway-candidate-smoke\.mjs"/);
  assert.match(packager, /verifyStagedSmokeEntrypoint/);
  const smokeRuntime = await readRoot('ops/lib/production-smoke-runtime.mjs');
  assert.match(smokeRuntime, /server\.listen\(0, "127\.0\.0\.1"\)/);
  assert.equal(/0\.0\.0\.0|HERMES_SESSION_TOKEN/.test(smokeRuntime), false);
});

test('R5-E recovery uses only disposable PostgreSQL 18 and a manifest-bound immutable image', async () => {
  const workflow = await read('gateway-r5e-recovery.yml');
  assert.match(workflow, /pull_request:[\s\S]*workflow_dispatch:/);
  assert.match(workflow, /permissions:\n  contents: read/);
  assert.match(workflow, /runs-on: ubuntu-24\.04/);
  assert.match(workflow, /timeout-minutes: 25/);
  assert.match(workflow, /image: postgres:18-alpine@sha256:[0-9a-f]{64}/);
  assert.match(workflow, /run: node scripts\/test\/postgresql-recovery-e2e\.mjs/);
  assert.match(workflow, /R5E_SOURCE_POSTGRES_CONTAINER_ID: \$\{\{ job\.services\.postgres\.id \}\}/);
  assert.match(workflow, /R5E_RESTORE_POSTGRES_CONTAINER_ID: \$\{\{ job\.services\.postgres_restore\.id \}\}/);
  assert.match(workflow, /\.\/scripts\/package-gateway-bundle\.sh outputs\/r5e-gateway/);
  assert.match(workflow, /package-production-baseline-bundle\.mjs outputs\/r5e-ops/);
  assert.match(workflow, /verify-production-baseline-bundle\.mjs/);
  assert.match(workflow, /R5E_TARGET_MANIFEST: \$\{\{ steps\.image\.outputs\.manifest \}\}/);
  assert.equal(/secrets\.|docker\s+(?:push|login)|packages: write|ssh\b|mrlgs\.net|47\.239\./.test(workflow), false);
  const harness = await readRoot('scripts/test/postgresql-recovery-e2e.mjs');
  assert.match(harness, /captureScheduledPostgresqlBackup/);
  assert.match(harness, /verifyPostgresqlRestore/);
  assert.match(harness, /runOffHostRecoveryCycle/);
  assert.match(harness, /activateScheduledPostgresqlBackup/);
  assert.match(harness, /provisionPostgresql/);
  assert.match(harness, /databaseProvisioned: true/);
  assert.match(harness, /account_smoke_transaction_not_rolled_back/);
  assert.match(harness, /automatedCycle: true/);
  assert.match(harness, /disposableMacRuntime: true/);
});

test('release secrets stay scoped to the steps that consume them', async () => {
  const release = await read('android-release.yml');
  const lines = release.split('\n');
  const jobLevelEnv = lines.filter(line => /^ {4}env:\s*$/.test(line));
  assert.deepEqual(jobLevelEnv, [], 'release secrets must not be exposed to every step through job-level env');
  const presenceFlags = lines.filter(line => line.includes('secrets.') && line.includes('HAS_'));
  assert.equal(presenceFlags.length, 9);
  for (const line of presenceFlags) assert.match(line, /^ {10}HAS_\w+: \$\{\{ secrets\.\w+ != '' \}\}$/, 'preflight receives only boolean presence flags');
  const secrets = lines.filter(line => line.includes('secrets.') && !line.includes('HAS_'));
  // Nine release secrets on the two steps that consume them, plus the configuration-cache key on
  // the setup-gradle step. Each is a single step-scoped line; none is job-level env.
  assert.equal(secrets.length, 10);
  for (const line of secrets) assert.match(line, /^ {10}[\w-]+: \$\{\{ secrets\.\w+ \}\}$/, `unexpected secret usage: ${line}`);
  const cacheKey = secrets.filter(line => line.includes('GRADLE_ENCRYPTION_KEY'));
  assert.equal(cacheKey.length, 1);
  // It is a cache key, not release material: it must sit on setup-gradle, before signing begins.
  assert.ok(
    release.indexOf('GRADLE_ENCRYPTION_KEY') < release.indexOf('Build signed APK and erase signing key'),
    'the cache key belongs to setup-gradle, not to a step that handles signing or deployment',
  );
  assert.match(release, /Build signed APK and erase signing key[\s\S]*key="\$HOME\/\.android\/debug\.keystore"[\s\S]*trap[^\n]*\$key/);
  assert.match(release, /Publish APK and erase deployment key[\s\S]*key="\$HOME\/\.ssh\/id_ed25519"[\s\S]*trap[^\n]*\$key/);
  assert.match(release, /APK_RELEASE_GATE_FILE/);
  const signing = release.indexOf('Build signed APK and erase signing key');
  const deployment = release.indexOf('Publish APK and erase deployment key');
  assert.ok(signing >= 0 && deployment > signing, 'signing and deployment must be separate ordered steps');
  assert.equal(release.slice(signing, deployment).match(/secrets\.HERMES_FCM_/g)?.length, 4);
  assert.equal(release.slice(deployment).includes("HERMES_FCM_"), false);
  assert.equal(release.slice(signing, deployment).includes('RELEASE_SSH_PRIVATE_KEY'), false, 'SSH key must not exist while Gradle/build scripts run');
  // The MissionGo endpoint and token are read by Gradle, so they belong to the build step and have
  // no business in the deployment shell that follows it.
  assert.ok(
    release.slice(signing, deployment).includes('MISSIONGO_SDK_TOKEN'),
    'MissionGo build configuration must reach the step that runs Gradle',
  );
  assert.ok(
    release.slice(signing, deployment).includes('APK_REQUIRE_MISSIONGO_CONFIG=1'),
    'the release gate must reject an APK built without MissionGo configuration',
  );
  assert.equal(release.slice(deployment).includes('MISSIONGO_'), false, 'MissionGo secrets must not reach the publish step');
});
