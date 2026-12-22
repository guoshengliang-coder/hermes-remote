import Darwin
import Foundation
import XCTest
@testable import HermesGoDesktopCore

// MARK: - Detection

final class DesktopLocalHermesDetectorTests: XCTestCase {
    func testExternalDashboardIsDisplayOnlyAndDoesNotMaskHealth() throws {
        let home = try LocalHermesHome()
        try home.prepareDashboard()
        let detector = home.detector()
        XCTAssertEqual(home.reason(), .nonStandardLocation)
        XCTAssertNil(home.detect().installation)
        XCTAssertThrowsError(try detector.requireLocalUpgradeTarget())
        let versions = try XCTUnwrap(detector.externalDashboardVersions())
        XCTAssertEqual(versions.dashboard, "1.0.2")
        XCTAssertEqual(versions.source, "0.22.5")
        for level in [HealthLevel.healthy, .failed, .checking] {
            let view = DesktopLocalHermesPresentation(detection: home.detect(),
                health: ComponentHealth(component: .hermes, level: level, detail: "fixture", checkedAt: Date()),
                hasManagedInstallation: true, external: versions)
            XCTAssertEqual(view.level, level)
            XCTAssertEqual(view.canOpen, level == .healthy)
            XCTAssertEqual(view.version, "1.0.2")
            XCTAssertEqual(view.versionLabel, "Dashboard 安装版本")
            XCTAssertEqual(view.managementLabel, "外部管理")
            XCTAssertTrue(view.externalDetail?.contains("源码版本 0.22.5") == true)
            XCTAssertNil(view.managementDetail)
        }
        try home.writeLaunchAgent("ai.hermes.other.plist", ["ProgramArguments": ["/other/hermes"]])
        XCTAssertNil(detector.externalDashboardVersions())
    }

    func testExternalDashboardRejectsMismatchedStampUnsafePermissionsAndLinks() throws {
        let home = try LocalHermesHome()
        let detector = home.detector()
        try home.prepareDashboard(version: "1.0.3")
        XCTAssertNil(detector.externalDashboardVersions())
        try home.prepareDashboard(extra: ["--unexpected"])
        XCTAssertNil(detector.externalDashboardVersions())
        try home.prepareDashboard()
        let stamp = home.path(".hermes/runtimes/hermes-agent-1.0.2/install-stamp.json")
        let fm = FileManager.default
        try fm.setAttributes([.posixPermissions: 0o666], ofItemAtPath: stamp)
        XCTAssertNil(detector.externalDashboardVersions())
        try fm.setAttributes([.posixPermissions: 0o600], ofItemAtPath: stamp)
        try fm.moveItem(atPath: stamp, toPath: home.path("foreign"))
        try fm.createSymbolicLink(atPath: stamp, withDestinationPath: home.path("foreign"))
        XCTAssertNil(detector.externalDashboardVersions())
        try home.write("Library/LaunchAgents/ai.hermes.dashboard.plist", "broken")
        XCTAssertThrowsError(try detector.requireLocalUpgradeTarget())
        XCTAssertNil(home.detect().installation)
    }

    func testSourceStampIdentifiesNewHermesWithoutImportingItsLazyVersion() throws {
        let home = try LocalHermesHome()
        try home.prepareStampedPM()
        let installation = try XCTUnwrap(home.detect().installation)
        XCTAssertEqual(installation.version, "0.22.5")
        XCTAssertEqual(installation.commit, LocalHermesHome.commit)
        XCTAssertEqual(installation.installedDistribution, .packageManaged)
    }

    func testSourceStampMustBelongToCurrentCommitAndKnownSourceFormat() throws {
        let invalid: [[String: Any]] = [
            ["commit": String(repeating: "f", count: 40)], ["schemaVersion": 3],
            ["schemaVersion": "2"], ["schemaVersion": true], ["source": "build"],
            ["updateMechanism": "electron-updater"], ["payload": "bundled"],
            ["baseVersion": "unknown"], ["baseVersion": "0.0.0"], ["baseVersion": "0.22.5\nmalicious"],
            ["baseVersion": "0.22.5-beta"], ["baseVersion": "0.22.5\n"], ["baseVersion": "00.22.5"], ["commit": ""],
        ]
        for override in invalid {
            let home = try LocalHermesHome()
            try home.prepareStampedPM(overrides: override)
            XCTAssertEqual(home.reason(), .unreadableIdentity, "\(override)")
        }
    }

    func testUnsafeOrMalformedSourceStampCannotSupplyVersion() throws {
        let relative = ".hermes/hermes-agent/install-stamp.json"
        let home = try LocalHermesHome()
        try home.prepareStampedPM()
        try FileManager.default.setAttributes([.posixPermissions: 0o666], ofItemAtPath: home.path(relative))
        XCTAssertEqual(home.reason(), .unreadableIdentity)
        try home.write(relative, "{}")
        XCTAssertEqual(home.reason(), .unreadableIdentity)
        try home.write(relative, "not JSON")
        XCTAssertEqual(home.reason(), .unreadableIdentity)
        try home.prepareStampedPM()
        try FileManager.default.moveItem(atPath: home.path(relative), toPath: home.path("foreign-stamp.json"))
        try FileManager.default.createSymbolicLink(atPath: home.path(relative), withDestinationPath: home.path("foreign-stamp.json"))
        XCTAssertEqual(home.reason(), .unreadableIdentity)
    }

    func testLegacyDeclaredVersionRemainsAuthoritativeDuringRecovery() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/hermes-agent/install-stamp.json", "{\"baseVersion\":\"99.0.0\"}")
        XCTAssertEqual(home.detect().installation?.version, "0.21.3")
    }

    func testV2UpdateLockOutlivesLegacyExpiryAndHonoursDelegates() throws {
        let home = try LocalHermesHome()
        let start = try XCTUnwrap(DesktopLaunchdHermesServiceProcessInspector<SystemOutputCommandRunner>.startDate(pid: getpid()))
        let created = start.timeIntervalSince1970
        let marker = ".hermes/.hermes-update-in-progress"
        try home.write(marker, "\(getpid())\n1\nct:\(created)\n")
        try home.touch(marker, Date().addingTimeInterval(-24 * 60 * 60))
        XCTAssertTrue(home.detector().updateInProgress())
        try home.write(marker, "2147483647\n1\nct:1\ndelegate:\(getpid()) ct:\(created)\n")
        XCTAssertTrue(home.detector().updateInProgress())
        // A recycled PID with another creation time does not own the old update.
        try home.write(marker, "\(getpid())\n1\nct:\(created - 60)\n")
        XCTAssertFalse(home.detector().updateInProgress())
    }
    func testSymlinkedPMLauncherParentCannotSelectAnotherInstallation() throws {
        let home = try LocalHermesHome()
        try home.write("foreign/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o755)
        try FileManager.default.createSymbolicLink(atPath: home.path(".hermes/hermes-agent/.hermes"), withDestinationPath: home.path("foreign"))
        XCTAssertEqual(home.reason(), .unsafeInstallation)
    }
    func testPublishedPMLauncherWinsOverTheStaleLegacyVenv() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/hermes-agent/.hermes/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o755)
        try FileManager.default.removeItem(atPath: home.path(".hermes/hermes-agent/venv/lib"))
        let installation = try XCTUnwrap(home.detect().installation)
        XCTAssertEqual(installation.executable.path, home.path(".hermes/hermes-agent/.hermes/bin/hermes"))
        XCTAssertTrue(installation.dependenciesConsistent, "PM selects dependencies; legacy dist-info must not gate it")
    }

    func testPMInstallDoesNotRequireALegacyVenv() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/hermes-agent/.hermes/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o755)
        try FileManager.default.removeItem(atPath: home.path(".hermes/hermes-agent/venv"))
        XCTAssertEqual(home.detect().installation?.executable.path, home.path(".hermes/hermes-agent/.hermes/bin/hermes"))
    }

    func testUnsafePMLauncherNeverFallsBackToTheOldVenv() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/hermes-agent/.hermes/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o777)
        XCTAssertEqual(home.reason(), .unsafeInstallation)
    }

    func testNoCheckoutIsAbsentAndSaysWhetherHermesDataExists() throws {
        let home = try LocalHermesHome(installed: false)
        XCTAssertEqual(home.detect(), .absent(hermesDataPresent: false))

        try home.write(".hermes/state.db", "")
        XCTAssertEqual(home.detect(), .absent(hermesDataPresent: true))
    }

    func testTheStandardInstallIsUsableAndIdentifiedFromGitFilesAlone() throws {
        let home = try LocalHermesHome()
        let changed = Date(timeIntervalSince1970: 1_790_000_000)
        try home.touch(".hermes/hermes-agent/.git/HEAD", Date(timeIntervalSince1970: 1_780_000_000))
        try home.touch(".hermes/hermes-agent/.git/refs/heads/main", changed)

        let installation = try XCTUnwrap(home.detect().installation)

        XCTAssertEqual(installation.commit, LocalHermesHome.commit)
        XCTAssertEqual(installation.version, "0.21.3")
        XCTAssertEqual(installation.executable.path, home.path(".hermes/hermes-agent/venv/bin/hermes"))
        XCTAssertEqual(installation.hermesHome.path, home.path(".hermes"))
        XCTAssertEqual(installation.identityChangedAt.timeIntervalSince1970, changed.timeIntervalSince1970, accuracy: 1)
    }

    func testTheInstalledDistributionIsReadDeterministically() throws {
        let home = try LocalHermesHome()
        XCTAssertEqual(home.detect().installation?.installedDistribution, .version("0.21.3"))
        XCTAssertEqual(home.detect().installation?.dependenciesConsistent, true)

        try home.write(".hermes/hermes-agent/venv/lib/python3.11/site-packages/hermes_agent-0.21.2.dist-info/METADATA", "")
        XCTAssertEqual(home.detect().installation?.installedDistribution, .multiple(["0.21.2", "0.21.3"]))

        try FileManager.default.removeItem(atPath: home.path(".hermes/hermes-agent/venv/lib"))
        XCTAssertEqual(home.detect().installation?.installedDistribution, .missing)
        XCTAssertEqual(home.detect().installation?.dependenciesConsistent, false)
    }

    func testAPackedRefIsResolved() throws {
        let home = try LocalHermesHome()
        try FileManager.default.removeItem(atPath: home.path(".hermes/hermes-agent/.git/refs/heads/main"))
        try home.write(
            ".hermes/hermes-agent/.git/packed-refs",
            "# pack-refs with: peeled fully-peeled sorted\n"
                + "\(String(repeating: "d", count: 40)) refs/heads/feature\n"
                + "\(LocalHermesHome.commit) refs/heads/main\n"
        )

        XCTAssertEqual(home.detect().installation?.commit, LocalHermesHome.commit)
    }

    func testADetachedHeadIsItsOwnCommit() throws {
        let home = try LocalHermesHome()
        let detached = String(repeating: "e", count: 40)
        try home.write(".hermes/hermes-agent/.git/HEAD", detached + "\n")

        XCTAssertEqual(home.detect().installation?.commit, detached)
    }

    func testTheUpstreamShimInLocalBinIsAccepted() throws {
        let home = try LocalHermesHome()
        try home.write(".local/bin/hermes", """
            #!/usr/bin/env bash
            unset PYTHONPATH
            exec "\(home.path(".hermes/hermes-agent/venv/bin/python"))" "\(home.path(".hermes/hermes-agent/hermes"))" "$@"
            """, mode: 0o755)

        XCTAssertNotNil(home.detect().installation)
    }

    func testASymlinkIntoTheCheckoutIsAccepted() throws {
        let home = try LocalHermesHome()
        try FileManager.default.createDirectory(atPath: home.path("sys"), withIntermediateDirectories: true)
        try FileManager.default.createSymbolicLink(
            atPath: home.path("sys/hermes"),
            withDestinationPath: home.path(".hermes/hermes-agent/venv/bin/hermes")
        )

        XCTAssertNotNil(home.detect().installation)
    }

    func testASecondEntrypointElsewhereIsNotGuessedAt() throws {
        let home = try LocalHermesHome()
        try home.write("sys/hermes", "#!/bin/sh\nexec /opt/elsewhere/hermes \"$@\"\n", mode: 0o755)

        XCTAssertEqual(home.reason(), .nonStandardLocation)
    }

    func testAPipxInstallIsAnotherCopyEvenWithoutTheCheckout() throws {
        let home = try LocalHermesHome(installed: false)
        try FileManager.default.createDirectory(
            atPath: home.path(".local/pipx/venvs/hermes-agent"),
            withIntermediateDirectories: true
        )

        XCTAssertEqual(home.reason(), .nonStandardLocation)
    }

    func testExistingProfilesDoNotBlockTheOriginalDefaultHome() throws {
        let home = try LocalHermesHome()
        try FileManager.default.createDirectory(atPath: home.path(".hermes/profiles/work"), withIntermediateDirectories: true)

        XCTAssertEqual(home.detect().installation?.hermesHome.path, home.path(".hermes"))
    }

    func testStickyProfileDoesNotChangeTheManagedDataHome() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/active_profile", "default\n")
        XCTAssertNotNil(home.detect().installation)

        try home.write(".hermes/active_profile", "work\n")
        XCTAssertEqual(home.detect().installation?.hermesHome.path, home.path(".hermes"))
    }

    func testACustomHermesHomeInTheEnvironmentIsSurfaced() throws {
        let home = try LocalHermesHome()
        XCTAssertEqual(home.reason(environment: ["HERMES_HOME": "/Volumes/Data/hermes"]), .customHermesHome)
        XCTAssertNotNil(home.detect(environment: ["HERMES_HOME": home.path(".hermes")]).installation)
    }

    func testOfficialOsascriptLauncherRecognisesExistingHermesWithoutChangingFiles() throws {
        let home = try LocalHermesHome()
        let args = try osascriptArguments([home.path(".hermes/hermes-agent/venv/bin/python"), "-m", "hermes_cli.main", "gateway", "run"])
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": args])
        let plist = URL(fileURLWithPath: home.path("Library/LaunchAgents/ai.hermes.gateway.plist"))
        let before = try Data(contentsOf: plist)
        XCTAssertEqual(home.detect().installation?.version, "0.21.3")
        XCTAssertEqual(try Data(contentsOf: plist), before)
        XCTAssertNil(home.detector().loopbackPortOccupantLabel(), "gateway is not the serve listener")
    }

    func testOsascriptLauncherPreservesForeignRootAndCustomDataHomeChecks() throws {
        let home = try LocalHermesHome()
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": try osascriptArguments(["/opt/other-hermes/venv/bin/python", "-m", "hermes_cli.main", "gateway", "run"])])
        XCTAssertEqual(home.reason(), .nonStandardLocation)
        try home.writeLaunchAgent("ai.hermes.gateway.plist", [
            "ProgramArguments": try osascriptArguments([home.path(".hermes/hermes-agent/venv/bin/hermes"), "gateway", "run"]),
            "EnvironmentVariables": ["HERMES_HOME": "/Volumes/Other/hermes"]])
        XCTAssertEqual(home.reason(), .customHermesHome)
    }

    func testUnknownOsascriptIsUnverifiedInsteadOfMistakenForHermesPath() throws {
        let home = try LocalHermesHome()
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": ["/usr/bin/osascript", "-e", "display dialog \"hello\""]])
        guard case .unsupported(.nonStandardLocation, let detail) = home.detect() else { return XCTFail("must remain unverified") }
        XCTAssertTrue(detail.contains("osascript target could not be verified"))
        XCTAssertFalse(detail.contains("hello"), "never include arbitrary script contents in diagnostics")
    }

    func testWrappedPMCommandAndServePortAreRecognised() throws {
        let home = try LocalHermesHome()
        try home.prepareStampedPM()
        let launcher = home.path(".hermes/hermes-agent/.hermes/bin/hermes")
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": try osascriptArguments([
            launcher, "--run-module", "hermes_cli.stderr_timestamp", "--error-log", "/tmp/gateway.log", "--", launcher, "gateway", "run", "--external-supervisor"])])
        XCTAssertEqual(home.detect().installation?.version, "0.22.5")
        try home.writeLaunchAgent("com.hermes.dashboard.plist", ["ProgramArguments": try osascriptArguments([launcher, "serve", "--port", "9119"])])
        XCTAssertEqual(home.detector().loopbackPortOccupantLabel(), "com.hermes.dashboard")
    }

    func testExplicitProgramCannotMasqueradeAsOsascript() throws {
        let home = try LocalHermesHome()
        try home.writeLaunchAgent("ai.hermes.gateway.plist", [
            "Program": "/bin/sh",
            "ProgramArguments": try osascriptArguments([home.path(".hermes/hermes-agent/venv/bin/hermes"), "gateway", "run"])])
        XCTAssertEqual(home.reason(), .nonStandardLocation)
    }

    func testLegacyAppleScriptRecognisesExistingHermesAndServeWithoutChangingPlist() throws {
        let home = try LocalHermesHome()
        let command = [home.path(".hermes/hermes-agent/venv/bin/python"), "-m", "hermes_cli.main", "serve", "--port", "9119"]
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": try osascriptArguments(command, legacy: true)])
        let plist = URL(fileURLWithPath: home.path("Library/LaunchAgents/ai.hermes.gateway.plist"))
        let before = try Data(contentsOf: plist)
        XCTAssertEqual(home.detect().installation?.version, "0.21.3")
        XCTAssertEqual(home.detector().loopbackPortOccupantLabel(), "ai.hermes.gateway")
        XCTAssertEqual(try Data(contentsOf: plist), before)
    }

    func testLegacyAppleScriptPreservesInstallationAndHomeBoundaries() throws {
        let home = try LocalHermesHome()
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": try osascriptArguments(
            ["/opt/other-hermes/venv/bin/python", "-m", "hermes_cli.main", "gateway", "run"], legacy: true)])
        XCTAssertEqual(home.reason(), .nonStandardLocation)
        let args = try osascriptArguments([home.path(".hermes/hermes-agent/venv/bin/python"), "-m", "hermes_cli.main", "gateway", "run"], legacy: true)
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["ProgramArguments": args, "EnvironmentVariables": ["HERMES_HOME": "/Volumes/Other/hermes"]])
        XCTAssertEqual(home.reason(), .customHermesHome)
        try home.writeLaunchAgent("ai.hermes.gateway.plist", ["Program": "/bin/sh", "ProgramArguments": args])
        XCTAssertEqual(home.reason(), .nonStandardLocation)
    }

    private func osascriptArguments(_ command: [String], legacy: Bool = false) throws -> [String] {
        func quote(_ value: String) -> String {
            if value.range(of: "^[A-Za-z0-9_@%+=:,./-]+$", options: .regularExpression) != nil { return value }
            return "'" + value.replacingOccurrences(of: "'", with: "'\"'\"'") + "'"
        }
        let shell = "exec " + command.map(quote).joined(separator: " ") + " >> '/tmp/hermes stdout.log' 2>> '/tmp/hermes stderr.log'"
        if legacy {
            let escaped = shell.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"")
            return ["/usr/bin/osascript", "-e", "do shell script \"" + escaped + "\""]
        }
        let literal = String(decoding: try JSONEncoder().encode(shell), as: UTF8.self)
        return ["/usr/bin/osascript", "-l", "JavaScript", "-e",
                "ObjC.import(\"stdlib\"); const status=$.system(" + literal + "); const signal=status & 127; $.exit(status === -1 ? 1 : signal === 0 ? (status >> 8) & 255 : 128 + signal);"]
    }

    func testTheOwnersOwnLaunchAgentsDecideWhereHermesRuns() throws {
        let home = try LocalHermesHome()
        // Shaped like the real ai.hermes.gateway agent on the owner's Mac mini.
        try home.writeLaunchAgent("ai.hermes.gateway.plist", [
            "ProgramArguments": [home.path(".hermes/hermes-agent/venv/bin/python"), "-m", "hermes_cli.main", "gateway", "run"],
            "EnvironmentVariables": ["HERMES_HOME": home.path(".hermes")],
        ])
        XCTAssertNotNil(home.detect().installation)

        try home.writeLaunchAgent("ai.hermes.dashboard.plist", [
            "ProgramArguments": [home.path(".hermes/hermes-agent/venv/bin/python"), "-m", "hermes_cli.main", "dashboard"],
            "EnvironmentVariables": ["HERMES_HOME": "/Volumes/Data/hermes"],
        ])
        XCTAssertEqual(home.reason(), .customHermesHome)

        try home.writeLaunchAgent("ai.hermes.dashboard.plist", [
            "ProgramArguments": ["/opt/hermes/bin/python", "-m", "hermes_cli.main", "dashboard"],
        ])
        XCTAssertEqual(home.reason(), .nonStandardLocation)
    }

    /// The port guard has to name the job the owner must unload. On the mini that job was
    /// `com.hermes.dashboard`, which the original `ai.hermes.` prefix rule alone never looked at,
    /// so the failure could not say what to do about it.
    func testTheLaunchAgentHoldingTheLoopbackPortIsNamed() throws {
        let home = try LocalHermesHome()
        XCTAssertNil(home.detector().loopbackPortOccupantLabel())

        // Shaped like the real com.hermes.dashboard agent: this Mac's own server, no explicit --port.
        try home.writeLaunchAgent("com.hermes.dashboard.plist", [
            "ProgramArguments": [
                home.path(".hermes/hermes-agent/venv/bin/python"),
                "-m", "hermes_cli.main", "dashboard", "--no-open",
            ],
        ])
        XCTAssertEqual(home.detector().loopbackPortOccupantLabel(), "com.hermes.dashboard")

        // The gateway agent runs a different service, so it never owns the loopback server port.
        try home.writeLaunchAgent("ai.hermes.gateway.plist", [
            "ProgramArguments": [
                home.path(".hermes/hermes-agent/venv/bin/python"),
                "-m", "hermes_cli.main", "gateway", "run",
            ],
        ])
        XCTAssertEqual(home.detector().loopbackPortOccupantLabel(), "com.hermes.dashboard")
    }

    func testAServerOnAnotherPortDoesNotOwnTheLoopbackPort() throws {
        let home = try LocalHermesHome()
        try home.writeLaunchAgent("ai.hermes.other.plist", [
            "ProgramArguments": [
                home.path(".hermes/hermes-agent/venv/bin/python"),
                "-m", "hermes_cli.main", "serve", "--port", "9200",
            ],
        ])
        XCTAssertNil(home.detector().loopbackPortOccupantLabel())
    }

    func testAMissingVirtualenvIsIncompleteRatherThanAbsent() throws {
        let home = try LocalHermesHome()
        try FileManager.default.removeItem(atPath: home.path(".hermes/hermes-agent/venv/bin/hermes"))

        XCTAssertEqual(home.reason(), .incompleteInstallation)
    }

    func testAGroupWritableEntrypointIsUnsafe() throws {
        let home = try LocalHermesHome()
        try FileManager.default.setAttributes(
            [.posixPermissions: 0o775],
            ofItemAtPath: home.path(".hermes/hermes-agent/venv/bin/hermes")
        )

        XCTAssertEqual(home.reason(), .unsafeInstallation)
    }

    func testAnOlderHermesIsRefused() throws {
        // 0.21.0 is f159e581: its cron ticker gates on the owner's gateway only with >1 profile.
        let home = try LocalHermesHome(version: "0.21.0")
        XCTAssertEqual(home.reason(), .versionTooOld)

        let newer = try LocalHermesHome(version: "0.22.0")
        XCTAssertNotNil(newer.detect().installation)
    }

    func testAnUnreadableHeadIsSurfaced() throws {
        let home = try LocalHermesHome()
        try home.write(".hermes/hermes-agent/.git/HEAD", "ref: refs/heads/../../etc\n")

        XCTAssertEqual(home.reason(), .unreadableIdentity)
    }

    func testTheUpdateMarkerCountsOnlyWhileUpstreamWouldHonourIt() throws {
        let home = try LocalHermesHome()
        let detector = home.detector()
        XCTAssertFalse(detector.updateInProgress())

        try home.write(".hermes/.hermes-update-in-progress", "{\"pid\": 1}")
        XCTAssertTrue(detector.updateInProgress())

        try home.touch(".hermes/.hermes-update-in-progress", Date().addingTimeInterval(-21 * 60))
        XCTAssertFalse(detector.updateInProgress())
    }

    func testVersionOrdering() {
        XCTAssertTrue(DesktopLocalHermesDetector.version("0.21.2", isOlderThan: "0.21.3"))
        XCTAssertTrue(DesktopLocalHermesDetector.version("0.9.9", isOlderThan: "0.21.3"))
        XCTAssertFalse(DesktopLocalHermesDetector.version("0.21.3", isOlderThan: "0.21.3"))
        XCTAssertFalse(DesktopLocalHermesDetector.version("0.21.10", isOlderThan: "0.21.3"))
        XCTAssertFalse(DesktopLocalHermesDetector.version("1.0.0", isOlderThan: "0.21.3"))
    }
}

// MARK: - Planning

final class DesktopHermesRuntimePlannerTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let executable = URL(fileURLWithPath: "/Users/o/.hermes/hermes-agent/venv/bin/hermes")
    private var localArguments: [String] {
        ["/Users/o/Library/Application Support/Hermes Go/Managed/bin/hermes-local-serve", executable.path,
         "serve", "--host", "127.0.0.1", "--port", "9119"]
    }

    private func installation(
        commit: String = "b",
        changedSecondsAgo: TimeInterval = 3_600,
        installed: DesktopLocalHermesInstalledDistribution? = nil
    ) -> DesktopLocalHermesInstallation {
        DesktopLocalHermesInstallation(
            executable: executable,
            checkoutRoot: URL(fileURLWithPath: "/Users/o/.hermes/hermes-agent"),
            hermesHome: URL(fileURLWithPath: "/Users/o/.hermes"),
            commit: String(repeating: commit, count: 40),
            version: "0.21.3",
            identityChangedAt: now.addingTimeInterval(-changedSecondsAgo),
            installedDistribution: installed
        )
    }

    private func record(
        commit: String,
        launchedSecondsAgo: TimeInterval,
        startedSecondsAgo: TimeInterval? = nil,
        launches: [TimeInterval] = []
    ) -> DesktopLocalHermesRuntimeRecord {
        DesktopLocalHermesRuntimeRecord(
            executable: executable.path,
            commit: String(repeating: commit, count: 40),
            version: "0.21.3",
            launchedAt: now.addingTimeInterval(-launchedSecondsAgo),
            processStartedAt: startedSecondsAgo.map { now.addingTimeInterval(-$0) },
            recentLaunches: launches.map { now.addingTimeInterval(-$0) }
        )
    }

    private func plan(
        _ detection: DesktopLocalHermesDetection?,
        mode: DesktopHermesRuntimeMode = .bundled,
        enabled: Bool = true,
        launcherCurrent: Bool = true,
        updateInProgress: Bool = false,
        startedSecondsAgo: TimeInterval? = 10,
        service: DesktopHermesServiceProcess? = nil,
        agentArguments: [String]? = nil,
        record: DesktopLocalHermesRuntimeRecord? = nil,
        fallback: Bool = true,
        failures: DesktopHermesRuntimeFailures = DesktopHermesRuntimeFailures(),
        backupDigest: String? = "kept-1"
    ) -> DesktopHermesRuntimePlan {
        DesktopHermesRuntimePlanner.plan(DesktopHermesRuntimeObservation(
            enabled: enabled,
            detection: detection,
            mode: mode,
            launcherCurrent: launcherCurrent,
            updateInProgress: updateInProgress,
            service: service ?? startedSecondsAgo.map {
                .running(startedAt: now.addingTimeInterval(-$0), arguments: nil)
            } ?? .stopped,
            agentArguments: agentArguments,
            record: record,
            bundledFallbackAvailable: fallback,
            failures: failures,
            bundledBackupDigest: backupDigest,
            now: now
        ))
    }

    private var local: DesktopHermesRuntimeMode { .localHermes(executable: executable) }

    func testABundledMacWithAUsableHermesSwitches() {
        let usable = installation()
        XCTAssertEqual(plan(.usable(usable)), .switchToLocal(usable))
    }

    func testNothingSwitchesWhileTheSettingIsOff() {
        XCTAssertEqual(plan(.usable(installation()), enabled: false), .keep)
        XCTAssertEqual(plan(nil, enabled: false), .keep, "detection skipped entirely")
    }

    func testTurningTheSettingOffReturnsALocalMacToBundled() {
        XCTAssertEqual(plan(.usable(installation()), mode: local, enabled: false), .restoreBundled(localUsable: true))
        // Nothing was removed: the owner's Hermes is intact, only the kept agent is unusable.
        XCTAssertEqual(
            plan(.usable(installation()), mode: local, enabled: false, fallback: false),
            .surface(.bundledFallbackUnavailableLocalIntact)
        )
        XCTAssertEqual(
            plan(.absent(hermesDataPresent: true), mode: local, enabled: false, fallback: false),
            .surface(.localHermesMissingWithoutFallback)
        )
    }

    /// Re-review A: a local Hermes that never becomes ready must not cost the phone its Hermes
    /// every five minutes forever.
    func testRepeatedlyFailedSwitchesPauseUntilTheCommitChanges() {
        let usable = installation()
        let once = DesktopHermesRuntimeFailures().recordingSwitchFailure(commit: usable.commit)
        XCTAssertEqual(plan(.usable(usable), failures: once), .switchToLocal(usable), "one failure may be transient")
        let twice = once.recordingSwitchFailure(commit: usable.commit)
        XCTAssertEqual(plan(.usable(usable), failures: twice), .surface(.switchToLocalPaused(commit: usable.commit, failures: 2)))
        let updated = installation(commit: "c")
        XCTAssertEqual(plan(.usable(updated), failures: twice), .switchToLocal(updated))
        XCTAssertEqual(twice.clearingSwitch.switchFailures, 0)
    }

    /// Re-review B: a bundled copy that cannot start must not be retried every five minutes with the
    /// setting off, each time stopping the working local Hermes.
    func testRepeatedlyFailedRollbacksPauseUntilTheKeptAgentChanges() {
        let failed = DesktopHermesRuntimeFailures()
            .recordingRestoreFailure(backupDigest: "kept-1")
            .recordingRestoreFailure(backupDigest: "kept-1")
        XCTAssertEqual(
            plan(.usable(installation()), mode: local, enabled: false, failures: failed),
            .surface(.restoreBundledPaused(failures: 2))
        )
        XCTAssertEqual(
            plan(.usable(installation()), mode: local, enabled: false, failures: failed, backupDigest: "kept-2"),
            .restoreBundled(localUsable: true)
        )
        XCTAssertEqual(failed.clearingRestore.restoreFailures, 0)
    }

    func testAnUpdateInProgressIsWaitedOut() {
        XCTAssertEqual(plan(.usable(installation()), updateInProgress: true), .wait(.updateInProgress))
        XCTAssertEqual(plan(.usable(installation()), mode: local, updateInProgress: true), .wait(.updateInProgress))
    }

    /// Review item 11: an update briefly removes the entrypoint and rewrites HEAD. What detection
    /// sees then is not a fact about the Mac and must not light HR-MIGRATE-008.
    func testUnsupportedDuringAnUpdateIsNotShown() {
        let midUpdate = DesktopLocalHermesDetection.unsupported(.incompleteInstallation, detail: "venv/bin/hermes is missing")
        XCTAssertEqual(plan(midUpdate, mode: local, updateInProgress: true), .wait(.updateInProgress))
        XCTAssertEqual(plan(midUpdate, updateInProgress: true), .wait(.updateInProgress))
    }

    func testFreshlyMovedCodeIsGivenTimeToSettle() {
        XCTAssertEqual(plan(.usable(installation(changedSecondsAgo: 10))), .wait(.settling))
        XCTAssertEqual(
            plan(.usable(installation(changedSecondsAgo: 10)), mode: local, startedSecondsAgo: 600),
            .wait(.settling)
        )
    }

    /// Review item 9: a pulled tree whose venv was not reinstalled is not restarted into, because a
    /// failed restart onto new code has nothing to roll back to.
    /// Re-review C: a stopped Hermes is started again even after a `git pull` without reinstall —
    /// leaving it down forever with nothing shown was a regression.
    func testAStoppedHermesIsRestartedWhateverItsVenvSays() {
        let pulled = installation(changedSecondsAgo: 30, installed: .version("0.21.2"))
        XCTAssertEqual(plan(.usable(pulled), mode: local, startedSecondsAgo: nil), .restartLocal(pulled, .notRunning))
        XCTAssertEqual(
            plan(.usable(installation(installed: .missing)), mode: local, service: .notLoaded),
            .restartLocal(installation(installed: .missing), .notRunning)
        )
    }

    func testADependencyMismatchIsShownOnceItPersists() {
        let pulled = installation(changedSecondsAgo: 11 * 60, installed: .version("0.21.2"))
        XCTAssertEqual(
            plan(.usable(pulled), mode: local, startedSecondsAgo: 20 * 60,
                 record: record(commit: "a", launchedSecondsAgo: 1_201, startedSecondsAgo: 1_200)),
            .surface(.dependenciesInconsistent(detail: "checkout 0.21.3, installed 0.21.2"))
        )
    }

    func testAMissingOrDuplicatedDistInfoIsShownAtOnce() {
        let missing = installation(changedSecondsAgo: 120, installed: .missing)
        XCTAssertEqual(
            plan(.usable(missing)),
            .surface(.dependenciesInconsistent(detail: "checkout 0.21.3, no hermes_agent dist-info in the venv"))
        )
        let several = installation(changedSecondsAgo: 120, installed: .multiple(["0.21.2", "0.21.3"]))
        XCTAssertEqual(
            plan(.usable(several)),
            .surface(.dependenciesInconsistent(detail: "checkout 0.21.3, several hermes_agent dist-info in the venv: 0.21.2, 0.21.3"))
        )
    }

    func testCodeWhoseDependenciesWereNotReinstalledIsWaitedFor() {
        let pulled = installation(changedSecondsAgo: 300, installed: .version("0.21.2"))
        XCTAssertFalse(pulled.dependenciesConsistent)
        XCTAssertEqual(plan(.usable(pulled)), .wait(.dependenciesPending))
        XCTAssertEqual(
            plan(.usable(pulled), mode: local, startedSecondsAgo: 600, record: record(commit: "a", launchedSecondsAgo: 601)),
            .wait(.dependenciesPending)
        )
    }

    /// `hermes update` kickstarted our job after moving the checkout: current, and remembered.
    func testAProcessStartedAfterTheCheckoutMovedIsAdopted() {
        let usable = installation(changedSecondsAgo: 600)
        guard case .adopt(let adopted) = plan(.usable(usable), mode: local, startedSecondsAgo: 300,
                                              record: record(commit: "a", launchedSecondsAgo: 5_000, startedSecondsAgo: 5_000))
        else { return XCTFail("expected adopt") }
        XCTAssertEqual(adopted.commit, usable.commit)
        XCTAssertEqual(adopted.processStartedAt, now.addingTimeInterval(-300))
    }

    /// Review item 8: once adopted, a later `git pack-refs` (timestamp moves, commit does not) must
    /// not restart a live conversation.
    func testATimestampOnlyChangeAfterAnAdoptedUpdateIsNotARestart() {
        let usable = installation(changedSecondsAgo: 100)
        let adopted = record(commit: "b", launchedSecondsAgo: 300, startedSecondsAgo: 300)
        XCTAssertEqual(plan(.usable(usable), mode: local, startedSecondsAgo: 300, record: adopted), .keep)
    }

    /// Review item 9: restart only when the commit the process loaded differs.
    func testARecordedProcessIsRestartedOnlyWhenTheCommitChanged() {
        let usable = installation(changedSecondsAgo: 300)
        XCTAssertEqual(
            plan(.usable(usable), mode: local, startedSecondsAgo: 600,
                 record: record(commit: "a", launchedSecondsAgo: 601, startedSecondsAgo: 600)),
            .restartLocal(usable, .codeChanged)
        )
        XCTAssertEqual(
            plan(.usable(usable), mode: local, startedSecondsAgo: 600,
                 record: record(commit: "b", launchedSecondsAgo: 601, startedSecondsAgo: 600)),
            .keep
        )
    }

    func testAnUnrecordedProcessOlderThanTheCheckoutIsStale() {
        let usable = installation(changedSecondsAgo: 300)
        XCTAssertEqual(plan(.usable(usable), mode: local, startedSecondsAgo: 600), .restartLocal(usable, .codeChanged))
    }

    func testALoadedJobWithNoProcessIsRestarted() {
        let usable = installation()
        XCTAssertEqual(plan(.usable(usable), mode: local, startedSecondsAgo: nil), .restartLocal(usable, .notRunning))
        XCTAssertEqual(plan(.usable(usable), mode: local, service: .notLoaded), .restartLocal(usable, .notRunning))
    }

    /// Review item 6: a Hermes that passes readiness and then dies is not restarted forever.
    func testAHermesThatKeepsStoppingIsPausedAndShown() {
        let usable = installation()
        let looping = record(commit: "b", launchedSecondsAgo: 60, launches: [1_500, 900, 60])
        XCTAssertEqual(
            plan(.usable(usable), mode: local, startedSecondsAgo: nil, record: looping),
            .surface(.localHermesKeepsStopping(launches: 3))
        )
        let old = record(commit: "b", launchedSecondsAgo: 60, launches: [4_000, 3_000, 60])
        XCTAssertEqual(plan(.usable(usable), mode: local, startedSecondsAgo: nil, record: old), .restartLocal(usable, .notRunning))
    }

    /// A probe that cannot read launchd must never become a restart on every refresh.
    func testAnUnreadableServiceStateChangesNothing() {
        XCTAssertEqual(plan(.usable(installation()), mode: local, service: .unknown), .keep)
    }

    /// Review item 7: Desktop stopped between writing the agent and restarting it.
    func testRunningArgumentsThatDifferFromTheAgentFileAreReloaded() {
        let usable = installation()
        let bundledArguments = ["/m/current/hermes_server/bin/hermes-server", "serve", "--host", "127.0.0.1", "--port", "9119"]
        XCTAssertEqual(
            plan(.usable(usable), mode: local,
                 service: .running(startedAt: now.addingTimeInterval(-10), arguments: bundledArguments),
                 agentArguments: localArguments),
            .reloadAgent(recording: usable)
        )
        XCTAssertEqual(
            plan(.usable(usable), mode: .bundled, enabled: false,
                 service: .running(startedAt: now.addingTimeInterval(-10), arguments: localArguments),
                 agentArguments: bundledArguments),
            .reloadAgent(recording: nil)
        )
        XCTAssertEqual(
            plan(.usable(usable), mode: local,
                 service: .running(startedAt: now.addingTimeInterval(-10), arguments: localArguments),
                 agentArguments: localArguments,
                 record: record(commit: "b", launchedSecondsAgo: 11, startedSecondsAgo: 10)),
            .keep
        )
    }

    /// Review item 4: an older or loosened launcher is rewritten, not a reason to stop recognising.
    func testAnOutdatedLauncherIsRepairedWithoutARestart() {
        XCTAssertEqual(
            plan(.usable(installation()), mode: local, launcherCurrent: false),
            .repairLauncher(executable: executable)
        )
    }

    func testLaunchctlPrintIsReadForThePidArgumentsOrAnExplicitStop() {
        typealias Inspector = DesktopLaunchdHermesServiceProcessInspector<SystemOutputCommandRunner>
        let started = Date(timeIntervalSince1970: 1_790_000_000)
        let text = "gui/501/x = {\n\tstate = running\n\tprogram = /a\n\targuments = {\n\t\t/a b\n\t\tserve\n\t}\n\tpid = 4242\n}"
        XCTAssertEqual(
            Inspector.process(fromLaunchctlPrint: text, startDate: { $0 == 4242 ? started : nil }),
            .running(startedAt: started, arguments: ["/a b", "serve"])
        )
        XCTAssertEqual(
            Inspector.process(fromLaunchctlPrint: "gui/501/x = {\n\tstate = not running\n}", startDate: { _ in nil }),
            .stopped
        )
        XCTAssertEqual(Inspector.process(fromLaunchctlPrint: "garbage", startDate: { _ in nil }), .unknown)
        XCTAssertEqual(
            Inspector.process(fromLaunchctlPrint: "\tpid = 4242\n", startDate: { _ in nil }),
            .unknown,
            "a PID whose start time cannot be read is not evidence of anything"
        )
    }

    func testALocalAgentForAnotherExecutableIsRewritten() {
        let usable = installation()
        let other = DesktopHermesRuntimeMode.localHermes(executable: URL(fileURLWithPath: "/Users/x/.hermes/hermes-agent/venv/bin/hermes"))
        XCTAssertEqual(plan(.usable(usable), mode: other), .switchToLocal(usable))
    }

    func testUnsupportedIsShownAndChangesNothingInEitherMode() {
        let unsupported = DesktopLocalHermesDetection.unsupported(.multipleProfiles, detail: "1 profile(s)")
        let expected = DesktopHermesRuntimePlan.surface(.unsupported(.multipleProfiles, detail: "1 profile(s)"))
        XCTAssertEqual(plan(unsupported), expected)
        XCTAssertEqual(plan(unsupported, mode: local), expected)
        XCTAssertFalse(expected.mutates)
    }

    func testAMacWithoutHermesKeepsTheBundledCopy() {
        XCTAssertEqual(plan(.absent(hermesDataPresent: true)), .keep)
    }

    func testALocalMacWhoseHermesWasRemovedGoesBackToBundled() {
        XCTAssertEqual(plan(.absent(hermesDataPresent: true), mode: local), .restoreBundled(localUsable: false))
        XCTAssertEqual(
            plan(.absent(hermesDataPresent: true), mode: local, fallback: false),
            .surface(.localHermesMissingWithoutFallback)
        )
    }

    func testAnAgentDesktopDidNotWriteIsNeverTouched() {
        XCTAssertEqual(plan(.usable(installation()), mode: .unrecognised), .keep)
        XCTAssertEqual(plan(.usable(installation()), mode: .absent), .keep)
    }

    /// 2026-09-21: `.keep` here left a committed installation with no Hermes until an operator
    /// bootstrapped it. A bundled job that is not loaded is loaded — with the setting on or off,
    /// with or without a usable local Hermes, and without waiting for a checkout update.
    func testABundledMacWhoseServiceIsNotLoadedIsLoadedAgain() {
        XCTAssertEqual(plan(.usable(installation()), service: .notLoaded), .loadAgent)
        XCTAssertEqual(plan(.absent(hermesDataPresent: false), service: .notLoaded), .loadAgent)
        XCTAssertEqual(plan(nil, enabled: false, service: .notLoaded), .loadAgent)
        XCTAssertEqual(plan(.usable(installation()), updateInProgress: true, service: .notLoaded), .loadAgent)
        XCTAssertTrue(DesktopHermesRuntimePlan.loadAgent.mutates)
        // A stopped (loaded) bundled job is launchd's to restart; an unknown reading changes nothing.
        XCTAssertEqual(plan(nil, enabled: false, service: .stopped), .keep)
        XCTAssertEqual(plan(nil, enabled: false, service: .unknown), .keep)
        // Local mode keeps its own crash-loop-bounded restart.
        XCTAssertEqual(
            plan(.usable(installation()), mode: local, service: .notLoaded),
            .restartLocal(installation(), .notRunning)
        )
    }

    func testWithTheSettingOffALoadRunsEveryRefreshAndAReloadOncePerLaunch() {
        XCTAssertTrue(DesktopManagedRecoveryRuntime.runsWhileDisabled(.loadAgent, checkRunningAgent: false))
        XCTAssertTrue(DesktopManagedRecoveryRuntime.runsWhileDisabled(.reloadAgent(recording: nil), checkRunningAgent: true))
        XCTAssertFalse(DesktopManagedRecoveryRuntime.runsWhileDisabled(.reloadAgent(recording: nil), checkRunningAgent: false))
        XCTAssertFalse(DesktopManagedRecoveryRuntime.runsWhileDisabled(.keep, checkRunningAgent: true))
    }
}

// MARK: - Launcher and LaunchAgent

final class DesktopLocalHermesLaunchTests: XCTestCase {
    func testPMLaunchAgentIsRecognisedAndRollbackRestoresLegacyFilesExactly() throws {
        let home = try LocalHermesHome()
        let layout = try DesktopManagedInstallLayout(root: home.root.appendingPathComponent("Managed"),
            launchAgentsRoot: home.root.appendingPathComponent("Library/LaunchAgents"))
        let installer = DesktopManagedInstaller(layout: layout)
        _ = try installer.ensureHermesSessionToken()
        let legacy = try XCTUnwrap(home.detect().installation)
        _ = try installer.writeLocalHermesLaunchAgent(legacy)
        let original = try Data(contentsOf: layout.hermesLaunchAgent)
        let originalScript = try Data(contentsOf: layout.localHermesLauncher)
        let token = try Data(contentsOf: layout.hermesSessionToken)
        try home.write(".hermes/hermes-agent/.hermes/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o755)
        let pm = try XCTUnwrap(home.detect().installation)
        let change = try installer.prepareLocalHermesRuntime(pm)
        XCTAssertEqual(try installer.currentHermesRuntimeMode(), .localHermes(executable: pm.executable))
        XCTAssertTrue(installer.localHermesLauncherIsCurrent(executable: pm.executable))
        let env = try installer.localHermesLaunchAgent(for: pm).environmentVariables()
        XCTAssertNil(env["VIRTUAL_ENV"])
        XCTAssertTrue(try XCTUnwrap(env["PATH"]).hasPrefix(pm.executable.deletingLastPathComponent().path + ":"))
        XCTAssertEqual(env["HERMES_HOME"], pm.hermesHome.path)
        XCTAssertEqual(env["HERMES_SESSION_TOKEN_FILE"], layout.hermesSessionToken.path)
        XCTAssertTrue(Self.shlexJoin(installer.localHermesLaunchAgent(for: pm).programArguments).contains("hermes serve"))
        try installer.rollbackHermesRuntimeSwitch(change)
        XCTAssertEqual(try Data(contentsOf: layout.hermesLaunchAgent), original)
        XCTAssertEqual(try Data(contentsOf: layout.localHermesLauncher), originalScript)
        XCTAssertEqual(try Data(contentsOf: layout.hermesSessionToken), token)
    }

    private static let token = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123456"

    func testTheLauncherHandsTheTokenFromTheFileToHermesAndExecsIt() throws {
        let sandbox = try LauncherSandbox()
        let result = try sandbox.run(arguments: sandbox.expectedArguments)

        XCTAssertEqual(result.status, 0, result.error)
        XCTAssertEqual(result.output, "\(Self.token)|serve --host 127.0.0.1 --port 9119 --profile default|unset")
    }

    func testTheLauncherRefusesATokenFileOthersCanRead() throws {
        let sandbox = try LauncherSandbox()
        try FileManager.default.setAttributes([.posixPermissions: 0o644], ofItemAtPath: sandbox.tokenFile.path)

        let result = try sandbox.run(arguments: sandbox.expectedArguments)

        XCTAssertEqual(result.status, DesktopLocalHermesLauncher.exitConfiguration)
        XCTAssertEqual(result.output, "", "Hermes must not start without a private token")
    }

    func testTheLauncherRefusesAMalformedToken() throws {
        let sandbox = try LauncherSandbox(token: "not a token")
        let result = try sandbox.run(arguments: sandbox.expectedArguments)

        XCTAssertEqual(result.status, DesktopLocalHermesLauncher.exitConfiguration)
        XCTAssertEqual(result.output, "")
    }

    func testTheLauncherIsNotAGeneralPurposeTokenWrapper() throws {
        let sandbox = try LauncherSandbox()
        let result = try sandbox.run(arguments: ["/bin/echo", "serve", "--host", "127.0.0.1", "--port", "9119"])

        XCTAssertEqual(result.status, DesktopLocalHermesLauncher.exitUsage)
        XCTAssertEqual(result.output, "")
    }

    func testTheLauncherRefusesAPathItCannotQuote() {
        XCTAssertThrowsError(try DesktopLocalHermesLauncher.script(
            executable: URL(fileURLWithPath: "/Users/o'brien/.hermes/hermes-agent/venv/bin/hermes")
        ))
    }

    func testTheLaunchAgentRunsTheOwnersHermesWithTheManagedContract() throws {
        let installation = DesktopLocalHermesInstallation(
            executable: URL(fileURLWithPath: "/Users/bs/.hermes/hermes-agent/venv/bin/hermes"),
            checkoutRoot: URL(fileURLWithPath: "/Users/bs/.hermes/hermes-agent"),
            hermesHome: URL(fileURLWithPath: "/Users/bs/.hermes"),
            commit: String(repeating: "1", count: 40),
            version: "0.21.3",
            identityChangedAt: Date()
        )
        let managed = "/Users/bs/Library/Application Support/Hermes Go/Managed"
        let agent = DesktopLocalHermesLaunchAgent(
            launcher: URL(fileURLWithPath: "\(managed)/bin/hermes-local-serve"),
            installation: installation,
            sessionTokenFile: URL(fileURLWithPath: "\(managed)/secrets/hermes-session-token"),
            standardOutput: URL(fileURLWithPath: "\(managed)/logs/hermes-server.log"),
            standardError: URL(fileURLWithPath: "\(managed)/logs/hermes-server.error.log")
        )
        let object = try XCTUnwrap(PropertyListSerialization.propertyList(
            from: agent.encodedPropertyList(), options: [], format: nil
        ) as? [String: Any])

        XCTAssertEqual(object["Label"] as? String, "com.hermesgo.hermes-server")
        let arguments = try XCTUnwrap(object["ProgramArguments"] as? [String])
        XCTAssertEqual(arguments, [
            "\(managed)/bin/hermes-local-serve",
            "/Users/bs/.hermes/hermes-agent/venv/bin/hermes",
            "serve", "--host", "127.0.0.1", "--port", "9119",
        ])
        XCTAssertEqual(object["EnvironmentVariables"] as? [String: String], [
            "HERMES_HOME": "/Users/bs/.hermes",
            "HERMES_DESKTOP": "1",
            "HERMES_SESSION_TOKEN_FILE": "\(managed)/secrets/hermes-session-token",
            "PATH": "/Users/bs/.hermes/hermes-agent/venv/bin:" + DesktopHermesRuntimeContract.searchPath,
            "VIRTUAL_ENV": "/Users/bs/.hermes/hermes-agent/venv",
        ])
        // upstream `hermes update` restarts a launchd job through `launchctl kickstart` only when
        // `shlex.join(ProgramArguments)` contains "hermes serve"; otherwise it kills the process and
        // respawns a detached copy on our port without our token.
        XCTAssertTrue(Self.shlexJoin(arguments).contains("hermes serve"), Self.shlexJoin(arguments))
    }

    /// Python's `shlex.join`, which is what upstream matches against.
    private static func shlexJoin(_ arguments: [String]) -> String {
        arguments.map { value in
            value.range(of: "^[A-Za-z0-9_@%+=:,./-]+$", options: .regularExpression) != nil
                ? value
                : "'" + value.replacingOccurrences(of: "'", with: "'\"'\"'") + "'"
        }.joined(separator: " ")
    }
}

// MARK: - Setting and presentation

final class DesktopLocalHermesPresentationTests: XCTestCase {
    func testTheRuntimeIsOnUnlessTurnedOff() throws {
        let suite = "hermes-local-runtime-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let bundle = Bundle(for: Self.self)

        // Owner decision 2026-09-22: one Hermes per Mac, so nothing configured means on.
        XCTAssertTrue(DesktopLocalHermesRuntimeSetting.defaultValue)
        XCTAssertTrue(DesktopLocalHermesRuntimeSetting.isEnabled(environment: [:], defaults: defaults, bundle: bundle))
        XCTAssertFalse(DesktopLocalHermesRuntimeSetting.isEnabled(
            environment: [DesktopLocalHermesRuntimeSetting.environmentKey: "0"],
            defaults: defaults,
            bundle: bundle
        ))
        DesktopLocalHermesRuntimeSetting.chooseBundled(defaults: defaults)
        XCTAssertFalse(
            DesktopLocalHermesRuntimeSetting.isEnabled(environment: [:], defaults: defaults, bundle: bundle),
            "choosing the bundled Hermes must persist as the setting turned off"
        )
        XCTAssertTrue(DesktopLocalHermesRuntimeSetting.isEnabled(
            environment: [DesktopLocalHermesRuntimeSetting.environmentKey: "1"],
            defaults: defaults,
            bundle: bundle
        ))
        defaults.set(true, forKey: DesktopLocalHermesRuntimeSetting.defaultsKey)
        XCTAssertTrue(DesktopLocalHermesRuntimeSetting.isEnabled(environment: [:], defaults: defaults, bundle: bundle))
    }

    /// Review finding 1: a fresh managed install must not adopt the half-installed Hermes an
    /// unfinished Hermes GO install left behind, even though detection reads it as usable.
    func testAFreshInstallDoesNotUseAHermesThatHermesGOsOwnInstallHasNotFinished() throws {
        let home = try LocalHermesHome()
        let detector = home.detector()
        let paths = detector.paths
        XCTAssertNotNil(detector.detect().installation)
        let suite = "hermes-install-attempt-\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = DesktopUserDefaultsInstallAttemptStore(defaults: defaults)
        let provider = DesktopLocalHermesRuntimeSetting.freshInstallProvider(
            detector: detector,
            enabled: { true },
            installPending: { DesktopHermesInstallResume.pending(store, paths: $0) }
        )
        XCTAssertNotNil(provider(), "without an unfinished attempt the owner's Hermes is used")

        store.save(DesktopHermesInstallAttempt(
            checkoutPath: paths.checkoutRoot.path,
            checkout: DesktopCheckoutIdentity.read(paths.checkoutRoot),
            startedAt: Date()
        ))
        XCTAssertNil(provider(), "an unfinished Hermes GO install must not become the fresh install's Hermes")

        try home.write(".hermes/hermes-agent/\(DesktopHermesInstallResume.completionMarkerName)", "{}")
        XCTAssertNotNil(provider(), "upstream's completion marker finishes it")
    }

    func testUnsupportedLocalHermesIsARegisteredNonRetryableIssue() {
        let issue = DesktopIssue(code: .localHermesUnsupported, technicalCause: "reason=multipleProfiles token=abc")

        XCTAssertEqual(issue.code.rawValue, "HR-MIGRATE-008")
        XCTAssertTrue(issue.detailChinese.contains("第二份"))
        XCTAssertTrue(issue.detailEnglish.contains("second copy"))
        XCTAssertFalse(issue.retryable)
        XCTAssertEqual(issue.recoveryAction, .details)
        XCTAssertTrue(issue.displayChinese.contains("HR-MIGRATE-008"))
        XCTAssertTrue(issue.displayEnglish.contains("HR-MIGRATE-008"))
    }

    func testARuntimeFailureIsARegisteredRetryableIssueWithARedactedCause() {
        let issue = DesktopIssue.hermesRuntimeFailure(DesktopMigrationCoordinatorError.hermesHealthTimedOut)

        XCTAssertEqual(issue.code.rawValue, "HR-MIGRATE-009")
        XCTAssertTrue(issue.summaryChinese.contains("本机 Hermes"))
        XCTAssertTrue(issue.summaryEnglish.contains("this Mac's Hermes"))
        XCTAssertTrue(issue.retryable)
        XCTAssertTrue(issue.sanitizedDiagnostic.contains("hermesHealthTimedOut"))

        let secret = DesktopIssue(code: .localHermesRuntimeFailed, technicalCause: "Authorization: Bearer s3cret")
        XCTAssertFalse(secret.sanitizedDiagnostic.contains("s3cret"))
    }

    /// A job Desktop could not load again is its own registered, retryable code, and the diagnostic
    /// keeps both causes with home-directory names redacted.
    func testAnUnloadedHermesJobIsItsOwnRetryableCodeWithBothCauses() {
        let failure = DesktopServiceRecoveryFailure(
            classification: .hermesReloadFailed,
            operation: "switch-to-local",
            cause: DesktopMigrationCoordinatorError.hermesStopTimedOut,
            recoveryCause: "Bootstrap failed: 5 for /Users/guoshengliang/Library/LaunchAgents/com.hermesgo.hermes-server.plist"
        )
        let issue = DesktopIssue.hermesRuntimeFailure(failure)

        XCTAssertEqual(issue.code.rawValue, "HR-MIGRATE-013")
        XCTAssertEqual(issue.summaryChinese, "Hermes 服务未运行")
        XCTAssertEqual(issue.summaryEnglish, "Hermes service isn't running")
        XCTAssertTrue(issue.detailChinese.contains("自动重试"))
        XCTAssertTrue(issue.detailEnglish.contains("retry automatically"))
        XCTAssertTrue(issue.retryable)
        XCTAssertEqual(issue.recoveryAction, .details)
        XCTAssertTrue(issue.displayChinese.contains("HR-MIGRATE-013"))
        let diagnostic = issue.sanitizedDiagnostic
        XCTAssertTrue(diagnostic.contains("cause=DesktopMigrationCoordinatorError.hermesStopTimedOut"))
        XCTAssertTrue(diagnostic.contains("recovery=Bootstrap failed: 5"))
        XCTAssertFalse(diagnostic.contains("guoshengliang"))
        XCTAssertTrue(diagnostic.contains("/Users/<user>/Library/LaunchAgents"))
        // Accurate whether Desktop stopped the job or found it not loaded: no claim of a restart.
        XCTAssertFalse(issue.detailChinese.contains("重启"))
        XCTAssertFalse(issue.detailEnglish.contains("restarted"))

        let portInUse = DesktopIssue.hermesRuntimeFailure(DesktopMigrationCoordinatorError.hermesPortInUse)
        XCTAssertEqual(portInUse.code.rawValue, "HR-MIGRATE-014")
        XCTAssertEqual(portInUse.summaryChinese, "Hermes 端口被占用")
        XCTAssertEqual(portInUse.summaryEnglish, "Hermes port in use")
        XCTAssertTrue(portInUse.detailChinese.contains("9119"))
        XCTAssertTrue(portInUse.detailEnglish.contains("port 9119"))
        XCTAssertTrue(portInUse.retryable)
        XCTAssertEqual(portInUse.recoveryAction, .details)
        XCTAssertTrue(portInUse.sanitizedDiagnostic.contains("cause=stage=runtime hermesPortInUse"))

        // A restore that failed but left the job loaded stays HR-MIGRATE-009.
        let restored = DesktopServiceRecoveryFailure(
            classification: .rollbackFailed,
            operation: "switch-to-local",
            cause: DesktopMigrationCoordinatorError.hermesHealthTimedOut,
            recoveryCause: "x"
        )
        XCTAssertEqual(DesktopIssue.hermesRuntimeFailure(restored).code, .localHermesRuntimeFailed)
        // In a managed-upgrade context both classifications are HR-MIGRATE-004 (manual recovery).
        XCTAssertEqual(DesktopIssue.migration(failure, terminalState: nil).code, .migrationRollbackFailed)
        XCTAssertEqual(DesktopIssue.migration(restored, terminalState: nil).code, .migrationRollbackFailed)
    }

    /// Item 12: a Mac left without any Hermes to run is not something retrying fixes.
    func testMissingWithoutFallbackIsItsOwnNonRetryableCode() {
        let issue = DesktopIssue.hermesRuntime(.unchanged(.surface(.localHermesMissingWithoutFallback)))
        XCTAssertEqual(issue?.code.rawValue, "HR-MIGRATE-010")
        XCTAssertEqual(issue?.retryable, false)
        XCTAssertTrue(issue?.detailChinese.contains("重新安装") == true)
        XCTAssertTrue(issue?.detailEnglish.contains("Reinstall") == true)
        XCTAssertEqual(
            DesktopIssue.hermesRuntime(.unchanged(.surface(.localHermesKeepsStopping(launches: 3))))?.code,
            .localHermesRuntimeFailed
        )
    }

    func testPausedAndFallbackUnavailableAreRegisteredNonRetryableCodes() {
        let paused = DesktopIssue.hermesRuntime(.unchanged(.surface(.switchToLocalPaused(commit: String(repeating: "a", count: 40), failures: 2))))
        XCTAssertEqual(paused?.code.rawValue, "HR-MIGRATE-011")
        XCTAssertEqual(paused?.retryable, false)
        XCTAssertTrue(paused?.detailChinese.contains("暂停") == true)
        XCTAssertTrue(paused?.detailEnglish.contains("paused") == true)
        XCTAssertEqual(DesktopIssue.hermesRuntime(.unchanged(.surface(.restoreBundledPaused(failures: 2))))?.code, .localHermesRuntimePaused)
        let intact = DesktopIssue.hermesRuntime(.unchanged(.surface(.bundledFallbackUnavailableLocalIntact)))
        XCTAssertEqual(intact?.code.rawValue, "HR-MIGRATE-012")
        XCTAssertEqual(intact?.retryable, false)
        XCTAssertFalse(intact?.detailChinese.contains("已被移除") == true, "nothing was removed in this case")
        XCTAssertTrue(intact?.detailEnglish.contains("keeps using this Mac's own Hermes") == true)
        XCTAssertEqual(
            DesktopIssue.hermesRuntime(.unchanged(.surface(.dependenciesInconsistent(detail: "x"))))?.code,
            .localHermesUnsupported
        )
    }

    /// Item 12: detection details name paths under a person's home; diagnostics must not.
    func testDiagnosticsDoNotCarryTheHomeDirectoryName() {
        let issue = DesktopIssue(
            code: .localHermesUnsupported,
            technicalCause: "reason=nonStandardLocation a hermes entrypoint at /Users/guoshengliang/.local/bin/hermes"
        )
        XCTAssertFalse(issue.sanitizedDiagnostic.contains("guoshengliang"))
        XCTAssertTrue(issue.sanitizedDiagnostic.contains("/Users/<user>/.local/bin/hermes"))
        XCTAssertEqual(SecretRedactor.redact("/Users/Shared/x"), "/Users/Shared/x")
    }

    /// Item 5: with the setting off and no local agent, nothing is detected and launchd is not asked.
    func testTheSettingOffDoesNoWorkOnABundledMac() throws {
        let home = try LocalHermesHome()
        let paths = try DesktopManagedBootstrapPaths(homeDirectory: home.root)
        let layout = try DesktopManagedInstallLayout(root: paths.managedRoot, launchAgentsRoot: paths.launchAgentsRoot)
        try DesktopManagedInstaller(layout: layout).writeBundledAgentForTesting(layout: layout, hermesHome: paths.hermesHome)
        let runtime = try DesktopManagedRecoveryRuntime(account: InertBindingCoordinator(), paths: paths)

        XCTAssertFalse(runtime.hermesAgentLooksLocal)
        let observation = try runtime.observeHermesRuntime(detector: home.detector(), enabled: false)
        XCTAssertNil(observation.detection)
        XCTAssertEqual(observation.service, .unknown)
        XCTAssertEqual(DesktopHermesRuntimePlanner.plan(observation), .keep)
    }

    func testReconciliationOutcomesMapToIssues() {
        XCTAssertNil(DesktopIssue.hermesRuntime(.notInstalled))
        XCTAssertNil(DesktopIssue.hermesRuntime(.unchanged(.keep)))
        XCTAssertNil(DesktopIssue.hermesRuntime(.restoredBundled))
        XCTAssertNil(DesktopIssue.hermesRuntime(.loadedAgent))
        XCTAssertEqual(
            DesktopIssue.hermesRuntime(.unchanged(.surface(.unsupported(.customHermesHome, detail: "x"))))?.code,
            .localHermesUnsupported
        )
        XCTAssertEqual(
            DesktopIssue.hermesRuntime(.unchanged(.surface(.localHermesMissingWithoutFallback)))?.code,
            .localHermesMissingWithoutFallback
        )
    }

    /// A fresh install on a Mac that already has Hermes it cannot use would be a second copy.
    func testOnlyAFreshInstallIsBlockedAndOnlyWhenTheRuntimeIsOn() {
        let unsupported = DesktopLocalHermesDetection.unsupported(.multipleProfiles, detail: "x")
        XCTAssertEqual(
            DesktopIssue.localHermesInstallBlock(unsupported, freshInstall: true, localRuntimeEnabled: true)?.code,
            .localHermesUnsupported
        )
        XCTAssertEqual(
            DesktopIssue.localHermesInstallBlock(.absent(hermesDataPresent: true), freshInstall: true, localRuntimeEnabled: true)?.code,
            .localHermesUnsupported
        )
        XCTAssertNil(DesktopIssue.localHermesInstallBlock(unsupported, freshInstall: false, localRuntimeEnabled: true))
        XCTAssertNil(DesktopIssue.localHermesInstallBlock(unsupported, freshInstall: true, localRuntimeEnabled: false))
        XCTAssertNil(DesktopIssue.localHermesInstallBlock(.absent(hermesDataPresent: false), freshInstall: true, localRuntimeEnabled: true))
    }

}

/// The app target cannot be imported into tests, so the wiring is asserted on its source — the same
/// weaker-but-only check `ManagedSchemaWiringTests` explains.
final class LocalHermesWiringTests: XCTestCase {
    func testTheRefreshReconcilesTheRuntimeAndTheWindowShowsIt() throws {
        let model = try appSource("DesktopViewModel.swift")
        XCTAssertTrue(model.contains("await refreshHermesRuntime()"), "nothing reconciles the Hermes runtime")
        XCTAssertTrue(
            model.contains("guard enabled || runtime.hermesAgentLooksLocal else"),
            "with the setting off the refresh must not detect, ask launchd, or report errors"
        )
        XCTAssertTrue(
            model.contains("runtime.reconcileWhileDisabled(detector: detector, checkRunningAgent: checkRunningAgent)"),
            "with the setting off, an interrupted rollback is never finished"
        )
        XCTAssertTrue(model.contains("runtime.reconcileHermesRuntime(detector: detector, enabled: enabled)"))
        XCTAssertTrue(model.contains("localHermesInstallBlock(for: installation)"), "fresh managed install is not gated")
        XCTAssertTrue(model.contains("localHermesInstallBlock(for: machine.installation)"), "fresh component install is not gated")
        XCTAssertTrue(try appSource("DesktopConnectionSetupView.swift").contains("model.localHermesIssue"))
    }

    private func appSource(_ name: String) throws -> String {
        let packageRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        return try String(
            contentsOf: packageRoot.appendingPathComponent("Sources/HermesGoDesktop/\(name)"),
            encoding: .utf8
        )
    }
}

// MARK: - Fixtures

private final class LocalHermesHome {
    static let commit = "17b5df02f2a729d8f46fbbf78cfc1f5a8cf0f121"
    let root: URL

    init(installed: Bool = true, version: String = "0.21.3") throws {
        root = URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent("local-hermes-\(UUID().uuidString)", isDirectory: true)
            .resolvingSymlinksInPath()
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: root.path)
        guard installed else { return }
        try write(".hermes/hermes-agent/.git/HEAD", "ref: refs/heads/main\n")
        try write(".hermes/hermes-agent/.git/refs/heads/main", Self.commit + "\n")
        try write(".hermes/hermes-agent/hermes_cli/__init__.py", "\"\"\"Hermes.\"\"\"\n\n__version__ = \"\(version)\"\n")
        try write(".hermes/hermes-agent/venv/bin/hermes", "#!/usr/bin/env python3\n", mode: 0o755)
        try write(".hermes/hermes-agent/venv/lib/python3.11/site-packages/hermes_agent-\(version).dist-info/METADATA", "")
    }

    deinit { try? FileManager.default.removeItem(at: root) }

    func path(_ relative: String) -> String { root.appendingPathComponent(relative).path }

    func write(_ relative: String, _ text: String, mode: Int = 0o644) throws {
        let url = root.appendingPathComponent(relative)
        try FileManager.default.createDirectory(
            at: url.deletingLastPathComponent(),
            withIntermediateDirectories: true,
            attributes: [.posixPermissions: 0o755]
        )
        try Data(text.utf8).write(to: url)
        try FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: url.path)
    }

    func touch(_ relative: String, _ date: Date) throws {
        try FileManager.default.setAttributes([.modificationDate: date], ofItemAtPath: path(relative))
    }

    func prepareStampedPM(overrides: [String: Any] = [:]) throws {
        // v0.22.5 source_stamp.py's identity shape; the lazy __init__ must never execute.
        try write(".hermes/hermes-agent/hermes_cli/__init__.py", "__version__: str\nraise RuntimeError('must not import')\n")
        try write(".hermes/hermes-agent/.hermes/bin/hermes", "#!/bin/sh\nexit 0\n", mode: 0o755)
        var stamp: [String: Any] = ["schemaVersion": 2, "commit": Self.commit, "baseVersion": "0.22.5",
                                   "source": "git", "updateMechanism": "self", "payload": "bootstrap",
                                   "dirty": false, "adoptedAt": "2026-10-25T00:00:00Z"]
        stamp.merge(overrides) { _, new in new }
        let data = try JSONSerialization.data(withJSONObject: stamp, options: [.sortedKeys])
        try write(".hermes/hermes-agent/install-stamp.json", String(decoding: data, as: UTF8.self))
    }

    func prepareDashboard(version: String = "1.0.2", extra: [String] = []) throws {
        try prepareStampedPM()
        let runtime = ".hermes/runtimes/hermes-agent-1.0.2"
        let entry = runtime + "/.venv/bin/hermes"
        try write(entry, "#!/bin/sh\nexit 1", mode: 0o711)
        let stamp: [String: Any] = ["schemaVersion": 2, "source": "local", "commit": "",
            "baseVersion": version, "updateMechanism": "external", "payload": "bootstrap"]
        try write(runtime + "/install-stamp.json", String(decoding: JSONSerialization.data(withJSONObject: stamp), as: UTF8.self))
        try writeLaunchAgent("ai.hermes.dashboard.plist", ["Label": "ai.hermes.dashboard",
            "ProgramArguments": [path(entry), "dashboard", "--host", "127.0.0.1", "--port", "9119",
                                 "--skip-build", "--isolated"] + extra])
    }

    func writeLaunchAgent(_ name: String, _ object: [String: Any]) throws {
        let data = try PropertyListSerialization.data(fromPropertyList: object, format: .xml, options: 0)
        try write("Library/LaunchAgents/\(name)", String(decoding: data, as: UTF8.self))
    }

    func detector(environment: [String: String] = [:]) -> DesktopLocalHermesDetector {
        DesktopLocalHermesDetector(
            paths: try! DesktopLocalHermesPaths(
                homeDirectory: root,
                systemEntrypoints: [root.appendingPathComponent("sys/hermes")]
            ),
            environment: environment
        )
    }

    func detect(environment: [String: String] = [:]) -> DesktopLocalHermesDetection {
        detector(environment: environment).detect()
    }

    func reason(environment: [String: String] = [:]) -> DesktopLocalHermesUnsupportedReason? {
        if case .unsupported(let reason, _) = detect(environment: environment) { return reason }
        return nil
    }
}

private struct LauncherSandbox {
    let root: URL
    let launcher: URL
    let executable: URL
    let tokenFile: URL

    init(token: String = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123456") throws {
        root = URL(fileURLWithPath: NSTemporaryDirectory())
            .appendingPathComponent("local-hermes-launcher-\(UUID().uuidString)", isDirectory: true)
            .resolvingSymlinksInPath()
        let bin = root.appendingPathComponent("hermes-agent/venv/bin", isDirectory: true)
        try FileManager.default.createDirectory(at: bin, withIntermediateDirectories: true)
        executable = bin.appendingPathComponent("hermes")
        // Stands in for Hermes: proves which token and arguments it received, and that the launcher
        // cleared PYTHONPATH the way upstream's own shim does.
        try Data("#!/bin/sh\nprintf '%s|%s|%s' \"$HERMES_DASHBOARD_SESSION_TOKEN\" \"$*\" \"${PYTHONPATH-unset}\"\n".utf8)
            .write(to: executable)
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: executable.path)
        launcher = root.appendingPathComponent("hermes-local-serve")
        try DesktopLocalHermesLauncher.script(executable: executable).write(to: launcher)
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: launcher.path)
        tokenFile = root.appendingPathComponent("hermes-session-token")
        try Data(token.utf8).write(to: tokenFile)
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: tokenFile.path)
    }

    var expectedArguments: [String] {
        [executable.path, "serve", "--host", "127.0.0.1", "--port", "9119"]
    }

    func run(arguments: [String]) throws -> (status: Int32, output: String, error: String) {
        let process = Process()
        process.executableURL = launcher
        process.arguments = arguments
        process.environment = [
            "HERMES_SESSION_TOKEN_FILE": tokenFile.path,
            "PYTHONPATH": "/should/be/cleared",
            "PATH": "/usr/bin:/bin",
        ]
        let output = Pipe()
        let error = Pipe()
        process.standardOutput = output
        process.standardError = error
        try process.run()
        process.waitUntilExit()
        return (
            process.terminationStatus,
            String(decoding: output.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self),
            String(decoding: error.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
        )
    }
}

private extension DesktopManagedInstaller {
    /// A committed bundled agent, as a v1 migration leaves it.
    func writeBundledAgentForTesting(layout: DesktopManagedInstallLayout, hermesHome: URL) throws {
        _ = try ensureHermesSessionToken()
        let manifest = DesktopReleaseManifest(
            releaseVersion: "1.2.3",
            channel: "internal",
            architecture: "arm64",
            minimumMacOS: "14.0",
            createdAt: "2026-09-01T00:00:00Z",
            expiresAt: "2026-09-20T00:00:00Z",
            artifacts: [
                .init(component: .hermesServer, version: "0.21.0",
                      fileName: "Hermes-Server-0.21.0-arm64.tar.gz", entrypoint: "bin/hermes-server",
                      downloadURL: "https://downloads.example/Hermes-Server-0.21.0-arm64.tar.gz",
                      sizeBytes: 1, sha256: String(repeating: "a", count: 64)),
                .init(component: .connector, version: "0.2.0",
                      fileName: "Hermes-Connector-0.2.0-arm64.tar.gz", entrypoint: "bin/hermes-connector",
                      downloadURL: "https://downloads.example/Hermes-Connector-0.2.0-arm64.tar.gz",
                      sizeBytes: 1, sha256: String(repeating: "b", count: 64)),
            ]
        )
        _ = try writeHermesLaunchAgent(
            DesktopHermesServerLaunchAgent(
                hermesExecutable: layout.currentRelease.appendingPathComponent("hermes_server/bin/hermes-server"),
                hermesHome: hermesHome,
                runtimeContract: .serveV1,
                sessionTokenFile: layout.hermesSessionToken,
                standardOutput: layout.logsRoot.appendingPathComponent("hermes-server.log"),
                standardError: layout.logsRoot.appendingPathComponent("hermes-server.error.log")
            ),
            manifest: manifest
        )
    }
}

private struct InertBindingCoordinator: DesktopBindingCoordinating {
    func beginBinding(retryingTerminalBindingID: String?, retryingTerminalGeneration: Int?) async throws
        -> DesktopBindingPreparation { throw AccountClientError.transport }
    func refresh() async throws -> DesktopAccountState { .signedOut }
    func confirmBinding() async throws -> DesktopAccountState { .signedOut }
}
