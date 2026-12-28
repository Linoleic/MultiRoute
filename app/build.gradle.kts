import java.io.StringReader
import java.util.Properties
import java.security.MessageDigest

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Signing credentials live in keystore.properties (untracked, see .gitignore). The contents are read
// through a provider so the configuration cache tracks them as an input: adding, editing or removing
// the file invalidates the cached configuration instead of silently reusing an earlier signing
// decision - which is how a CI release once ended up debug-signed even though the keystore was there.
val keystoreText = providers
    .fileContents(rootProject.layout.projectDirectory.file("keystore.properties"))
    .asText
    .orNull
val keystoreProperties = Properties()
keystoreText?.let { keystoreProperties.load(StringReader(it)) }
val releaseStoreFile = rootProject.file(
    keystoreProperties.getProperty("storeFile") ?: "multiroute-release.jks"
)
// The keystore binary itself can only be probed for existence here; in practice adding
// keystore.properties is what enables signing, and that file is tracked by the provider above.
val hasReleaseKeystore = keystoreText != null && releaseStoreFile.exists()

/** Most recent git tag reachable from HEAD, or [fallback] when the checkout carries no tags. */
fun latestGitTag(fallback: String): String {
    val described = try {
        providers.exec {
            commandLine("git", "describe", "--tags", "--abbrev=0")
            isIgnoreExitValue = true
        }.standardOutput.asText.getOrElse("").trim()
    } catch (_: Throwable) {
        ""
    }
    return described.ifEmpty { fallback }
}

/**
 * The version name a release tag refers to. Both the plain `v1.2.3` form and the
 * `<versionCode>-<versionName>` form that the Xposed module repository indexes are accepted, so the
 * same tag can be used here and there.
 */
fun versionNameFromTag(tag: String): String =
    tag.substringAfter('-', tag).let { if (it == tag) tag.removePrefix("v") else it }

/** Only tags pointing at HEAD pin the history. A nearby ancestor tag must not pin branch builds. */
fun exactReleaseTag(): String? {
    val tags = try {
        providers.exec {
            commandLine("git", "tag", "--points-at", "HEAD", "--list", "[0-9]*-[0-9]*")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().lineSequence()
            .filter { it.matches(Regex("""[0-9]+-[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.-]+)?""")) }
            .toList()
    } catch (_: Exception) {
        return null
    }
    if (tags.size < 2) return tags.singleOrNull()
    val requested = providers.environmentVariable("GITHUB_REF").orNull
        ?.takeIf { it.startsWith("refs/tags/") }?.removePrefix("refs/tags/")
    return tags.firstOrNull { it == requested }
        ?: latestGitTag("").takeIf { it in tags }
        ?: error("Multiple release tags point at HEAD. Supply GITHUB_REF=refs/tags/<tag>.")
}

fun versionCommitCount(tagged: Boolean): Int {
    // The manifest commit after a release must never change the APK on a rerun.
    val refs = if (tagged) listOf("HEAD") else listOf("origin/master", "HEAD")
    val counts = refs.mapNotNull { ref ->
        try {
            providers.exec {
                commandLine("git", "rev-list", "--count", ref)
                isIgnoreExitValue = true
            }.standardOutput.asText.getOrElse("").trim().toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Throwable) {
            null
        }
    }
    return counts.maxOrNull() ?: if (tagged) error("Cannot count release history") else 1
}

fun isWorkTreeDirty(): Boolean = try {
    providers.exec {
        commandLine("git", "status", "--porcelain")
        isIgnoreExitValue = true
    }.standardOutput.asText.getOrElse("").trim().isNotEmpty()
} catch (_: Throwable) {
    false
}

/**
 * Release tags use their own history. Other builds use the larger upstream/HEAD count.
 *
 * - Taking the larger count keeps local commits reflected before a push. A fork with more commits
 *   can therefore have a different code from the upstream build.
 * - The offset keeps the code above every number this project has shipped under any earlier scheme, so
 *   an update is never mistaken for a downgrade.
 * - A working tree with uncommitted changes is named `-local`, and both fields can be overridden for
 *   builds that need their own numbering:
 *       ./gradlew assembleRelease -PmultiRouteVersionName=1.0.0-fork -PmultiRouteVersionCode=19999
 *
 * The exact revision is additionally identified by `HOOK_BUILD_ID` below.
 */
val versionCodeOffset = 10000
val fallbackVersionName = "1.0.0"
val pinnedTag = exactReleaseTag()
val releaseVersionName = versionNameFromTag(pinnedTag ?: latestGitTag(fallbackVersionName))
val appVersionName = (findProperty("multiRouteVersionName") as String?)?.takeIf { it.isNotBlank() }
    ?: if (isWorkTreeDirty()) "$releaseVersionName-local" else releaseVersionName
val appVersionCode = (findProperty("multiRouteVersionCode") as String?)?.toIntOrNull()
    ?: (versionCodeOffset + versionCommitCount(pinnedTag != null))

/**
 * Short source fingerprint of this build: `<git-sha>[-dirty]`.
 *
 * Used to detect that system_server still executes an older module build: a System Framework scoped
 * module cannot be hot-reloaded, so after installing an APK the running hook code may silently lag
 * behind. Unlike the version fields this reflects the exact revision, including uncommitted changes.
 */
fun getGitBuildId(): String {
    val sha = try {
        providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
            isIgnoreExitValue = true
        }.standardOutput.asText.getOrElse("").trim()
    } catch (_: Throwable) {
        ""
    }
    val dirty = try {
        providers.exec {
            commandLine("git", "status", "--porcelain")
            isIgnoreExitValue = true
        }.standardOutput.asText.getOrElse("").trim().isNotEmpty()
    } catch (_: Throwable) {
        false
    }
    return sha.ifEmpty { "unknown" } + if (dirty) "-dirty" else ""
}

// Separate source fingerprint: two local builds at the same dirty Git revision can differ.
val hotspotHookDigest = MessageDigest.getInstance("SHA-256").apply {
    listOf(
        "hook/MultiRouteModule.kt", "hook/NetworkAgentRegistry.kt", "hook/TetheringUpstreamController.kt",
        "hook/TetheringUpstreamHookHandler.kt",
        "util/HotspotUpstreamPolicy.kt", "util/HotspotHookState.kt"
    ).forEach { relative ->
        update(relative.toByteArray(Charsets.UTF_8))
        update(providers.fileContents(layout.projectDirectory.file("src/main/java/com/multiroute/$relative"))
            .asText.get().toByteArray(Charsets.UTF_8))
    }
}.digest().joinToString("") { "%02x".format(it) }.take(16)

android {
    namespace = "com.multiroute"
    compileSdk = 37
    defaultConfig {
        // The Xposed module repository only accepts an application id whose namespace the author can
        // prove ownership of: `com.multiroute` would need multiroute.com, which is not ours, so the
        // GitHub namespace is used instead. `namespace` deliberately stays `com.multiroute`, so no code
        // or class is renamed and META-INF/xposed/java_init.list keeps working unchanged.
        applicationId = "io.github.linoleic.multiroute"
        // Android 11 is the real floor: the interfaces the module hooks (getMobileDataPreferredUids and
        // friends) do not exist below it, so installing on an older release could only ever fail.
        minSdk = 30
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersionCode
        versionName = appVersionName
        // Baked into BuildConfig so the hook code can publish the identity of the code that is actually
        // loaded inside system_server. Unlike versionCode this also changes for local uncommitted builds,
        // which is what makes "an update has not been applied yet" detectable during development.
        buildConfigField("String", "HOOK_BUILD_ID", "\"${getGitBuildId()}\"")
        buildConfigField("String", "HOTSPOT_HOOK_BUILD_ID", "\"$hotspotHookDigest\"")
    }

    signingConfigs {
        create("release") {
            if (hasReleaseKeystore) {
                storeFile = releaseStoreFile
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 is required, not merely nice to have: without it the dex is ~42 MB, which APK
            // compression used to hide - but once minSdk reaches 30 the dex is stored uncompressed and
            // the download grew from 12 MB to 43 MB. The keep rules for the hook entry point, the
            // provider, the models and LibXposed live in proguard-rules.pro.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("debug")
                logger.warn("Warning: Release keystore not found or not configured! Falling back to debug signing config.")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      // Enabled so the hook code can publish the version it was compiled from (BuildConfig.VERSION_CODE),
      // which is what lets the app detect that system_server still runs an older module build.
      buildConfig = true
      shaders = false
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.material.color.utilities)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  // Android's org.json implementation is a throwing stub in local JVM tests.
  testImplementation("org.json:json:20240303")
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Modern LibXposed API
  compileOnly(libs.libxposed.api)
}
