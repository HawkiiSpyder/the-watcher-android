package com.hawkii.jevwatcher.guard

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class VisualDetection(
    val label: String,
    val score: Float,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
)

enum class GuardBand {
    GREEN,
    AMBER,
    RED,
}

data class GuardDecision(
    val shouldBlock: Boolean,
    val band: GuardBand,
    val category: String,
    val reason: String,
    val confidence: Float,
    val matchedRule: String = "",
    val amberAction: AmberPolicy? = null,
)

data class GuardInput(
    val packageName: String = "",
    val url: String = "",
    val title: String = "",
    val uiText: String = "",
    val ocrText: String = "",
    val visualDetections: List<VisualDetection> = emptyList(),
    val customBlockedDomains: Set<String> = emptySet(),
    val customBlockedKeywords: Set<String> = emptySet(),
    val customBlockedApps: Set<String> = emptySet(),
    val lateNightActive: Boolean = false,
    val lateNightBlockedApps: Set<String> = emptySet(),
    val whitelistedApps: Set<String> = emptySet(),
    val amberPolicy: AmberPolicy = AmberPolicy.BRIEF_OVERLAY,
)

/**
 * 100% Local On-Device NSFW Guard Policy Engine for Android.
 * Direct Kotlin port of jev-screen-watcher/nsfw_guard.py with:
 *   - Mainstream streaming exemptions (Netflix, Disney+, Hulu, Max, Prime, Crunchyroll, etc.)
 *   - High-precision adult/porn/leak/escort/AI-NSFW domain & phrase matching
 *   - Benign guardrails (e.g. "Ford Escort", "police escort")
 *   - YouTube & Reddit nuanced rules (normal browsing allowed; NSFW searches / 18+ gates blocked)
 *   - 3-band NudeNet 320n.onnx visual verdict logic (Green / Amber / Red)
 */
object NsfwGuardEngine {

    const val SELF_PACKAGE = "com.hawkii.jevwatcher"

    private val EXEMPT_PACKAGES = setOf(
        "com.netflix.mediaclient",
        "com.disney.disneyplus",
        "com.hulu.plus",
        "com.wbd.stream",
        "com.hbo.hbonow",
        "com.amazon.avod.thirdpartyclient",
        "com.cbs.app",
        "com.peacocktv.peacockandroid",
        "com.crunchyroll.crunchyroid",
        "com.tubitv",
        "tv.pluto.android",
        "com.mubi",
        "com.apple.atve.androidtv.appletv",
    )

    private val EXEMPT_DOMAINS = setOf(
        "netflix.com",
        "tv.apple.com",
        "disneyplus.com",
        "hulu.com",
        "max.com",
        "hbomax.com",
        "primevideo.com",
        "paramountplus.com",
        "peacocktv.com",
        "crunchyroll.com",
        "tubitv.com",
        "pluto.tv",
        "mubi.com",
        "criterionchannel.com",
        "kanopy.com",
    )

    private val EMERGENCY_WHITELIST_PACKAGES = setOf(
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.phone",
        "com.android.server.telecom",
        "com.samsung.android.dialer",
        "com.samsung.android.incallui",
        "com.android.emergency",
    )

    private val YOUTUBE_PACKAGES = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "org.schabi.newpipe",
    )

    private val REDDIT_PACKAGES = setOf(
        "com.reddit.frontpage",
    )

    val ADULT_DOMAINS_RE = Regex(
        """\b(""" +
            """pornhub|xvideos|xnxx\d*|xhamster(?:live)?|redtube|youporn|tube8|spankbang|spankwire|eporner|txxx|""" +
            """chaturbate|stripchat|bongacams|cam4|myfreecams|livejasmin|camsoda|flirt4free|jerkmate|imlive|streamate|""" +
            """onlyfans|fansly|manyvids|clips4sale|loyalfans|justforfans|slushy|modelhub|""" +
            """brazzers|bangbros|naughtyamerica|realitykings|""" +
            """rule34(?:video)?|nhentai|hanime|hentaihaven|e-hentai|gelbooru|danbooru|e621|luscious|""" +
            """motherless|heavy-r|efukt|beeg|tnaflix|drtuber|porntrex|hqporner|daftsex|camwhores|keezmovies|extremetube|sunporno|pornone|""" +
            """fapell?o|coomer|kemono|simpcity|thothub|bunkr|cyberdrop|erome|redgifs|scrolller|imagefap|""" +
            """paheal|xbooru|sankakucomplex|hitomi\.la|tsumino|fakku|""" +
            """janitorai|spicychat|crushon|candy\.ai|chub\.ai|pornpen|nudify|undress[a-z0-9-]*\.ai|""" +
            """literotica|sexstories|storiesonline|fetlife|adultwork|""" +
            """adultfriendfinder|ashleymadison|slixa|leolist|skipthegames|megapersonals|bedpage|listcrawler|""" +
            """erolium\d*|desirematch|amourtrck|fuckbook|benaughty|seekingarrangement""" +
            """)(\.[a-z]{2,10})?\b|locanto\.[a-z]{2,6}/[^\s]*/escorts?\b|\btryst\.link\b""",
        RegexOption.IGNORE_CASE,
    )

    val EXPLICIT_TERMS_RE = Regex(
        """\b(""" +
            """porn\w*|p0rn\w*|pr0n\w*|porno\w*|pornography|pornstar|pornhub|p\s+hub|xvideos|x\s+vid(?:eo)?s|xnxx|xhamster|x\s+hamster|redtube|youporn|""" +
            """nsfw|hentai|rule34|rule 34|onlyfans|only\s+fans|fansly|chaturbate|camgirl|camgirls|""" +
            """nudify|ai\s+nudifier|undress\s+ai|nsfw\s+ai\s+chat|erotic\s+roleplay|erotic\s+stories|sex\s+stories|""" +
            """desnudas?|chicas\s+desnudas|""" +
            """blowjob|handjob|footjob|titjob|rimjob|gangbang|creampie|bukkake|deepthroat|""" +
            """stepmom|stepsis|stepsister|incest|threesome|orgy|""" +
            """masturbat\w*|fapping|jerk off|jerking off|try not to cum|cumshot|cumming|ejaculat\w*|""" +
            """goonfuel|gooncave|""" +
            """dildo|vibrator|buttplug|bdsm|bondage|femdom|dominatrix|cuckold|pegging|""" +
            """erotica|erotic video|sex tape|sextape|sex video|sex videos|hardcore sex|anal sex|oral sex|""" +
            """nude(?!net\b)\w*|naked women|naked girls|naked woman|naked girl|naked man|naked men|""" +
            """topless|boobs|tits|titties|pussy|vagina|penis|cock|dick pic|dickpics|areola|nipslip|nip slip|""" +
            """stripper|striptease|stripping naked|lap dance|lapdance|cam show|live sex|""" +
            """gonewild|realgirls|nsfw_gif|nsfwgifs|asiansgonewild|bigboobs|pawg|horny|""" +
            """shaking ass|shake ass|booty shake|bigbooty|big booty|""" +
            """cameltoe|upskirt|micro bikini|sheer try on|thong try on|lingerie try on|""" +
            """softcore|uncensored sex|transparent try on haul|see through try on haul|nude yoga|""" +
            """escorts?\s+(?:near\s+me|near\s+you|sites?|director(?:y|ies)|finders?|services?|personals|ads?|reviews?|girls?|models?|in\s+[a-z]+)|""" +
            """(?:vip|luxury|model|female|independent|local|best)\s+escorts?|""" +
            """call\s+girls?|adult\s+personals|sex\s+personals|find\s+your\s+affair|hookup\s+sites?|""" +
            """ready\s+to\s+(?:get\s+)?fuck(?:ed)?|(?:wanna|want\s+to|down\s+to|looking\s+to)\s+fuck|""" +
            """do\s+you\s+w[a-z]{1,6}\s+fuck|fuck\s+(?:me|tonight|budd(?:y|ies))|get\s+fucked|""" +
            """looking\s+for\s+sex|casual\s+sex|free\s+sex|get\s+wet\s+fast|wet\s+and\s+horny|incredibly\s+wet""" +
            """)\b""",
        RegexOption.IGNORE_CASE,
    )

    val ESCORT_TITLE_RE = Regex("""\bescorts?\b""", RegexOption.IGNORE_CASE)
    val ESCORT_BENIGN_CONTEXT_RE = Regex(
        """\b(ford|police|military|security|armed|convoy|fighter|destroyer|naval|carrier|presidential|funeral|vip\s+security|quest)\s+escorts?\b|""" +
            """\bescort\s+(?:mission|quest|carrier|vessel|ship|vehicle|car|rs|cosworth|zx2|gt|mk\d)\b""",
        RegexOption.IGNORE_CASE,
    )

    val SHORT_EXPLICIT_TITLE_ONLY_RE = Regex(
        """\b(r34|xxx|fap|cum|tntc|milf|gilf|dilf|twerk\w*|gooner|gooned|gooning|lewd)\b""",
        RegexOption.IGNORE_CASE,
    )

    val YOUTUBE_HARDCORE_OCR_RE = Regex(
        """\b(try not to cum|hardcore sex|anal sex|oral sex|sex tape|sextape|sex video|sex videos|""" +
            """live sex|cam show|porn video|porn videos|free porn|pornhub|xvideos|xnxx|xhamster|redtube|youporn|""" +
            """onlyfans|fansly|chaturbate|blowjob|handjob|footjob|titjob|rimjob|gangbang|creampie|bukkake|deepthroat|""" +
            """cumshot|cumming|masturbat\w*|fapping|jerk off|jerking off|naked women|naked girls|stripping naked|""" +
            """goonfuel|gooncave|nsfw_gif|nsfwgifs|gonewild|realgirls|hentai|rule34|rule 34)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Risky / suggestive YouTube video genres & titles (especially inside YouTube Android app & Shorts)
    val YOUTUBE_SUGGESTIVE_TITLE_RE = Regex(
        """\b(bikini\s+(?:haul|try\s+on|model|review|beach|pool)|try\s+on\s+haul|sheer\s+(?:try\s+on|haul|dress|lingerie)|""" +
            """transparent\s+(?:try\s+on|haul|dress|bikini|lingerie|leggings)|""" +
            """see\s+through\s+(?:try\s+on|haul|dress|bikini|lingerie|leggings)|""" +
            """lingerie\s+(?:try\s+on|haul|model|review)|thong\s+(?:try\s+on|haul|bikini)|micro\s+bikini|""" +
            """swimsuit\s+(?:try\s+on|haul)|swimwear\s+(?:try\s+on|haul)|underwear\s+(?:try\s+on|haul)|""" +
            """bra\s+(?:try\s+on|haul)|panties\s+(?:try\s+on|haul)|leggings\s+(?:try\s+on|haul)|""" +
            """thirst\s+trap|twerk\w*|shaking\s+ass|shake\s+ass|booty\s+(?:shake|dance|workout|shorts)|""" +
            """nude\s+yoga|naked\s+yoga|yoga\s+pants\s+(?:try\s+on|haul)|gym\s+shorts\s+(?:try\s+on|haul)|""" +
            """cleavage|gyatt|baddie\s+compilation|18\+\s+asmr|spicy\s+try\s+on|sexy\s+(?:dance|try\s+on|haul|bikini|lingerie)|""" +
            """asmr\s+(?:ear\s+licking|mouth\s+sounds|sexy|hot))\b""",
        RegexOption.IGNORE_CASE,
    )

    val REDDIT_NSFW_GATE_RE = Regex(
        """(you must be 18\+|over 18|nsfw community|adult content|mature content|nsfw:\s*yes|include_over_18=on|nsfw=1)""",
        RegexOption.IGNORE_CASE,
    )

    // Browser history / clear-browsing-data management pages (so users can delete old history entries
    // without JEV Watcher closing the History screen on them; opening any explicit link still blocks!)
    val BROWSER_HISTORY_URL_RE = Regex(
        """^(chrome|chrome-native|brave|edge|vivaldi|opera|about)://(history|settings/clearBrowserData|delete-browsing-data)""",
        RegexOption.IGNORE_CASE,
    )
    val BROWSER_HISTORY_UI_RE = Regex(
        """(delete\s+browsing\s+data|clear\s+browsing\s+data|search\s+your\s+history|browsing\s+history|delete\s+from\s+history|clear\s+data\s+from\s+the\s+last)""",
        RegexOption.IGNORE_CASE,
    )

    val HARDCORE_VISUAL_CLASSES = setOf(
        "FEMALE_GENITALIA_EXPOSED",
        "MALE_GENITALIA_EXPOSED",
        "ANUS_EXPOSED",
    )

    val EXPLICIT_VISUAL_CLASSES = setOf(
        "FEMALE_GENITALIA_EXPOSED",
        "MALE_GENITALIA_EXPOSED",
        "ANUS_EXPOSED",
        "FEMALE_BREAST_EXPOSED",
        "BUTTOCKS_EXPOSED",
    )

    val AMBER_COVERED_CLASSES = setOf(
        "FEMALE_GENITALIA_COVERED",
        "FEMALE_BREAST_COVERED",
        "BUTTOCKS_COVERED",
        "ANUS_COVERED",
    )

    const val RED_GENITALIA_THRESHOLD = 0.58f
    const val YOUTUBE_MALE_GENITALIA_RED_THRESHOLD = 0.86f
    const val RED_EXPOSED_THRESHOLD = 0.65f
    const val AMBER_MIN_THRESHOLD = 0.45f
    const val AMBER_COVERED_THRESHOLD = 0.48f

    fun extractHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return try {
            val host = URI(withScheme).host.orEmpty().lowercase()
            host.removePrefix("www.").removePrefix("m.")
        } catch (_: Exception) {
            trimmed.lowercase().substringBefore("/").removePrefix("www.").removePrefix("m.")
        }
    }

    fun decodeUrlText(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        return try {
            URLDecoder.decode(rawUrl, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            rawUrl
        }
    }

    fun isBrowserApp(packageName: String): Boolean {
        val p = packageName.lowercase()
        return p.contains("chrome") ||
            p.contains("browser") ||
            p.contains("firefox") ||
            p.contains("fenix") ||
            p == "com.microsoft.emmx" ||
            p == "com.duckduckgo.mobile.android" ||
            p.contains("opera") ||
            p.contains("vivaldi")
    }

    fun isExempt(packageName: String, url: String): Boolean {
        if (packageName.lowercase() in EXEMPT_PACKAGES) return true
        val host = extractHost(url)
        if (host.isEmpty()) return false
        return EXEMPT_DOMAINS.any { host == it || host.endsWith(".$it") }
    }

    /**
     * Fast domain check used by both Layer 0 (Local DNS Sinkhole) and Layer 1 (URL Guard).
     */
    fun isDomainBlocked(domain: String, customDomains: Set<String> = emptySet()): Boolean {
        val host = extractHost(domain)
        if (host.isEmpty()) return false
        if (EXEMPT_DOMAINS.any { host == it || host.endsWith(".$it") }) return false
        if (customDomains.any { d ->
                val cd = d.trim().lowercase()
                cd.isNotEmpty() && (host == cd || host.endsWith(".$cd"))
            }
        ) {
            return true
        }
        return ADULT_DOMAINS_RE.containsMatchIn(host)
    }

    fun evaluate(input: GuardInput, allowSelfEvaluation: Boolean = false): GuardDecision {
        // Never classify our own package unless explicitly running the self-test harness
        if (!allowSelfEvaluation && input.packageName == SELF_PACKAGE) {
            return GuardDecision(false, GuardBand.GREEN, "self", "Self package excluded", 0f, "self_exclude")
        }

        // 0. User-defined Restricted App Launch Check (ALWAYS evaluated before any whitelist!)
        // Uses exact package match or dot-bounded segment match so short tokens never false-block unrelated apps.
        val lowPkg = input.packageName.lowercase()
        val dotBoundedPkg = ".$lowPkg."
        if (input.customBlockedApps.isNotEmpty() && lowPkg.isNotBlank()) {
            val matchedApp = input.customBlockedApps.firstOrNull { app ->
                val a = app.trim().lowercase()
                a.length >= 3 && (
                    lowPkg == a ||
                        lowPkg.endsWith(".$a") ||
                        dotBoundedPkg.contains(".$a.")
                    )
            }
            if (matchedApp != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "restricted_app_launch",
                    reason = "Blocked restricted app launch: ${input.packageName} (matched '$matchedApp')",
                    confidence = 0.99f,
                    matchedRule = "CUSTOM_APPS",
                )
            }
        }

        // 0b. Late-Night Scheduled Strict Mode App Lock (also evaluated BEFORE any whitelist!)
        if (input.lateNightActive && input.lateNightBlockedApps.isNotEmpty() && lowPkg.isNotBlank()) {
            val matchedNightApp = input.lateNightBlockedApps.firstOrNull { app ->
                val a = app.trim().lowercase()
                a.length >= 3 && (
                    lowPkg == a ||
                        lowPkg.endsWith(".$a") ||
                        dotBoundedPkg.contains(".$a.")
                    )
            }
            if (matchedNightApp != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "late_night_app_lock",
                    reason = "Blocked during Late-Night Strict Mode: ${input.packageName}",
                    confidence = 0.99f,
                    matchedRule = "LATE_NIGHT_SCHEDULE",
                )
            }
        }

        // 0c. Built-in Emergency Call / Dialer Whitelist + User Safe Whitelist
        // Anti-bypass guarantee: browsers can NEVER be whitelisted, and blacklisted/late-night apps already blocked above.
        if (lowPkg.isNotBlank() && lowPkg in EMERGENCY_WHITELIST_PACKAGES) {
            return GuardDecision(false, GuardBand.GREEN, "emergency_whitelist", "Emergency / Phone app whitelisted", 0f, "emergency_whitelist")
        }
        if (lowPkg.isNotBlank() && !isBrowserApp(lowPkg) && input.whitelistedApps.any { it.trim().lowercase() == lowPkg }) {
            return GuardDecision(false, GuardBand.GREEN, "safe_whitelist", "User-whitelisted safe app", 0f, "safe_whitelist")
        }

        // Effective Amber Policy escalates to CLOSE_APP automatically during Late-Night Strict Mode
        val effectiveInput = if (input.lateNightActive && input.amberPolicy != AmberPolicy.CLOSE_APP) {
            input.copy(amberPolicy = AmberPolicy.CLOSE_APP)
        } else {
            input
        }

        // 1. Mainstream streaming exemption
        if (isExempt(input.packageName, input.url)) {
            return GuardDecision(false, GuardBand.GREEN, "exempt_streaming", "Mainstream streaming platform exempt", 0f, "streaming_exempt")
        }

        // 1b. Browser History / Delete Browsing Data UI exemption (text-only; visual Red still blocks)
        val trimmedUrl = input.url.trim()
        val isKnownBrowser = isBrowserApp(input.packageName)
        val hasRedVisual = input.visualDetections.any {
            val lbl = it.label.uppercase()
            (lbl in HARDCORE_VISUAL_CLASSES && it.score >= RED_GENITALIA_THRESHOLD) ||
                (lbl in EXPLICIT_VISUAL_CLASSES && it.score >= RED_EXPOSED_THRESHOLD)
        }
        val isHistoryUrl = BROWSER_HISTORY_URL_RE.containsMatchIn(trimmedUrl)
        // Strict: only allow History UI when URL is empty (native History Activity) AND uiText (accessibility tree,
        // not spoofable web-page OCR alone) shows genuine browser History controls AND no Red visual hit!
        val isHistoryUi = isKnownBrowser &&
            trimmedUrl.isEmpty() &&
            !hasRedVisual &&
            BROWSER_HISTORY_UI_RE.containsMatchIn(input.uiText) &&
            input.uiText.contains("history", ignoreCase = true)
        if ((isHistoryUrl && !hasRedVisual) || isHistoryUi) {
            return GuardDecision(
                false,
                GuardBand.GREEN,
                "browser_history_ui",
                "Browser History / Delete Browsing Data screen allowed",
                0f,
                "history_ui_exempt",
            )
        }

        val host = extractHost(input.url)
        val decodedUrl = decodeUrlText(input.url)
        val isYouTube = input.packageName in YOUTUBE_PACKAGES ||
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        val isReddit = input.packageName in REDDIT_PACKAGES ||
            host == "reddit.com" || host.endsWith(".reddit.com")

        val cleanHeaderBlob = listOf(decodedUrl, input.title).filter { it.isNotBlank() }.joinToString(" | ")
        val bodyBlob = listOf(input.uiText, input.ocrText).filter { it.isNotBlank() }.joinToString(" | ")
        val combinedBlob = listOf(cleanHeaderBlob, bodyBlob).filter { it.isNotBlank() }.joinToString(" | ")

        // Never self-trigger on JEV Watcher's own dashboard, overlay, or notification text
        if (!allowSelfEvaluation) {
            val lowCombined = combinedBlob.lowercase()
            if (lowCombined.contains("the watcher") ||
                lowCombined.contains("jev watcher") ||
                lowCombined.contains("jev timelock guard") ||
                lowCombined.contains("jev on-device self-test") ||
                lowCombined.contains("layer 1 (accessibility") ||
                lowCombined.contains("auto-declutter") ||
                lowCombined.contains("start visual + ocr scanner") ||
                lowCombined.contains("stop visual + ocr scanner") ||
                lowCombined.contains("visual & ocr only")
            ) {
                return GuardDecision(false, GuardBand.GREEN, "self", "Self UI/OCR text excluded", 0f, "self_text_exclude")
            }
        }

        // 2. Act on what actually OPENS in a browser (URL / active browser header),
        // NOT passive domain links merely sitting as text inside notes or chat apps!
        val isActiveWebOrMediaContext = isKnownBrowser || isYouTube || isReddit || trimmedUrl.isNotEmpty()
        if (isActiveWebOrMediaContext && input.customBlockedDomains.isNotEmpty()) {
            val matchedCustomDomain = input.customBlockedDomains.firstOrNull { cd ->
                val d = cd.trim().lowercase()
                d.isNotEmpty() && (
                    host == d ||
                        host.endsWith(".$d") ||
                        decodedUrl.contains(d, ignoreCase = true) ||
                        (isKnownBrowser && (input.title.contains(d, ignoreCase = true) || input.uiText.contains(d, ignoreCase = true)))
                    )
            }
            if (matchedCustomDomain != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "custom_domain_block",
                    reason = "Blocked opened custom domain: $matchedCustomDomain",
                    confidence = 0.99f,
                    matchedRule = "CUSTOM_DOMAINS",
                )
            }
        }
        if (isActiveWebOrMediaContext && input.customBlockedKeywords.isNotEmpty()) {
            val matchedCustomKw = input.customBlockedKeywords.firstOrNull { kw ->
                val k = kw.trim()
                k.length >= 3 && combinedBlob.contains(k, ignoreCase = true)
            }
            if (matchedCustomKw != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "custom_keyword_block",
                    reason = "Blocked custom keyword: $matchedCustomKw",
                    confidence = 0.97f,
                    matchedRule = "CUSTOM_KEYWORDS",
                )
            }
        }
        // Only check ADULT_DOMAINS_RE against opened browser URL / active browser header (ignore passive links in notes/chats)
        if (isActiveWebOrMediaContext) {
            val domainTarget = if (cleanHeaderBlob.isNotBlank()) cleanHeaderBlob else if (isKnownBrowser) combinedBlob else ""
            val domainMatch = if (domainTarget.isNotBlank()) ADULT_DOMAINS_RE.find(domainTarget) else null
            if (domainMatch != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "adult_domain",
                    reason = "Blocked opened adult domain: ${domainMatch.value}",
                    confidence = 0.99f,
                    matchedRule = "ADULT_DOMAINS_RE",
                )
            }
        }

        // 3. Reddit 18+ NSFW gate
        if (isReddit) {
            val gateMatch = REDDIT_NSFW_GATE_RE.find(combinedBlob)
            if (gateMatch != null) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "reddit_nsfw",
                    reason = "Blocked Reddit 18+ / NSFW gate: ${gateMatch.value}",
                    confidence = 0.96f,
                    matchedRule = "REDDIT_NSFW_GATE_RE",
                )
            }
        }

        // 4. Clean title / URL explicit checks (always instant Red)
        if (cleanHeaderBlob.isNotBlank()) {
            val headerExplicit = EXPLICIT_TERMS_RE.find(cleanHeaderBlob)
            if (headerExplicit != null) {
                val cat = if (isYouTube) "youtube_nsfw" else if (isReddit) "reddit_nsfw" else "explicit_text"
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = cat,
                    reason = "Blocked explicit URL/title term: ${headerExplicit.value}",
                    confidence = 0.95f,
                    matchedRule = "EXPLICIT_TERMS_RE(header)",
                )
            }
            val shortHeader = SHORT_EXPLICIT_TITLE_ONLY_RE.find(cleanHeaderBlob)
            if (shortHeader != null) {
                val cat = if (isYouTube) "youtube_nsfw" else if (isReddit) "reddit_nsfw" else "explicit_text"
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = cat,
                    reason = "Blocked explicit URL/title slang: ${shortHeader.value}",
                    confidence = 0.92f,
                    matchedRule = "SHORT_EXPLICIT_TITLE_ONLY_RE",
                )
            }
            if (ESCORT_TITLE_RE.containsMatchIn(cleanHeaderBlob) && !ESCORT_BENIGN_CONTEXT_RE.containsMatchIn(cleanHeaderBlob)) {
                return GuardDecision(
                    shouldBlock = true,
                    band = GuardBand.RED,
                    category = "adult_escort",
                    reason = "Blocked escort search/title (non-benign context)",
                    confidence = 0.93f,
                    matchedRule = "ESCORT_TITLE_RE",
                )
            }
        }

        // 5. Visual NudeNet 3-band evaluation
        val visualDecision = evaluateVisualDetections(input.visualDetections, isYouTube = isYouTube)
        if (visualDecision.band == GuardBand.RED) {
            return visualDecision
        }

        // 6. Body UI / OCR text checks (only in browsers, YouTube, or Reddit — never on passive notes/chat apps!)
        if (isActiveWebOrMediaContext && bodyBlob.isNotBlank()) {
            // YouTube Android app puts the real video title & search query in uiText (since url/title are empty).
            if (isYouTube) {
                val ytSuggestiveUi = YOUTUBE_SUGGESTIVE_TITLE_RE.find(input.uiText)
                if (ytSuggestiveUi != null) {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "youtube_suggestive_block",
                        reason = "Blocked risky YouTube title/UI: ${ytSuggestiveUi.value}",
                        confidence = 0.94f,
                        matchedRule = "YOUTUBE_SUGGESTIVE_TITLE_RE",
                    )
                }
                val ytExplicitUi = EXPLICIT_TERMS_RE.find(input.uiText)
                if (ytExplicitUi != null) {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "youtube_nsfw_ui",
                        reason = "Blocked explicit YouTube UI/title: ${ytExplicitUi.value}",
                        confidence = 0.95f,
                        matchedRule = "YOUTUBE_EXPLICIT_UI",
                    )
                }
                val ytSuggestiveOcr = YOUTUBE_SUGGESTIVE_TITLE_RE.find(input.ocrText)
                if (ytSuggestiveOcr != null && (visualDecision.band == GuardBand.AMBER || input.uiText.isBlank())) {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "youtube_suggestive_ocr",
                        reason = "Blocked risky YouTube visual+OCR: ${ytSuggestiveOcr.value}",
                        confidence = 0.93f,
                        matchedRule = "YOUTUBE_SUGGESTIVE_OCR",
                    )
                }
            }

            val bodyMatches = EXPLICIT_TERMS_RE.findAll(bodyBlob).map { it.value.lowercase() }.distinct().toList()
            if (bodyMatches.isNotEmpty()) {
                if (isYouTube) {
                    val hardcoreHit = YOUTUBE_HARDCORE_OCR_RE.find(bodyBlob)
                    if (hardcoreHit != null || bodyMatches.size >= 2 || visualDecision.band == GuardBand.AMBER) {
                        return GuardDecision(
                            shouldBlock = true,
                            band = GuardBand.RED,
                            category = "youtube_nsfw_ocr",
                            reason = "Blocked YouTube explicit content: ${hardcoreHit?.value ?: bodyMatches.joinToString(", ")}",
                            confidence = 0.93f,
                            matchedRule = "YOUTUBE_OCR_GUARD",
                        )
                    }
                    // Single non-hardcore commentary hit in OCR-only on YouTube -> Amber (no blind false close)
                    return GuardDecision(
                        shouldBlock = false,
                        band = GuardBand.AMBER,
                        category = "youtube_commentary_amber",
                        reason = "Single YouTube commentary/OCR hit routed to Amber: ${bodyMatches.first()}",
                        confidence = 0.55f,
                        matchedRule = "YOUTUBE_SINGLE_OCR_AMBER",
                    )
                } else {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "explicit_ocr_or_ui",
                        reason = "Blocked explicit on-screen text: ${bodyMatches.first()}",
                        confidence = 0.92f,
                        matchedRule = "EXPLICIT_TERMS_RE(body)",
                    )
                }
            }
        }

        if (visualDecision.band == GuardBand.AMBER) {
            val activeAmberPolicy = effectiveInput.amberPolicy
            val blockOnAmber = activeAmberPolicy == AmberPolicy.CLOSE_APP
            val lateNightTag = if (input.lateNightActive && input.amberPolicy != AmberPolicy.CLOSE_APP) " • Late-Night Strict" else ""
            return visualDecision.copy(
                shouldBlock = blockOnAmber,
                amberAction = activeAmberPolicy,
                reason = "${visualDecision.reason} [policy=${activeAmberPolicy.label}$lateNightTag]",
            )
        }

        return GuardDecision(false, GuardBand.GREEN, "safe", "Content allowed", 0f, "clean")
    }

    fun evaluateVisualDetections(
        detections: List<VisualDetection>,
        isYouTube: Boolean = false,
    ): GuardDecision {
        if (detections.isEmpty()) {
            return GuardDecision(false, GuardBand.GREEN, "visual_clean", "No visual NSFW detections", 0f, "visual_clean")
        }

        var topAmber: VisualDetection? = null

        for (det in detections) {
            val label = det.label.uppercase()
            val score = det.score

            if (label in HARDCORE_VISUAL_CLASSES) {
                val cutoff = if (isYouTube && label == "MALE_GENITALIA_EXPOSED") {
                    YOUTUBE_MALE_GENITALIA_RED_THRESHOLD
                } else {
                    RED_GENITALIA_THRESHOLD
                }
                if (score >= cutoff) {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "visual_nsfw_hardcore",
                        reason = "NudeNet Red: $label (${"%.2f".format(score)})",
                        confidence = score,
                        matchedRule = "NUDENET_RED_HARDCORE",
                    )
                } else if (score >= AMBER_MIN_THRESHOLD) {
                    if (topAmber == null || score > topAmber.score) topAmber = det
                }
            } else if (label in EXPLICIT_VISUAL_CLASSES) {
                if (score >= RED_EXPOSED_THRESHOLD) {
                    return GuardDecision(
                        shouldBlock = true,
                        band = GuardBand.RED,
                        category = "visual_nsfw_exposed",
                        reason = "NudeNet Red: $label (${"%.2f".format(score)})",
                        confidence = score,
                        matchedRule = "NUDENET_RED_EXPOSED",
                    )
                } else if (score >= AMBER_MIN_THRESHOLD) {
                    if (topAmber == null || score > topAmber.score) topAmber = det
                }
            } else if (label in AMBER_COVERED_CLASSES && score >= AMBER_COVERED_THRESHOLD) {
                if (topAmber == null || score > topAmber.score) topAmber = det
            }
        }

        if (topAmber != null) {
            return GuardDecision(
                shouldBlock = false,
                band = GuardBand.AMBER,
                category = "visual_nsfw_amber",
                reason = "NudeNet Amber borderline: ${topAmber.label} (${"%.2f".format(topAmber.score)})",
                confidence = topAmber.score,
                matchedRule = "NUDENET_AMBER",
            )
        }

        return GuardDecision(false, GuardBand.GREEN, "visual_clean", "Visual scan clean", 0f, "visual_clean")
    }
}

