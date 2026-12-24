package xyz.damt.eqho

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.damt.eqho.data.DictationTriggerMode
import xyz.damt.eqho.data.EqhoSettings
import xyz.damt.eqho.data.ThemeMode
import xyz.damt.eqho.entitlement.EqhoFeature
import xyz.damt.eqho.entitlement.FreeEditionEntitlementProvider
import xyz.damt.eqho.ui.formatBytesMb
import xyz.damt.eqho.ui.hardwareTierForRam
import java.io.File
import java.util.Locale

class CompanionComplianceTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(
            File("."),
            File("app"),
            File("mobile/android/app")
        )
        val found = candidates.firstOrNull { dir ->
            File(dir, "src/main/AndroidManifest.xml").exists() &&
                File(dir, "build.gradle.kts").exists()
        }
        assertNotNull("Could not locate mobile/android/app module directory", found)
        return found!!
    }

    @Test
    fun sourceAndResourcesContainZeroGithubUrls() {
        val appDir = resolveAppDir()
        val javaRoot = File(appDir, "src/main/java")
        val resRoot = File(appDir, "src/main/res")
        val manifestFile = File(appDir, "src/main/AndroidManifest.xml")
        val ffiDirCanonical = File(javaRoot, "xyz/damt/eqho/ffi").canonicalPath
        // Vendored third-party sherpa-onnx Kotlin API carries upstream attribution headers;
        // scanned policy applies to Eqho's own code, like the generated UniFFI bindings.
        val sherpaVendoredDirCanonical = File(javaRoot, "com/k2fsa/sherpa/onnx").canonicalPath

        val filesToScan = mutableListOf<File>()
        if (manifestFile.exists()) {
            filesToScan.add(manifestFile)
        }
        javaRoot.walkTopDown()
            .filter { file ->
                file.isFile &&
                    (file.extension == "kt" || file.extension == "xml") &&
                    !file.canonicalPath.startsWith(ffiDirCanonical) &&
                    !file.canonicalPath.startsWith(sherpaVendoredDirCanonical)
            }
            .forEach { filesToScan.add(it) }

        resRoot.walkTopDown()
            .filter { file -> file.isFile && (file.extension == "kt" || file.extension == "xml") }
            .forEach { filesToScan.add(it) }

        assertTrue("Expected at least 15 app source/resource files to scan", filesToScan.size >= 15)

        // EQ-H4: the one approved GitHub host is Eqho's own model-hosting repo
        // (github.com/damt-xyz/eqho-models, the primary download source for the
        // sherpa models, owner-approved in SPEC-android-0.2.0 section 6). Every
        // other GitHub URL stays a Store compliance violation.
        val forbiddenHost = ("git" + "hub.com").lowercase(Locale.ROOT)
        val allowedModelHost = ("git" + "hub.com/damt-xyz/eqho-models").lowercase(Locale.ROOT)
        for (file in filesToScan) {
            val lower = file.readText().lowercase(Locale.ROOT)
            val outsideAllowedModelHost = lower.replace(allowedModelHost, "")
            assertFalse(
                "Store compliance violation: found forbidden host in ${file.path}",
                outsideAllowedModelHost.contains(forbiddenHost)
            )
        }
    }

    @Test
    fun sourceAndGradleEnforceOneTimeUnlockOnlyWithZeroAdsOrSubscriptions() {
        val appDir = resolveAppDir()
        val srcMainRoot = File(appDir, "src/main")
        val gradleFile = File(appDir, "build.gradle.kts")
        val ffiDirCanonical = File(srcMainRoot, "java/xyz/damt/eqho/ffi").canonicalPath

        val filesToScan = mutableListOf<File>()
        assertTrue("build.gradle.kts must exist", gradleFile.exists())
        filesToScan.add(gradleFile)

        srcMainRoot.walkTopDown()
            .filter { file ->
                file.isFile &&
                    (file.extension == "kt" || file.extension == "xml") &&
                    !file.canonicalPath.startsWith(ffiDirCanonical)
            }
            .forEach { filesToScan.add(it) }

        val forbiddenAdTokens = listOf("play-services-ads", "com.google.android.gms.ads", "applovin", "ironsource")
        val forbiddenSubscriptionToken = "producttype.subs"

        for (file in filesToScan) {
            val lower = file.readText().lowercase(Locale.ROOT)
            for (adToken in forbiddenAdTokens) {
                assertFalse(
                    "No-ads policy violation: found $adToken in ${file.path}",
                    lower.contains(adToken)
                )
            }
            assertFalse(
                "One-time purchase policy violation: found subscription ProductType.SUBS in ${file.path}",
                lower.contains(forbiddenSubscriptionToken)
            )
        }

        val billingFile = File(appDir, "src/play/java/xyz/damt/eqho/entitlement/PlayBillingEntitlementProvider.kt")
        assertTrue("PlayBillingEntitlementProvider must exist in play flavor", billingFile.exists())
        val billingSrc = billingFile.readText()
        assertTrue("Play Billing must query INAPP one-time product", billingSrc.contains("ProductType.INAPP"))
        assertTrue("Play Billing must acknowledge purchases", billingSrc.contains("acknowledgePurchase"))

        // Enforce strict F-Droid purity: zero Google Play Billing imports in main or foss source sets
        val fossRoots = listOf(File(appDir, "src/main/java"), File(appDir, "src/foss/java"))
        for (root in fossRoots) {
            if (!root.exists()) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && !it.canonicalPath.startsWith(ffiDirCanonical) }
                .forEach { file ->
                    val content = file.readText()
                    assertFalse(
                        "FOSS purity violation: Google Play Billing import found in ${file.path}",
                        content.contains("com.android.billingclient")
                    )
                }
        }
    }

    @Test
    fun hardwareTierBucketsAndByteFormattingMatchSpec() {
        assertEquals("low", hardwareTierForRam(2048L))
        assertEquals("low", hardwareTierForRam(4096L))
        assertEquals("mid", hardwareTierForRam(4097L))
        assertEquals("mid", hardwareTierForRam(6144L))
        assertEquals("mid", hardwareTierForRam(8192L))
        assertEquals("high", hardwareTierForRam(8193L))
        assertEquals("high", hardwareTierForRam(12288L))
        assertEquals("high", hardwareTierForRam(16384L))

        assertEquals("0 MB", formatBytesMb(0L))
        assertEquals("0 MB", formatBytesMb(-1024L))
        assertEquals("60 MB", formatBytesMb(60L * 1024L * 1024L))
        assertEquals("190 MB", formatBytesMb(190L * 1024L * 1024L))
        assertEquals("0.5 MB", formatBytesMb(512L * 1024L))
        assertEquals("15.5 MB", formatBytesMb(15L * 1024L * 1024L + 512L * 1024L))
    }

    @Test
    fun eqhoSettingsDefaultsStrictPrivacyAndRetention() {
        val defaults = EqhoSettings()
        assertFalse("Analytics MUST be strictly OFF by default", defaults.analyticsEnabled)
        assertEquals("Distinct ID MUST be blank by default", "", defaults.analyticsDistinctId)
        assertFalse("Onboarding MUST start incomplete by default", defaults.onboardingDone)
        assertEquals("Trash retention MUST default to Never (0)", 0, defaults.historyTrashDays)
        assertEquals(ThemeMode.SYSTEM, defaults.themeMode)
        assertEquals(DictationTriggerMode.TAP, defaults.triggerMode)
        assertFalse("Auto-stop on silence MUST be OFF by default so user controls stop", defaults.vadAutoStopEnabled)
        assertTrue("Floating bubble should default to typing-only visibility when Accessibility is on", defaults.floatingBubbleOnlyWhenTyping)
        assertFalse("Experimental Vulkan GPU MUST default to OFF", defaults.useGpuAcceleration)

        val appDir = resolveAppDir()
        val accXml = File(appDir, "src/main/res/xml/eqho_accessibility_service.xml").readText()
        assertTrue(
            "Eqho is for everyone, so Google Play does not allow the accessibility tool mark",
            accXml.contains("""android:isAccessibilityTool="false"""")
        )
        val accKt = File(appDir, "src/main/java/xyz/damt/eqho/accessibility/EqhoAccessibilityService.kt").readText()
        assertTrue(
            "Accessibility service must guard password fields",
            accKt.contains("node.isPassword") && accKt.contains("isSensitiveInputType")
        )

        val entitlement = FreeEditionEntitlementProvider()
        assertTrue(entitlement.isPro.value)
        for (feature in EqhoFeature.entries) {
            assertTrue(entitlement.hasFeature(feature))
        }
    }
}
