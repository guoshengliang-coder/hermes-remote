import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Increment both values for every APK distributed to testers. Keep versionCode
// strictly increasing so Android always accepts the newer package as an update.
val appVersionCode = 230
val appVersionName = "0.1.229"

// Temporary shared debug identity used by every authorized Hermes Remote build host. The private
// keystore stays outside Git at ~/.android/debug.keystore; only its public certificate digest is
// safe to keep here. This prevents another agent/machine from silently shipping an incompatible APK.
val expectedDebugCertificateSha256 =
    "06C18DFC4A852330654C2DA040A578BCCAB13B71DDE4AC962BB9BC2271DD32C5"
val canonicalDebugKeystore = file("${System.getProperty("user.home")}/.android/debug.keystore")

// Release signing is driven by a gitignored keystore.properties at the repo root.
// When absent (e.g. a fresh clone or CI without secrets), release builds stay unsigned.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

// MissionGo feedback endpoint and SDK token. Same shape as the keystore above: a gitignored local
// file, with environment variables as the CI path. Both absent is a supported state, not an error
// — a fresh clone, another machine, or ordinary CI has neither, and the documented behaviour is
// that the feature is simply not there: the SDK stays uninitialized and no entry point is shown.
// Never fall back to a placeholder token; that ships an app whose every submission 401s, and the
// failure only surfaces in a user's hands.
val missionGoPropsFile = rootProject.file("missiongo.properties")
val missionGoProps = Properties().apply {
    if (missionGoPropsFile.exists()) missionGoPropsFile.inputStream().use { load(it) }
}
fun missionGoSetting(propertyName: String, environmentName: String): String =
    (missionGoProps.getProperty(propertyName) ?: System.getenv(environmentName) ?: "").trim()
val missionGoEndpoint = missionGoSetting("missiongoEndpoint", "MISSIONGO_ENDPOINT")
val missionGoSdkToken = missionGoSetting("missiongoSdkToken", "MISSIONGO_SDK_TOKEN")

fun javaStringLiteral(value: String): String =
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

// Firebase Cloud Messaging client values (HG-94). Same contract as MissionGo above: never in Git,
// no google-services.json and no google-services plugin. Read from the gitignored
// android/local.properties, with environment variables as the CI path. Absent is a supported
// state — every value compiles to "" and the app keeps its periodic-sync fallback (FcmConfig.kt).
val localPropsFile = rootProject.file("local.properties")
val localProps = Properties().apply {
    if (localPropsFile.exists()) localPropsFile.inputStream().use { load(it) }
}
fun fcmSetting(propertyName: String, environmentName: String): String =
    (localProps.getProperty(propertyName) ?: System.getenv(environmentName) ?: "").trim()
val wechatAppId = fcmSetting("hermes.wechat.appId", "HERMES_WECHAT_APP_ID")
val fcmApiKey = fcmSetting("hermes.fcm.apiKey", "HERMES_FCM_API_KEY")
val fcmAppId = fcmSetting("hermes.fcm.appId", "HERMES_FCM_APP_ID")
val fcmProjectId = fcmSetting("hermes.fcm.projectId", "HERMES_FCM_PROJECT_ID")
val fcmSenderId = fcmSetting("hermes.fcm.senderId", "HERMES_FCM_SENDER_ID")

tasks.register("verifyPushConfiguration") {
    group = "verification"
    inputs.property("configured", listOf(fcmApiKey, fcmAppId, fcmProjectId, fcmSenderId).all { it.isNotBlank() })
    doLast { check(inputs.properties["configured"] == true) { "Firebase configuration missing" } }
}

tasks.register("verifyMissionGoConfiguration") {
    group = "verification"
    description = "Fails unless both MissionGo values used by this build are configured."
    inputs.property("endpointConfigured", missionGoEndpoint.isNotEmpty())
    inputs.property("sdkTokenConfigured", missionGoSdkToken.isNotEmpty())
    doLast {
        check(inputs.properties["endpointConfigured"] == true) {
            "MissionGo endpoint is missing; configure missiongoEndpoint or MISSIONGO_ENDPOINT."
        }
        check(inputs.properties["sdkTokenConfigured"] == true) {
            "MissionGo SDK token is missing; configure missiongoSdkToken or MISSIONGO_SDK_TOKEN."
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.hermes.client"
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "com.hermes.remote"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "com.hermes.client.HiltTestRunner"
        // Public product name; keep the application id and update artifact names stable for
        // existing installations.
        manifestPlaceholders["appLabel"] = "Hermes GO"
        buildConfigField("String", "UPDATE_INDEX_URL", "\"https://mrlgs.net/releases/index.json\"")
        buildConfigField("String", "EXPECTED_UPDATE_CERT_SHA256", "\"$expectedDebugCertificateSha256\"")
        buildConfigField(
            "String",
            "MISSIONGO_ENDPOINT",
            javaStringLiteral(missionGoEndpoint),
        )
        buildConfigField(
            "String",
            "MISSIONGO_SDK_TOKEN",
            javaStringLiteral(missionGoSdkToken),
        )
        buildConfigField("String", "WECHAT_APP_ID", javaStringLiteral(wechatAppId))
        buildConfigField("String", "FCM_API_KEY", javaStringLiteral(fcmApiKey))
        buildConfigField("String", "FCM_APP_ID", javaStringLiteral(fcmAppId))
        buildConfigField("String", "FCM_PROJECT_ID", javaStringLiteral(fcmProjectId))
        buildConfigField("String", "FCM_SENDER_ID", javaStringLiteral(fcmSenderId))
    }
    signingConfigs {
        // Do not rely on AGP's environment-dependent default debug keystore lookup. CI runners
        // may redirect ANDROID_USER_HOME and silently sign with a generated key even after the
        // canonical ~/.android/debug.keystore has been verified. Pin every debug APK to the exact
        // file whose certificate is checked below so all authorized build hosts stay compatible.
        getByName("debug") {
            storeFile = canonicalDebugKeystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            // Sign with the release config only when the keystore is present.
            signingConfig = signingConfigs.findByName("release")
        }
        // Beta channel: a separate applicationId + "Hermes Beta" label so testers can run
        // the beta alongside the production app. Cut from the `dev` branch as a GitHub
        // pre-release. Inherits the release signing config.
        create("beta") {
            initWith(getByName("release"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            manifestPlaceholders["appLabel"] = "Hermes GO Beta"
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures { compose = true; buildConfig = true }

    // Let stubbed android.* calls (e.g. android.util.Log) return defaults instead of throwing
    // in local JVM unit tests, so pure logic that mirrors to logcat stays unit-testable.
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric-based screenshot tests render real resources.
        unitTests.isIncludeAndroidResources = true
        // 1327 JVM tests in a single module. Executing them in one fork left the CI runner's
        // other cores idle for the whole test task; half the cores keeps room for the Gradle
        // daemon and the Robolectric sandbox each fork loads.
        unitTests.all {
            // Robolectric downloads its instrumented SDKs separately from Gradle dependencies.
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
            it.maxHeapSize = "1g"
        }
    }

    // Build daemon runs on JBR (JDK 21); emit JVM 17 bytecode for Android.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Keep Gradle's canonical app-debug.apk intact for tooling, and automatically
// stage the tester-facing APK under a stable, versioned filename after each build.
// Sync uses an isolated directory so an older version can never be handed off by mistake.
// Both tasks below read the version and the keystore identity into locals inside their own
// configuration block before any execution-time lambda closes over them. Referring to a script
// property such as `appVersionName` directly from `rename {}` or `doLast {}` makes the lambda hold
// the build script object, which the configuration cache cannot serialize — it fails the build with
// "cannot serialize Gradle script object references".
val stageDebugApk = tasks.register<Sync>("stageDebugApk") {
    group = "distribution"
    description = "Stages the debug APK with its version in the filename."
    val stagedApkName = "Hermes-Remote-$appVersionName-debug.apk"
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    into(layout.buildDirectory.dir("outputs/apk/distribution/debug"))
    rename { stagedApkName }
}

val verifyDebugSigningKey = tasks.register("verifyDebugSigningKey") {
    group = "verification"
    description = "Rejects builds that do not use the shared Hermes Remote debug certificate."
    // Deliberately without declared inputs or outputs: the check must run on every build, so it
    // must never become up-to-date or restorable from the build cache.
    val keystore = canonicalDebugKeystore
    val expectedCertificate = expectedDebugCertificateSha256
    doLast {
        check(keystore.isFile) {
            "Missing shared Hermes Remote debug keystore at ${keystore.path}. " +
                "Ask the project owner for secure provisioning; do not generate a replacement."
        }
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            keystore.inputStream().use { load(it, "android".toCharArray()) }
        }
        val certificate = checkNotNull(keyStore.getCertificate("androiddebugkey")) {
            "Shared debug keystore does not contain androiddebugkey."
        }
        val actual = MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString("") { "%02X".format(it) }
        check(actual == expectedCertificate) {
            "Wrong Hermes Remote debug signing certificate: $actual. " +
                "Expected $expectedCertificate."
        }
    }
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
    dependsOn(verifyDebugSigningKey)
    finalizedBy(stageDebugApk)
}

dependencies {
    implementation("com.tencent.mm.opensdk:wechat-sdk-android:6.8.44")
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.material)
    implementation(libs.navigation.compose)
    implementation("androidx.window:window:1.5.1")
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt 2.59.2 bundles kotlin-metadata-jvm capped at metadata 2.3.0, but Kotlin 2.3.10 emits
    // 2.4.0. Dagger 2.57+ unshades kotlin-metadata-jvm, so pin a matching version on the Hilt
    // processing classpaths (KSP + the plugin's javac aggregation) to read the newer metadata.
    val kotlinMetadataJvm = "org.jetbrains.kotlin:kotlin-metadata-jvm:${libs.versions.kotlin.get()}"
    ksp(kotlinMetadataJvm)
    annotationProcessor(kotlinMetadataJvm)
    kspAndroidTest(kotlinMetadataJvm)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.datastore.preferences)
    implementation(libs.security.crypto)
    implementation(libs.markdown.m3)
    implementation(libs.zxing.embedded)
    implementation(libs.glance.appwidget)
    implementation(libs.missiongo.feedback)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.play.services.base)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.mockk)
    testImplementation(libs.okhttp.mockwebserver)
    // Screenshot tests (JVM, Robolectric-rendered) — run via :app:verifyScreenshots, not the
    // release gate; see ScreenshotTest.kt.
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.hilt.testing)
    androidTestImplementation(libs.androidx.test.runner)
    kspAndroidTest(libs.hilt.compiler)
}
