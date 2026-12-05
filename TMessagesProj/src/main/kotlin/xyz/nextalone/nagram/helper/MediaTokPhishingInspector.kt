package xyz.nextalone.nagram.helper

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * MediaTok Scam & Phishing Link Inspector for Android.
 * Appears ONLY when long-pressing a message that contains at least one URL/link.
 * Runs instant local forensics + live SSRF-safe redirect unwrapping, Cloudflare Security (1.1.1.2)
 * malware/phishing DoH lookup, and RDAP domain age verification.
 */
object MediaTokPhishingInspector {

    data class ExtractedLink(
        val url: String,
        val displayText: String?,
        val source: String
    )

    private data class LocalAnalysis(
        val score: Int,
        val reasons: List<String>,
        val isIpLogger: Boolean,
        val isShortener: Boolean
    )

    private val plainUrlRegex = Regex(
        """(?:https?://[^\s<>"'()]+|(?:^|(?<=[\s("'«]))(?:(?:[a-zA-Z0-9\u0400-\u04FF-]+\.)+(?:com|org|net|ru|su|me|io|tg|ton|xyz|top|click|site|online|shop|app|dev|cc|gg|tv|co|info|biz|pro|vip|icu|cfd|sbs|tk|ml|ga|cf|gq|buzz|pw|uk|de|fr|ua|kz|by|uz|ai|ly|gd|to)(?:/[^\s<>"'()]*)?))""",
        RegexOption.IGNORE_CASE
    )

    private val ipLoggers = setOf(
        "grabify.link", "iplogger.org", "iplogger.com", "iplogger.ru", "iplogger.co",
        "2no.co", "yip.su", "blasze.tk", "blasze.com", "ps3cfw.com", "bmwforum.co",
        "leancoding.co", "stopify.co", "lovebird.guru", "trulove.guru", "dateing.club",
        "shrekis.life", "headshot.monster", "gaming-at-my.best", "progaming.monster",
        "yourmy.monster", "imageshare.best", "screenshot.best", "gamingfun.me",
        "catsnthing.com", "curiouscat.club", "joinmy.site", "fortnitechat.site",
        "fortnight.space", "freegiftcards.co", "spottyfly.com", "maper.info",
        "wl.gl", "ed.tc", "bc.ax"
    )

    private val shorteners = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "clck.ru", "goo.su", "cutt.ly", "is.gd",
        "rb.gy", "rebrand.ly", "vk.cc", "ow.ly", "buff.ly", "shorturl.at", "u.to", "tiny.cc",
        "surl.li", "soo.gd", "lnkd.in", "shrtco.de", "qps.ru", "cli.co"
    )

    private val riskyTlds = setOf(
        ".xyz", ".top", ".click", ".buzz", ".tk", ".ml", ".ga", ".cf", ".gq",
        ".cfd", ".sbs", ".icu", ".vip", ".cyou", ".monster", ".pw", ".rest",
        ".cam", ".fit", ".loan", ".work", ".zip", ".mov", ".link", ".ph",
        ".shop", ".store", ".live", ".club", ".ws"
    )

    private val twoLevelSuffixes = setOf(
        "co.uk", "org.uk", "com.au", "com.br", "com.tr", "co.jp", "com.ua",
        "ru.com", "net.ru", "org.ru", "com.ru"
    )

    private data class BrandTarget(
        val keyword: String,
        val official: List<String>,
        val displayName: String
    )

    private val brandTargets = listOf(
        BrandTarget("telegram", listOf("telegram.org", "telegram.me", "t.me", "cdn-telegram.org"), "Telegram"),
        BrandTarget("telegra", listOf("telegram.org", "telegram.me", "telegra.ph"), "Telegram"),
        BrandTarget("fragment", listOf("fragment.com"), "Fragment"),
        BrandTarget("tonkeeper", listOf("tonkeeper.com"), "Tonkeeper"),
        BrandTarget("getgems", listOf("getgems.io"), "Getgems"),
        BrandTarget("binance", listOf("binance.com", "binance.us"), "Binance"),
        BrandTarget("bybit", listOf("bybit.com"), "Bybit"),
        BrandTarget("okx", listOf("okx.com"), "OKX"),
        BrandTarget("metamask", listOf("metamask.io"), "MetaMask"),
        BrandTarget("phantom", listOf("phantom.app", "phantom.com"), "Phantom"),
        BrandTarget("sberbank", listOf("sberbank.ru", "sberbank.com", "sber.ru"), "Сбербанк"),
        BrandTarget("tinkoff", listOf("tinkoff.ru", "tbank.ru"), "Т-Банк"),
        BrandTarget("tbank", listOf("tbank.ru"), "Т-Банк"),
        BrandTarget("gosuslugi", listOf("gosuslugi.ru"), "Госуслуги"),
        BrandTarget("steam", listOf("steampowered.com", "steamcommunity.com", "steamstatic.com"), "Steam"),
        BrandTarget("discord", listOf("discord.com", "discord.gg", "discordapp.com"), "Discord"),
        BrandTarget("appleid", listOf("apple.com", "icloud.com"), "Apple ID"),
        BrandTarget("icloud", listOf("icloud.com", "apple.com"), "iCloud")
    )

    private val phishingPathKeywords = listOf(
        Triple("seed", "Ключевое слово seed в ссылке (риск кражи кошелька)", 55),
        Triple("mnemonic", "Ключевое слово mnemonic в ссылке (риск кражи кошелька)", 55),
        Triple("drainer", "Упоминание drainer в адресе", 75),
        Triple("airdrop", "Приманка airdrop в ссылке", 35),
        Triple("claim", "Приманка claim/получения приза в ссылке", 30),
        Triple("free-premium", "Приманка бесплатного Telegram Premium", 60),
        Triple("tg-premium", "Поддельный подарок Telegram Premium", 60),
        Triple("nitro", "Приманка бесплатного Nitro", 45),
        Triple("wallet-connect", "Подозрительное подключение кошелька", 45),
        Triple("connect-wallet", "Подозрительное подключение кошелька", 45),
        Triple("verify-account", "Запрос верификации аккаунта", 50),
        Triple("auth-code", "Запрос кода авторизации", 55),
        Triple("steam-gift", "Фейк-подарок Steam", 55)
    )

    private val scamPhrases = listOf(
        Triple("сид-фраз", "Запрос сид-фразы (seed phrase) — 100% кража кошелька", 80),
        Triple("seed phrase", "Запрос seed phrase — кража кошелька", 80),
        Triple("12 слов", "Запрос 12 слов восстановления кошелька", 70),
        Triple("24 слова", "Запрос 24 слов восстановления кошелька", 70),
        Triple("проголосуй за", "Схема угона аккаунта («проголосуй по ссылке»)", 65),
        Triple("бесплатный premium", "Приманка «Бесплатный Telegram Premium»", 55),
        Triple("подарил вам telegram premium", "Фишинговый фейк-подарок Premium", 65),
        Triple("подключи кошелек", "Возможный TonConnect/WalletConnect дрейнер", 45),
        Triple("удвоим ton", "Скам-обещание удвоения крипты", 75),
        Triple("код из sms", "Попытка выманить код входа", 70)
    )

    @JvmStatic
    fun hasLinks(msg: MessageObject?): Boolean {
        if (msg == null) return false
        return extractLinks(msg).isNotEmpty()
    }

    @JvmStatic
    fun extractLinks(msg: MessageObject?): List<ExtractedLink> {
        if (msg == null) return emptyList()
        val result = ArrayList<ExtractedLink>()
        val seen = HashSet<String>()

        fun appendLink(raw: String?, displayText: String?, source: String) {
            val trimmed = raw?.trim()?.trim('(', ')', '[', ']', '<', '>', '"', '\'', '.', ',', '!', '?', ';', ':') ?: return
            if (trimmed.isEmpty() || trimmed.length > 2048) return
            val lower = trimmed.lowercase(Locale.ROOT)
            val norm = if (
                lower.startsWith("http://") ||
                lower.startsWith("https://") ||
                lower.startsWith("tg://") ||
                lower.startsWith("ton://") ||
                lower.startsWith("javascript:") ||
                lower.startsWith("data:") ||
                lower.startsWith("file:") ||
                lower.startsWith("vbscript:") ||
                lower.startsWith("about:")
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val key = "${norm.lowercase(Locale.ROOT)}|${(displayText ?: "").lowercase(Locale.ROOT)}"
            if (seen.add(key)) {
                result.add(ExtractedLink(norm, displayText?.takeIf { it.isNotBlank() }, source))
            }
        }

        val owner = msg.messageOwner
        val rawText = owner?.message ?: msg.messageText?.toString() ?: msg.caption?.toString() ?: ""

        if (owner?.entities != null) {
            for (entity in owner.entities) {
                val start = entity.offset.coerceIn(0, rawText.length)
                val end = (entity.offset + entity.length).coerceIn(start, rawText.length)
                val snippet = if (end > start) rawText.substring(start, end) else ""
                when (entity) {
                    is TLRPC.TL_messageEntityUrl -> appendLink(snippet, null, "Текст")
                    is TLRPC.TL_messageEntityTextUrl -> appendLink(entity.url, snippet, "Скрытая ссылка")
                }
            }
        }

        val media = owner?.media
        if (media is TLRPC.TL_messageMediaWebPage && media.webpage != null && !media.webpage.url.isNullOrBlank()) {
            appendLink(media.webpage.url, null, "Превью")
        }

        val markup = owner?.reply_markup
        if (markup is TLRPC.TL_replyInlineMarkup) {
            for (row in markup.rows) {
                if (row?.buttons == null) continue
                for (btn in row.buttons) {
                    val btnUrl = btn?.getUrl()
                    if (!btnUrl.isNullOrBlank()) {
                        appendLink(btnUrl, btn.text, "Кнопка")
                    }
                }
            }
        }

        if (rawText.isNotBlank()) {
            for (m in plainUrlRegex.findAll(rawText).take(12)) {
                val cand = m.value.trim('(', ')', '[', ']', '<', '>', '"', '\'', '.', ',', '!', '?', ';', ':')
                if (!cand.contains('.') || (cand.contains('@') && !cand.startsWith("http", ignoreCase = true))) continue
                val norm = if (cand.startsWith("http://", true) || cand.startsWith("https://", true)) cand else "https://$cand"
                if (result.none { it.url.equals(norm, ignoreCase = true) }) {
                    appendLink(norm, null, "Текст")
                }
            }
        }

        return result
    }

    @JvmStatic
    fun stripTrackingParameters(rawUrl: String): Pair<String, Int> {
        val trackers = setOf(
            "fbclid", "yclid", "gclid", "dclid", "msclkid", "ttclid", "twclid",
            "mc_cid", "mc_eid", "igshid", "igsh", "si", "_openstat",
            "ref_src", "ref", "share_id", "tt_from", "from_sp", "spm", "feature"
        )
        return try {
            val uri = URI(rawUrl)
            val query = uri.rawQuery ?: return Pair(rawUrl, 0)
            val kept = ArrayList<String>()
            var removed = 0
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val name = (if (eq >= 0) part.substring(0, eq) else part).lowercase(Locale.ROOT)
                if (name.startsWith("utm_") || trackers.contains(name)) {
                    removed++
                } else {
                    kept.add(part)
                }
            }
            if (removed == 0) return Pair(rawUrl, 0)
            val newQuery = if (kept.isEmpty()) null else kept.joinToString("&")
            val sb = StringBuilder()
            if (!uri.scheme.isNullOrEmpty()) sb.append(uri.scheme).append(':')
            if (uri.rawAuthority != null) sb.append("//").append(uri.rawAuthority)
            if (uri.rawPath != null) sb.append(uri.rawPath)
            if (newQuery != null) sb.append('?').append(newQuery)
            if (uri.rawFragment != null) sb.append('#').append(uri.rawFragment)
            Pair(sb.toString(), removed)
        } catch (_: Throwable) {
            Pair(rawUrl, 0)
        }
    }

    @JvmStatic
    fun inspectTextAnomalies(text: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var bidiCount = 0
        var zwCount = 0
        for (ch in text) {
            val code = ch.code
            if (code in 0x202A..0x202E || code in 0x2066..0x2069) {
                bidiCount++
            } else if (code == 0x200B || code == 0x200C || code == 0x2060 || code == 0xFEFF) {
                zwCount++
            }
        }
        if (bidiCount > 0) {
            out.add(Pair(85, "Скрытое Bidi/RLO-переворачивание текста ($bidiCount симв.) — маскировка .exe/.apk под фото/PDF"))
        }
        if (zwCount >= 3) {
            out.add(Pair(25, "В тексте скрыты невидимые zero-width символы ($zwCount шт.) — возможная водяная метка утечки"))
        }
        val low = text.lowercase(Locale.ROOT)
        val dangerExts = listOf(".exe", ".apk", ".scr", ".bat", ".cmd", ".vbs", ".lnk", ".msi", ".ps1", ".hta")
        val decoyExts = listOf(".pdf", ".jpg", ".jpeg", ".png", ".docx", ".xlsx", ".mp4", ".mov", ".txt", ".zip", ".rar")
        outer@ for (d in decoyExts) {
            for (x in dangerExts) {
                if (low.contains(d + x)) {
                    out.add(Pair(90, "Опасное двойное расширение файла ($d$x) — маскировка исполняемого файла"))
                    break@outer
                }
            }
        }
        return out
    }

    @JvmStatic
    fun extractTonAddress(text: String): String? {
        val match = Regex("(?<![A-Za-z0-9_-])((?:EQ|UQ)[A-Za-z0-9_-]{46})(?![A-Za-z0-9_-])").find(text)
        return match?.groupValues?.getOrNull(1)
    }

    private fun extractHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        try {
            val uri = URI(trimmed)
            if (!uri.host.isNullOrBlank()) return uri.host.lowercase(Locale.ROOT).trimEnd('.')
        } catch (_: Throwable) {
        }
        var s = trimmed.lowercase(Locale.ROOT)
        val sc = s.indexOf("://")
        if (sc >= 0) s = s.substring(sc + 3)
        for (sep in charArrayOf('/', '?', '#')) {
            val idx = s.indexOf(sep)
            if (idx >= 0) s = s.substring(0, idx)
        }
        val at = s.lastIndexOf('@')
        if (at >= 0) s = s.substring(at + 1)
        if (s.startsWith("[")) {
            val rb = s.indexOf(']')
            if (rb > 1) return s.substring(1, rb).trimEnd('.')
        }
        val colon = s.indexOf(':')
        if (colon >= 0) s = s.substring(0, colon)
        return s.trimEnd('.')
    }

    private fun registrableDomain(host: String): String {
        val clean = host.lowercase(Locale.ROOT).trimEnd('.')
        val parts = clean.split('.').filter { it.isNotEmpty() }
        if (parts.size < 2) return clean
        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (twoLevelSuffixes.contains(lastTwo) && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    private fun isIpHost(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    private fun isPrivateOrLocalHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trim()
        if (h.isEmpty() || h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) return true
        return try {
            val addrs = InetAddress.getAllByName(h)
            addrs.any { addr ->
                if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isMulticastAddress) {
                    return@any true
                }
                val b = addr.address
                if (b.size == 4) {
                    val a0 = b[0].toInt() and 0xFF
                    val a1 = b[1].toInt() and 0xFF
                    a0 == 10 || a0 == 127 || a0 == 0 ||
                        (a0 == 172 && a1 in 16..31) ||
                        (a0 == 192 && a1 == 168) ||
                        (a0 == 169 && a1 == 254) ||
                        (a0 == 100 && a1 in 64..127)
                } else if (b.size == 16) {
                    val b0 = b[0].toInt() and 0xFF
                    val b1 = b[1].toInt() and 0xFF
                    // Block IPv6 ULA fc00::/7 and site-local fec0::/10
                    if ((b0 and 0xFE) == 0xFC || (b0 == 0xFE && (b1 and 0xC0) == 0xC0)) {
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun detectIpLogger(host: String): String? {
        val h = host.lowercase(Locale.ROOT)
        return ipLoggers.firstOrNull { h == it || h.endsWith(".$it") }
    }

    private fun inspectSingleLinkLocal(link: ExtractedLink, overrideUrl: String? = null): LocalAnalysis {
        val target = overrideUrl ?: link.url
        val host = extractHost(target)
        val lowerUrl = target.lowercase(Locale.ROOT)
        var score = 0
        val reasons = ArrayList<String>()
        var isLogger = false
        var isShort = false

        fun add(pts: Int, msg: String) {
            if (!reasons.contains(msg)) {
                score += pts
                reasons.add(msg)
            }
        }

        if (lowerUrl.startsWith("javascript:") || lowerUrl.startsWith("data:") || lowerUrl.startsWith("file:") || lowerUrl.startsWith("vbscript:") || lowerUrl.startsWith("about:")) {
            add(95, "Опасная схема ссылки (${lowerUrl.take(14)})")
        }

        val dispRaw = link.displayText?.trim()
        if (!dispRaw.isNullOrEmpty()) {
            val dispLow = dispRaw.lowercase(Locale.ROOT)
            val realReg = registrableDomain(host)
            val candHosts = ArrayList<String>()
            if (dispLow.contains('.') && !dispLow.contains(' ')) {
                candHosts.add(extractHost(if (dispLow.startsWith("http")) dispLow else "https://$dispLow"))
            } else {
                for (m in plainUrlRegex.findAll(dispRaw).take(4)) {
                    val cand = m.value.trim('(', ')', '[', ']', '<', '>', '"', '\'', '.', ',', '!', '?', ';', ':')
                    if (cand.contains('.')) {
                        candHosts.add(extractHost(if (cand.startsWith("http", true)) cand else "https://$cand"))
                    }
                }
            }
            for (dispHost in candHosts) {
                val dispReg = registrableDomain(dispHost)
                if (dispReg.isNotEmpty() && realReg.isNotEmpty() && dispReg != realReg) {
                    add(85, "Скрытая подмена ссылки: показано «$dispHost», а ведёт на «$host»")
                    break
                }
            }
        }

        detectIpLogger(host)?.let { lg ->
            isLogger = true
            add(90, "Известный IP-логгер ($lg) — может раскрыть ваш IP-адрес")
        }

        val hasLat = host.any { it in 'a'..'z' || it in 'A'..'Z' }
        val hasCyr = host.any { it.code in 0x0400..0x04FF }
        if (hasLat && hasCyr) {
            add(85, "Подмена символов (кириллица + латиница / гомоглиф) в домене $host")
        } else if (host.contains("xn--")) {
            add(55, "Punycode-домен ($host) — возможна маскировка под известный сайт")
        }

        var hasAtAuthority = false
        try {
            val uri = URI(target)
            if (!uri.userInfo.isNullOrEmpty()) {
                hasAtAuthority = true
            }
        } catch (_: Throwable) {
        }
        if (!hasAtAuthority) {
            val schemePos = lowerUrl.indexOf("://")
            if (schemePos >= 0) {
                val after = lowerUrl.substring(schemePos + 3)
                var endAuth = after.length
                for (sep in charArrayOf('/', '?', '#')) {
                    val idx = after.indexOf(sep)
                    if (idx in 0 until endAuth) endAuth = idx
                }
                if (after.substring(0, endAuth).contains('@')) {
                    hasAtAuthority = true
                }
            }
        }
        if (hasAtAuthority) {
            add(70, "В адресе использован «@» для маскировки настоящего домена")
        }

        if (host.isNotEmpty() && isIpHost(host)) {
            add(55, "Ссылка ведёт напрямую на IP-адрес ($host) вместо домена")
        }

        if (host.isNotEmpty()) {
            val normHost = host.replace('0', 'o').replace('1', 'l').replace('3', 'e')
            for (b in brandTargets) {
                if ((host.contains(b.keyword) || normHost.contains(b.keyword)) &&
                    b.official.none { host == it || host.endsWith(".$it") }
                ) {
                    add(70, "Похож на поддельный сайт ${b.displayName} (домен $host)")
                    break
                }
            }
        }

        var hasRiskyTld = false
        for (tld in riskyTlds) {
            if (host.endsWith(tld)) {
                hasRiskyTld = true
                add(35, "Доменная зона повышенного риска ($tld)")
                break
            }
        }

        var hasLurePath = false
        for ((kw, desc, pts) in phishingPathKeywords) {
            if (lowerUrl.contains(kw)) {
                hasLurePath = true
                add(pts, desc)
            }
        }
        if (hasRiskyTld && hasLurePath) {
            add(25, "Комбинация рискованного домена и фишингового пути")
        }

        if (shorteners.contains(host) || shorteners.contains(registrableDomain(host))) {
            isShort = true
            if (overrideUrl == null) {
                add(20, "Сокращатель ссылок ($host) — скрывает конечный адрес")
            }
        }

        if (lowerUrl.startsWith("http://")) {
            add(15, "Незащищённое соединение HTTP (без шифрования HTTPS)")
        }

        return LocalAnalysis(score.coerceAtMost(100), reasons, isLogger, isShort)
    }

    @JvmStatic
    fun inspectMessage(activity: Activity?, msg: MessageObject?, resourcesProvider: Theme.ResourcesProvider?) {
        if (activity == null || activity.isFinishing || activity.isDestroyed || msg == null) return
        val links = extractLinks(msg)
        if (links.isEmpty()) {
            Toast.makeText(activity, "Ссылки в сообщении не найдены", Toast.LENGTH_SHORT).show()
            return
        }

        val primary = links[0]
        val rawText = msg.messageOwner?.message ?: msg.messageText?.toString() ?: msg.caption?.toString() ?: ""
        val localPrimary = inspectSingleLinkLocal(primary)

        var baseScore = localPrimary.score
        val baseReasons = ArrayList(localPrimary.reasons)
        val lowText = rawText.lowercase(Locale.ROOT).replace('ё', 'е')
        for ((needle, reason, pts) in scamPhrases) {
            if (lowText.contains(needle) && !baseReasons.contains(reason)) {
                baseScore = (baseScore + pts).coerceAtMost(100)
                baseReasons.add(reason)
            }
        }
        for ((pts, reason) in inspectTextAnomalies(rawText + " " + primary.url)) {
            if (!baseReasons.contains(reason)) {
                baseScore = (baseScore + pts).coerceAtMost(100)
                baseReasons.add(reason)
            }
        }
        for (extra in links.drop(1).take(4)) {
            val er = inspectSingleLinkLocal(extra)
            baseScore = maxOf(baseScore, er.score)
            for (r in er.reasons) {
                if (!baseReasons.contains(r)) baseReasons.add(r)
            }
        }

        val finalUrlRef = AtomicReference(primary.url)
        val reportRef = AtomicReference("")
        val detectedTon = extractTonAddress(rawText + " " + primary.url)

        fun buildReportText(
            score: Int,
            isChecking: Boolean,
            finalUrl: String,
            hops: Int,
            cfStatus: String,
            cfBlocked: Boolean,
            rdapStatus: String,
            tonStatus: String?,
            reasons: List<String>
        ): String {
            val verdict = when {
                score >= 55 || cfBlocked -> "🔴 ОПАСНО: Фишинг / Скам (риск $score/100)"
                score >= 25 -> "🟡 Подозрительно (риск $score/100)"
                isChecking -> "🛡️ Идёт проверка… (предварительно $score/100)"
                else -> "🟢 Безопасно (риск $score/100)"
            }
            val host = extractHost(finalUrl)
            val httpsLabel = when {
                finalUrl.startsWith("https://", true) -> "HTTPS (шифруется)"
                finalUrl.startsWith("http://", true) -> "HTTP (без шифрования)"
                else -> "Спец-схема"
            }
            val cleanRes = stripTrackingParameters(finalUrl)
            val sb = StringBuilder()
            sb.append(verdict).append("\n\n")
            sb.append("Домен: ").append(host.ifEmpty { "—" }).append('\n')
            sb.append("Ссылка: ").append(primary.url).append('\n')
            if (finalUrl != primary.url) {
                sb.append("Конечный адрес (").append(hops).append(" перех.): ").append(finalUrl).append('\n')
            }
            if (cleanRes.second > 0) {
                sb.append("Трекеры (-").append(cleanRes.second).append(" UTM/ref): при копировании будут очищены\n")
            }
            if (links.size > 1) {
                sb.append("Ещё ссылок в сообщении: ").append(links.size - 1).append(" (проверены локально)\n")
            }
            sb.append("\nCloudflare Security (1.1.1.2): ").append(cfStatus).append('\n')
            sb.append("Возраст домена (RDAP): ").append(rdapStatus).append('\n')
            sb.append("Шифрование: ").append(httpsLabel).append('\n')
            if (detectedTon != null) {
                sb.append("TON (").append(detectedTon.take(6)).append("…").append(detectedTon.takeLast(4)).append("): ")
                    .append(tonStatus ?: "Проверка TON…").append('\n')
            }
            sb.append('\n')
            if (reasons.isEmpty()) {
                sb.append(
                    if (isChecking) "Локальных угроз не найдено. Проверяем DNS и возраст домена…"
                    else "Признаков фишинга, подмены символов, IP-логгеров и скама не найдено."
                )
            } else {
                sb.append("Факторы анализа:\n")
                for (r in reasons) {
                    sb.append("• ").append(r).append('\n')
                }
            }
            return sb.toString().trim()
        }

        val initialText = buildReportText(
            score = baseScore,
            isChecking = !localPrimary.isIpLogger || detectedTon != null,
            finalUrl = primary.url,
            hops = 0,
            cfStatus = if (localPrimary.isIpLogger) "Пропущено (IP-логгер)" else "Проверка…",
            cfBlocked = false,
            rdapStatus = if (localPrimary.isIpLogger) "Пропущено (IP-логгер)" else "Проверка…",
            tonStatus = if (detectedTon != null) "Проверка TON…" else null,
            reasons = baseReasons
        )
        reportRef.set(initialText)

        val builder = AlertDialog.Builder(activity, resourcesProvider)
        builder.setTitle("Проверка на фишинг")
        builder.setMessage(initialText)
        builder.setPositiveButton("Копировать отчёт") { _, _ ->
            copyToClipboard(activity, reportRef.get(), "Отчёт проверки скопирован")
        }
        builder.setNeutralButton("Чистая ссылка") { _, _ ->
            val cleanRes = stripTrackingParameters(finalUrlRef.get())
            val msgToast = if (cleanRes.second > 0) "Чистая ссылка скопирована (-${cleanRes.second} трекеров)" else "Конечная ссылка скопирована"
            copyToClipboard(activity, cleanRes.first, msgToast)
        }
        builder.setNegativeButton("Закрыть", null)
        val dialog = builder.create()
        dialog.show()

        if (localPrimary.isIpLogger && detectedTon == null) return

        val activityRef = WeakReference(activity)
        val dialogRef = WeakReference(dialog)

        val worker = Thread {
            try {
                // 1. Safe redirect chain (max 5 hops, HEAD with GET fallback, no cookies, SSRF + IP-logger guard)
                var curUrl = primary.url
                var hops = 0
                var blockedReason: String? = null
                if (!localPrimary.isIpLogger) {
                    for (i in 0 until 5) {
                        val lower = curUrl.lowercase(Locale.ROOT)
                        if (!lower.startsWith("http://") && !lower.startsWith("https://")) break
                        val host = extractHost(curUrl)
                        if (host.isEmpty()) break
                        if (detectIpLogger(host) != null) {
                            blockedReason = "Редирект ведёт на IP-логгер ($host) — переход остановлен"
                            break
                        }
                        if (isPrivateOrLocalHost(host)) {
                            blockedReason = "Редирект ведёт на локальный/приватный хост ($host)"
                            break
                        }
                        fun probeOnce(method: String): Pair<String?, Int> {
                            var conn: HttpURLConnection? = null
                            return try {
                                conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                                    requestMethod = method
                                    instanceFollowRedirects = false
                                    connectTimeout = 4000
                                    readTimeout = 4000
                                    setRequestProperty("User-Agent", "MediaTok-LinkGuard/1.0")
                                    if (method == "GET") {
                                        setRequestProperty("Range", "bytes=0-0")
                                    }
                                }
                                val code = conn.responseCode
                                val loc = if (code in 300..399) conn.getHeaderField("Location") else null
                                val resolved = if (!loc.isNullOrBlank()) URL(URL(curUrl), loc).toString() else null
                                Pair(resolved, code)
                            } catch (_: Throwable) {
                                Pair(null, 0)
                            } finally {
                                conn?.disconnect()
                            }
                        }
                        var (nextLoc, statusCode) = probeOnce("HEAD")
                        if (nextLoc.isNullOrBlank() && (statusCode == 405 || statusCode == 501)) {
                            val fallback = probeOnce("GET")
                            nextLoc = fallback.first
                        }
                        if (!nextLoc.isNullOrBlank() && nextLoc != curUrl) {
                            curUrl = nextLoc
                            hops++
                        } else {
                            break
                        }
                    }
                }

                // Final-hop SSRF & IP-logger guard after redirect loop exit
                if (blockedReason == null) {
                    val finalLow = curUrl.lowercase(Locale.ROOT)
                    if (finalLow.startsWith("http://") || finalLow.startsWith("https://")) {
                        val fh = extractHost(curUrl)
                        if (fh.isNotEmpty()) {
                            if (detectIpLogger(fh) != null) {
                                blockedReason = "Редирект ведёт на IP-логгер ($fh) — переход остановлен"
                            } else if (isPrivateOrLocalHost(fh)) {
                                blockedReason = "Редирект ведёт на локальный/приватный хост ($fh)"
                            }
                        }
                    }
                }

                val finalTarget = curUrl
                finalUrlRef.set(finalTarget)
                val finalHost = extractHost(finalTarget)
                val finalLocal = inspectSingleLinkLocal(primary, finalTarget)

                var mergedScore = maxOf(baseScore, finalLocal.score)
                val mergedReasons = ArrayList(baseReasons)
                for (r in finalLocal.reasons) {
                    if (!mergedReasons.contains(r)) mergedReasons.add(r)
                }
                if (blockedReason != null) {
                    mergedScore = maxOf(mergedScore, 90)
                    if (!mergedReasons.contains(blockedReason)) mergedReasons.add(0, blockedReason)
                }

                val cfStatusRef = AtomicReference(if (localPrimary.isIpLogger) "Пропущено (IP-логгер)" else "Недоступно")
                val cfBlockedRef = AtomicBoolean(false)
                val rdapStatusRef = AtomicReference(if (localPrimary.isIpLogger) "Пропущено (IP-логгер)" else "Неизвестно")
                val rdapPtsRef = AtomicInteger(0)
                val rdapReasonRef = AtomicReference<String?>(null)
                val tonStatusRef = AtomicReference(if (detectedTon != null) "Не удалось загрузить" else null)
                val tonScamRef = AtomicBoolean(false)

                val finalLower = finalTarget.lowercase(Locale.ROOT)
                val isFinalHttp = finalLower.startsWith("http://") || finalLower.startsWith("https://")
                val doDomainChecks = !localPrimary.isIpLogger && blockedReason == null && isFinalHttp && finalHost.isNotEmpty() && finalHost.contains('.') && !isIpHost(finalHost)
                val latchCount = (if (doDomainChecks) 2 else 0) + (if (detectedTon != null) 1 else 0)

                if (latchCount > 0) {
                    val latch = CountDownLatch(latchCount)

                    if (detectedTon != null) {
                        Thread {
                            var conn: HttpURLConnection? = null
                            try {
                                val enc = URLEncoder.encode(detectedTon, "UTF-8")
                                conn = (URL("https://tonapi.io/v2/accounts/$enc").openConnection() as HttpURLConnection).apply {
                                    connectTimeout = 5000
                                    readTimeout = 5000
                                    setRequestProperty("Accept", "application/json")
                                    setRequestProperty("User-Agent", "MediaTok-LinkGuard/1.0")
                                }
                                if (conn.responseCode == 200) {
                                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                                    val json = JSONObject(body)
                                    val nano = json.optString("balance", json.optLong("balance", 0L).toString()).toDoubleOrNull() ?: 0.0
                                    val tonBal = nano / 1_000_000_000.0
                                    val st = json.optString("status", "unknown")
                                    val isScam = json.optBoolean("is_scam", false)
                                    val tag = json.optString("name", "")
                                    if (isScam) tonScamRef.set(true)
                                    val prefix = if (isScam) "СКАМ · " else ""
                                    val tagPart = if (tag.isNotBlank()) " · $tag" else ""
                                    tonStatusRef.set(String.format(Locale.US, "%s%.2f TON (%s)%s", prefix, tonBal, st, tagPart))
                                }
                            } catch (_: Throwable) {
                            } finally {
                                conn?.disconnect()
                                latch.countDown()
                            }
                        }.start()
                    }

                    if (doDomainChecks) {
                        // 2a. Cloudflare Security 1.1.1.2 DoH
                        Thread {
                            var conn: HttpURLConnection? = null
                            try {
                                val q = URLEncoder.encode(finalHost, "UTF-8")
                                conn = (URL("https://security.cloudflare-dns.com/dns-query?name=$q&type=A").openConnection() as HttpURLConnection).apply {
                                    connectTimeout = 5000
                                    readTimeout = 5000
                                    setRequestProperty("Accept", "application/dns-json")
                                }
                                if (conn.responseCode == 200) {
                                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                                    val json = JSONObject(body)
                                    val answers = json.optJSONArray("Answer")
                                    var zeroIp = false
                                    if (answers != null) {
                                        for (i in 0 until answers.length()) {
                                            if (answers.optJSONObject(i)?.optString("data") == "0.0.0.0") {
                                                zeroIp = true
                                            }
                                        }
                                    }
                                    val comments = json.optJSONArray("Comment")
                                    var censored = false
                                    if (comments != null) {
                                        for (i in 0 until comments.length()) {
                                            val c = comments.optString(i, "").lowercase(Locale.ROOT)
                                            if (c.contains("censored") || c.contains("ede(16)") || c.contains("malware") || c.contains("phishing")) {
                                                censored = true
                                            }
                                        }
                                    }
                                    if (zeroIp || censored) {
                                        cfBlockedRef.set(true)
                                        cfStatusRef.set("УГРОЗА (заблокирован)")
                                    } else {
                                        cfStatusRef.set("Чисто")
                                    }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                conn?.disconnect()
                                latch.countDown()
                            }
                        }.start()

                        // 2b. RDAP Domain Age
                        Thread {
                            var conn: HttpURLConnection? = null
                            try {
                                val regDom = registrableDomain(finalHost)
                                val enc = URLEncoder.encode(regDom, "UTF-8")
                                conn = (URL("https://rdap.org/domain/$enc").openConnection() as HttpURLConnection).apply {
                                    connectTimeout = 5500
                                    readTimeout = 5500
                                    setRequestProperty("Accept", "application/rdap+json")
                                    setRequestProperty("User-Agent", "MediaTok-LinkGuard/1.0")
                                }
                                if (conn.responseCode == 200) {
                                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                                    val events = JSONObject(body).optJSONArray("events")
                                    if (events != null) {
                                        for (i in 0 until events.length()) {
                                            val ev = events.optJSONObject(i) ?: continue
                                            if (ev.optString("eventAction") == "registration") {
                                                val dateStr = ev.optString("eventDate", "")
                                                val regMs = parseIsoUtc(dateStr)
                                                if (regMs > 0L) {
                                                    val days = ((System.currentTimeMillis() - regMs) / 86_400_000L).coerceAtLeast(0L).toInt()
                                                    val shortDate = dateStr.take(10)
                                                    when {
                                                        days < 14 -> {
                                                            rdapStatusRef.set("Свежий ($days дн. · $shortDate)")
                                                            rdapPtsRef.set(45)
                                                            rdapReasonRef.set("Очень свежий домен (создан $days дн. назад, $shortDate) — частый признак фишинга")
                                                        }
                                                        days < 60 -> {
                                                            rdapStatusRef.set("Новый ($days дн. · $shortDate)")
                                                            rdapPtsRef.set(25)
                                                            rdapReasonRef.set("Новый домен (создан $days дн. назад, $shortDate)")
                                                        }
                                                        days >= 365 -> rdapStatusRef.set("${days / 365} г. ($shortDate)")
                                                        else -> rdapStatusRef.set("$days дн. ($shortDate)")
                                                    }
                                                }
                                                break
                                            }
                                        }
                                    }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                conn?.disconnect()
                                latch.countDown()
                            }
                        }.start()
                    }

                    latch.await(6500, TimeUnit.MILLISECONDS)
                } else {
                    if (!localPrimary.isIpLogger) {
                        cfStatusRef.set("Пропущено (IP)")
                        rdapStatusRef.set("Нет домена")
                    }
                }

                val cfBlocked = cfBlockedRef.get()
                if (cfBlocked) {
                    mergedScore = maxOf(mergedScore, 95)
                    val r = "Домен в базе фишинга/малвари Cloudflare Security (1.1.1.2)!"
                    if (!mergedReasons.contains(r)) mergedReasons.add(0, r)
                }
                if (tonScamRef.get()) {
                    mergedScore = maxOf(mergedScore, 95)
                    val r = "TON-кошелёк помечен как SCAM в реестре TonAPI!"
                    if (!mergedReasons.contains(r)) mergedReasons.add(0, r)
                }
                val rdapPts = rdapPtsRef.get()
                if (rdapPts > 0) {
                    mergedScore = (mergedScore + rdapPts).coerceAtMost(100)
                    rdapReasonRef.get()?.let { rr ->
                        if (!mergedReasons.contains(rr)) mergedReasons.add(rr)
                    }
                }

                val updatedText = buildReportText(
                    score = mergedScore.coerceAtMost(100),
                    isChecking = false,
                    finalUrl = finalTarget,
                    hops = hops,
                    cfStatus = cfStatusRef.get(),
                    cfBlocked = cfBlocked,
                    rdapStatus = rdapStatusRef.get(),
                    tonStatus = tonStatusRef.get(),
                    reasons = mergedReasons
                )
                reportRef.set(updatedText)

                AndroidUtilities.runOnUIThread {
                    val act = activityRef.get()
                    val dlg = dialogRef.get()
                    if (act != null && dlg != null && !act.isFinishing && !act.isDestroyed && dlg.isShowing) {
                        dlg.setMessage(updatedText)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        worker.isDaemon = true
        worker.start()
    }

    private fun parseIsoUtc(raw: String): Long {
        if (raw.length < 10) return 0L
        val patterns = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd"
        )
        for (pat in patterns) {
            try {
                val sdf = SimpleDateFormat(pat, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val d = sdf.parse(raw.take(pat.length.coerceAtMost(raw.length)))
                if (d != null) return d.time
            } catch (_: Throwable) {
            }
        }
        return 0L
    }

    private fun copyToClipboard(context: Context, text: String, toast: String) {
        try {
            val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("MediaTok", text))
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}
