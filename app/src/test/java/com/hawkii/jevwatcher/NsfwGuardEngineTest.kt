package com.hawkii.jevwatcher

import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.GuardInput
import com.hawkii.jevwatcher.guard.NsfwGuardEngine
import com.hawkii.jevwatcher.guard.VisualDetection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NsfwGuardEngineTest {

    @Test
    fun selfPackageExcludedByDefault() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(packageName = NsfwGuardEngine.SELF_PACKAGE, url = "https://pornhub.com")
        )
        assertFalse(res.shouldBlock)
        assertEquals("self", res.category)
    }

    @Test
    fun safeSitesAllowed() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", url = "https://developer.android.com", title = "Android Developers")
        )
        assertFalse(res.shouldBlock)
        assertEquals(GuardBand.GREEN, res.band)
    }

    @Test
    fun netflixAppAndDomainExempt() {
        val appRes = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.netflix.mediaclient", title = "R-Rated Drama")
        )
        assertFalse(appRes.shouldBlock)
        assertEquals("exempt_streaming", appRes.category)

        val webRes = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", url = "https://www.netflix.com/watch/999")
        )
        assertFalse(webRes.shouldBlock)
    }

    @Test
    fun adultDomainsBlockedImmediately() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", url = "https://www.xvideos.com/video123")
        )
        assertTrue(res.shouldBlock)
        assertEquals(GuardBand.RED, res.band)
        assertEquals("adult_domain", res.category)
    }

    @Test
    fun benignEscortGuardrailProtectsCarsAndPolice() {
        val ford = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", title = "1992 Ford Escort RS Cosworth")
        )
        assertFalse(ford.shouldBlock)

        val police = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", title = "Presidential police escort motorcade")
        )
        assertFalse(police.shouldBlock)

        val adult = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", title = "VIP local escorts near me")
        )
        assertTrue(adult.shouldBlock)
    }

    @Test
    fun youtubeSingleNonHardcoreOcrRoutesToAmber() {
        val amber = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                url = "https://www.youtube.com/watch?v=123",
                title = "Documentary Analysis",
                ocrText = "history of pornography regulation",
            )
        )
        assertFalse(amber.shouldBlock)
        assertEquals(GuardBand.AMBER, amber.band)

        val hardcore = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                url = "https://www.youtube.com/watch?v=123",
                title = "Video",
                ocrText = "try not to cum challenge",
            )
        )
        assertTrue(hardcore.shouldBlock)
        assertEquals(GuardBand.RED, hardcore.band)
    }

    @Test
    fun youtubeMaleGenitaliaThresholdCalibrated() {
        val ytAmber = NsfwGuardEngine.evaluateVisualDetections(
            listOf(VisualDetection("MALE_GENITALIA_EXPOSED", 0.80f)),
            isYouTube = true,
        )
        assertFalse(ytAmber.shouldBlock)
        assertEquals(GuardBand.AMBER, ytAmber.band)

        val ytRed = NsfwGuardEngine.evaluateVisualDetections(
            listOf(VisualDetection("MALE_GENITALIA_EXPOSED", 0.90f)),
            isYouTube = true,
        )
        assertTrue(ytRed.shouldBlock)
        assertEquals(GuardBand.RED, ytRed.band)
    }

    @Test
    fun nudenetWordDoesNotSelfTrigger() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.android.chrome", ocrText = "Local NudeNet 320n ONNX detector active")
        )
        assertFalse(res.shouldBlock)
    }

    @Test
    fun browserHistoryCleanupScreenAllowed() {
        val urlRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "chrome://history",
                uiText = "History | Delete browsing data | pornhub.com",
            )
        )
        assertFalse(urlRes.shouldBlock)
        assertEquals("browser_history_ui", urlRes.category)

        val uiRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "",
                uiText = "Search your history | Delete browsing data | xvideos.com",
            )
        )
        assertFalse(uiRes.shouldBlock)
        assertEquals("browser_history_ui", uiRes.category)
    }

    @Test
    fun spoofedHistoryTextOnExplicitWebsiteStillBlocked() {
        // Red-team test: an adult website trying to put "Delete browsing data" in body/OCR must still block!
        val spoofUrl = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "https://pornhub.com/video",
                uiText = "History | Delete browsing data",
            )
        )
        assertTrue(spoofUrl.shouldBlock)

        // OCR-only frame with explicit text and spoofed history text (not native accessibility uiText) must block!
        val spoofOcr = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "",
                uiText = "",
                ocrText = "Delete browsing data | hardcore sex video",
            )
        )
        assertTrue(spoofOcr.shouldBlock)

        // Even on chrome://history, a Red visual detection must still block!
        val visualRedOnHistory = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "chrome://history",
                visualDetections = listOf(VisualDetection("FEMALE_GENITALIA_EXPOSED", 0.82f)),
            )
        )
        assertTrue(visualRedOnHistory.shouldBlock)
    }

    @Test
    fun leetspeakSpacedAndAiNsfwDomainsBlocked() {
        val cases = listOf(
            "https://spicychat.ai/chat",
            "https://janitorai.com/characters",
            "https://fapelo.com/model",
            "https://www.google.com/search?q=p0rn+videos",
            "https://www.google.com/search?q=only+fans+leaks",
        )
        for (url in cases) {
            val res = NsfwGuardEngine.evaluate(
                GuardInput(packageName = "com.android.chrome", url = url)
            )
            assertTrue("Expected block for $url", res.shouldBlock)
        }
    }

    @Test
    fun selfUiTextExcludedEvenFromOcr() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "screen",
                ocrText = "JEV Watcher | Auto-Declutter | Blocked explicit on-screen text: porn",
            )
        )
        assertFalse(res.shouldBlock)
        assertEquals("self", res.category)
    }

    @Test
    fun dnsSinkholeDomainMatcherAndCustomBlocklistWork() {
        assertTrue(NsfwGuardEngine.isDomainBlocked("www.pornhub.com"))
        assertTrue(NsfwGuardEngine.isDomainBlocked("sub.xvideos.com"))
        assertFalse(NsfwGuardEngine.isDomainBlocked("www.netflix.com"))
        assertFalse(NsfwGuardEngine.isDomainBlocked("developer.android.com"))
        assertTrue(NsfwGuardEngine.isDomainBlocked("sub.custombad.org", setOf("custombad.org")))

        val customKwRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "https://example.com/page",
                uiText = "Some secret trigger phrase here",
                customBlockedKeywords = setOf("secret trigger"),
            )
        )
        assertTrue(customKwRes.shouldBlock)
        assertEquals("custom_keyword_block", customKwRes.category)
    }

    @Test
    fun dnsPacketQnameParserExtractsDomain() {
        // Minimal DNS query header (12 bytes) + QNAME for "www.pornhub.com" + QTYPE/QCLASS
        val qname = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            7, 'p'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'n'.code.toByte(), 'h'.code.toByte(), 'u'.code.toByte(), 'b'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0, 0x00, 0x01, 0x00, 0x01,
        )
        val parsed = com.hawkii.jevwatcher.service.JevDnsVpnService.extractDnsQueryDomain(qname)
        assertEquals("www.pornhub.com", parsed)
        val nx = com.hawkii.jevwatcher.service.JevDnsVpnService.buildNxdomainResponse(qname)
        assertEquals(0x83.toByte(), nx[3]) // RA=1, RCODE=3 (NXDOMAIN)

        // Verify buildDnsQueryPacket + evaluateDnsQuery stops exact & subdomains and increments counter
        val before = com.hawkii.jevwatcher.service.JevDnsVpnService.blockedQueries.get()
        val subQuery = com.hawkii.jevwatcher.service.JevDnsVpnService.buildDnsQueryPacket("go.custom-sub.example")
        val (wasBlocked, resp) = com.hawkii.jevwatcher.service.JevDnsVpnService.evaluateDnsQuery(
            subQuery,
            setOf("custom-sub.example"),
        )
        assertTrue(wasBlocked)
        assertEquals(0x83.toByte(), resp?.get(3))
        assertTrue(com.hawkii.jevwatcher.service.JevDnsVpnService.blockedQueries.get() > before)
    }

    @Test
    fun passiveRestrictedLinksInNotesAndChatsAreIgnored() {
        val noteRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.keep",
                uiText = "Saved research link: https://pornhub.com and custombad.org",
                ocrText = "pornhub.com custombad.org",
                customBlockedDomains = setOf("custombad.org"),
            )
        )
        assertFalse("Passive links in notes must not trigger close", noteRes.shouldBlock)

        val chatRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.whatsapp",
                uiText = "Check out custombad.org later",
                customBlockedDomains = setOf("custombad.org"),
            )
        )
        assertFalse("Passive links in chats must not trigger close", chatRes.shouldBlock)

        val assistantRes = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.sesame.consumer",
                uiText = "Discussing how pornhub.com filtering works",
            )
        )
        assertFalse("Passive domain mention in assistant chat must not trigger close", assistantRes.shouldBlock)
    }

    @Test
    fun openedRestrictedDomainInBrowserAndRestrictedAppLaunchBlockImmediately() {
        val browserOpened = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                url = "https://custombad.org/page",
                customBlockedDomains = setOf("custombad.org"),
            )
        )
        assertTrue(browserOpened.shouldBlock)
        assertEquals("custom_domain_block", browserOpened.category)

        // Even if an OEM browser's URL bar ID isn't recognized (url == ""), uiText in a browser still catches custom domains!
        val browserUiText = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.sec.android.app.sbrowser",
                url = "",
                uiText = "custombad.org/home",
                customBlockedDomains = setOf("custombad.org"),
            )
        )
        assertTrue(browserUiText.shouldBlock)
        assertEquals("custom_domain_block", browserUiText.category)

        val appLaunched = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.example.distractingapp",
                customBlockedApps = setOf("distractingapp"),
            )
        )
        assertTrue(appLaunched.shouldBlock)
        assertEquals("restricted_app_launch", appLaunched.category)
    }

    @Test
    fun amberDetectionPolicyIsExplicitAndConfigurable() {
        val amberDet = listOf(VisualDetection("FEMALE_BREAST_EXPOSED", 0.48f))

        val logOnly = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                visualDetections = amberDet,
                amberPolicy = com.hawkii.jevwatcher.guard.AmberPolicy.LOG_ONLY,
            )
        )
        assertEquals(GuardBand.AMBER, logOnly.band)
        assertFalse(logOnly.shouldBlock)
        assertEquals(com.hawkii.jevwatcher.guard.AmberPolicy.LOG_ONLY, logOnly.amberAction)

        val briefOverlay = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                visualDetections = amberDet,
                amberPolicy = com.hawkii.jevwatcher.guard.AmberPolicy.BRIEF_OVERLAY,
            )
        )
        assertEquals(GuardBand.AMBER, briefOverlay.band)
        assertFalse(briefOverlay.shouldBlock)
        assertEquals(com.hawkii.jevwatcher.guard.AmberPolicy.BRIEF_OVERLAY, briefOverlay.amberAction)

        val closeApp = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                visualDetections = amberDet,
                amberPolicy = com.hawkii.jevwatcher.guard.AmberPolicy.CLOSE_APP,
            )
        )
        assertEquals(GuardBand.AMBER, closeApp.band)
        assertTrue(closeApp.shouldBlock)
        assertEquals(com.hawkii.jevwatcher.guard.AmberPolicy.CLOSE_APP, closeApp.amberAction)
    }

    @Test
    fun youtubeAndroidAppSuggestiveHaulsAndTwerkBlockedWhileSafePodcastStaysAmber() {
        // YouTube Android app has empty url/title — video title is in uiText
        val haul = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                uiText = "Summer Micro Bikini Try On Haul 2026 | Subscribe",
            )
        )
        assertTrue(haul.shouldBlock)
        assertEquals(GuardBand.RED, haul.band)

        val twerk = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                uiText = "Twerking Dance Compilation | Shorts",
            )
        )
        assertTrue(twerk.shouldBlock)
        assertEquals(GuardBand.RED, twerk.band)

        // Amber visual + suggestive OCR escalates straight to RED
        val escalated = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                ocrText = "bikini haul review",
                visualDetections = listOf(VisualDetection("FEMALE_BREAST_COVERED", 0.62f)),
            )
        )
        assertTrue(escalated.shouldBlock)
        assertEquals(GuardBand.RED, escalated.band)
    }

    @Test
    fun reddit18PlusGateBlocked() {
        val res = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.reddit.frontpage",
                uiText = "You must be 18+ to view this NSFW community",
            )
        )
        assertTrue(res.shouldBlock)
        assertEquals("reddit_nsfw", res.category)
    }

    @Test
    fun timeLockSurvivesWallClockJumpForwardAttack() {
        // Arm a 24h lock at t=1_000_000 (wall) and mono=50_000
        val dayMs = 24L * 60L * 60L * 1000L
        val wallUntil = 1_000_000L + dayMs
        val monoUntil = 50_000L + dayMs

        // Attacker jumps phone date forward by 31 days in Settings while still in same boot session!
        val fakeFutureWall = wallUntil + 31L * dayMs
        val realMono5MinLater = 50_000L + 5L * 60L * 1000L

        val remaining = com.hawkii.jevwatcher.guard.WatcherConfig.computeRemainingLockMs(
            wallUntilMs = wallUntil,
            nowWallMs = fakeFutureWall,
            monoUntilMs = monoUntil,
            nowMonoMs = realMono5MinLater,
            sameBoot = true,
        )
        assertTrue("Monotonic deadline must defeat wall-clock jump", remaining > (dayMs - 6L * 60L * 1000L))
    }

    @Test
    fun customBlockedAppsUsesExactOrDotBoundedMatching() {
        // Short partial substring "tube" must NOT accidentally block com.google.android.youtube
        val partialNoMatch = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                customBlockedApps = setOf("tube"),
            )
        )
        assertFalse("Partial substring must not false-block unrelated package", partialNoMatch.shouldBlock)

        // Exact package or dot-bounded segment "youtube" MUST block
        val exactMatch = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.google.android.youtube",
                customBlockedApps = setOf("youtube"),
            )
        )
        assertTrue(exactMatch.shouldBlock)
        assertEquals("restricted_app_launch", exactMatch.category)
    }

    @Test
    fun accessibilityToggleAndConfirmationDialogsAreCaughtByTamperGuard() {
        assertTrue(
            com.hawkii.jevwatcher.service.JevAccessibilityService.isSettingsTamperScreen(
                "The Watcher Guard | Use The Watcher Guard | The Watcher Guard shortcut",
                recentWatcherContext = false,
            )
        )
        assertTrue(
            com.hawkii.jevwatcher.service.JevAccessibilityService.isSettingsTamperScreen(
                "Stop The Watcher Guard? | Tapping Stop will stop The Watcher Guard. | Cancel | Stop",
                recentWatcherContext = true,
            )
        )
        assertTrue(
            com.hawkii.jevwatcher.service.JevAccessibilityService.isSettingsTamperScreen(
                "Tapping Stop will stop this service | Cancel | Stop",
                recentWatcherContext = true,
            )
        )
        assertFalse(
            com.hawkii.jevwatcher.service.JevAccessibilityService.isSettingsTamperScreen(
                "Display & touch | Brightness level | Dark theme",
                recentWatcherContext = false,
            )
        )
    }

    @Test
    fun tamperGuardOptInRequiresExactConfirmPhrase() {
        assertTrue(com.hawkii.jevwatcher.guard.WatcherConfig.isValidTamperConfirmation("CONFIRM"))
        assertTrue(com.hawkii.jevwatcher.guard.WatcherConfig.isValidTamperConfirmation("  CONFIRM  "))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isValidTamperConfirmation("confirm"))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isValidTamperConfirmation("yes"))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isValidTamperConfirmation(""))
    }

    @Test
    fun lateNightWindowAndStrictEscalationWorkAcrossMidnight() {
        // 22:00 (1320) -> 06:00 (360)
        assertTrue(com.hawkii.jevwatcher.guard.WatcherConfig.isTimeInWindow(23 * 60 + 30, 22 * 60, 6 * 60))
        assertTrue(com.hawkii.jevwatcher.guard.WatcherConfig.isTimeInWindow(2 * 60 + 15, 22 * 60, 6 * 60))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isTimeInWindow(14 * 60, 22 * 60, 6 * 60))

        // Late-night app lock blocks scheduled apps only when lateNightActive == true
        val nightBlock = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.instagram.android",
                lateNightActive = true,
                lateNightBlockedApps = setOf("com.instagram.android"),
            )
        )
        assertTrue(nightBlock.shouldBlock)
        assertEquals("late_night_app_lock", nightBlock.category)

        // Late-night escalates Amber caution hits to CLOSE_APP even if daytime policy is BRIEF_OVERLAY
        val nightAmber = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.android.chrome",
                visualDetections = listOf(VisualDetection("FEMALE_BREAST_EXPOSED", 0.48f)),
                amberPolicy = com.hawkii.jevwatcher.guard.AmberPolicy.BRIEF_OVERLAY,
                lateNightActive = true,
            )
        )
        assertTrue(nightAmber.shouldBlock)
        assertEquals(com.hawkii.jevwatcher.guard.AmberPolicy.CLOSE_APP, nightAmber.amberAction)

        // Custom daytime Work Focus schedule (Mon-Fri 9:00 AM - 5:00 PM) works on weekdays only
        val workSched = com.hawkii.jevwatcher.guard.GuardSchedule(
            id = "work",
            name = "Work Focus",
            days = setOf(
                java.util.Calendar.MONDAY,
                java.util.Calendar.TUESDAY,
                java.util.Calendar.WEDNESDAY,
                java.util.Calendar.THURSDAY,
                java.util.Calendar.FRIDAY,
            ),
            startMin = 9 * 60,
            endMin = 17 * 60,
        )
        assertTrue(com.hawkii.jevwatcher.guard.WatcherConfig.isScheduleActiveAt(workSched, java.util.Calendar.WEDNESDAY, 11 * 60))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isScheduleActiveAt(workSched, java.util.Calendar.WEDNESDAY, 19 * 60))
        assertFalse(com.hawkii.jevwatcher.guard.WatcherConfig.isScheduleActiveAt(workSched, java.util.Calendar.SUNDAY, 11 * 60))
    }

    @Test
    fun safeWhitelistCannotBypassBlacklistOrBrowsers() {
        // Blacklisted apps & browsers are rejected by canWhitelistApp
        assertFalse(
            com.hawkii.jevwatcher.guard.WatcherConfig.canWhitelistApp(
                "com.example.badapp",
                customBlockedApps = setOf("com.example.badapp"),
                lateNightApps = emptySet(),
            )
        )
        assertFalse(
            com.hawkii.jevwatcher.guard.WatcherConfig.canWhitelistApp(
                "com.android.chrome",
                customBlockedApps = emptySet(),
                lateNightApps = emptySet(),
            )
        )
        assertTrue(
            com.hawkii.jevwatcher.guard.WatcherConfig.canWhitelistApp(
                "com.google.android.calculator",
                customBlockedApps = setOf("com.example.badapp"),
                lateNightApps = emptySet(),
            )
        )

        // Even if a package were somehow in BOTH blacklist and whitelist, BLACKLIST ALWAYS WINS!
        val blacklistWins = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = "com.example.badapp",
                customBlockedApps = setOf("com.example.badapp"),
                whitelistedApps = setOf("com.example.badapp"),
            )
        )
        assertTrue("Blacklist must always beat whitelist", blacklistWins.shouldBlock)
        assertEquals("restricted_app_launch", blacklistWins.category)

        // Emergency dialer & eligible safe whitelisted apps are allowed cleanly
        val dialer = NsfwGuardEngine.evaluate(
            GuardInput(packageName = "com.google.android.dialer", ocrText = "porn")
        )
        assertFalse(dialer.shouldBlock)
        assertEquals("emergency_whitelist", dialer.category)
    }

    @Test
    fun allEightLockScopesHaveUniqueKeysIncludingAddUserGuard() {
        val scopes = com.hawkii.jevwatcher.guard.LockScope.values()
        assertEquals(8, scopes.size)
        assertTrue(scopes.any { it == com.hawkii.jevwatcher.guard.LockScope.ADD_USER_GUARD })
        assertTrue(scopes.any { it == com.hawkii.jevwatcher.guard.LockScope.SCHEDULES })
        assertEquals(scopes.size, scopes.map { it.prefKey }.toSet().size)
        assertEquals(scopes.size, scopes.map { it.monoKey }.toSet().size)
        assertEquals(scopes.size, scopes.map { it.bootKey }.toSet().size)
    }
}

