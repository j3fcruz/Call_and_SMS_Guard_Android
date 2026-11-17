package com.patronhubdevs.callsmsguard.core.threat

import java.net.IDN
import java.util.Locale

data class ParsedUrl(
    val original: String,
    val scheme: String?,
    /** Lowercase ASCII (punycode) host, or the bracketed IPv6 literal. */
    val host: String,
    /** The host as a person would read it (decoded IDN). */
    val unicodeHost: String,
    val port: Int?,
    val path: String,
    val userInfo: String?,
    val registrableDomain: String,
    val isIpHost: Boolean,
    /** scheme://host[:port]/path with default ports, fragment and credentials removed. */
    val normalized: String,
)

object UrlExtractor {
    private val EXPLICIT = Regex("""(?i)(?<![\w@])((?:https?://|www\.)[^\s<>"'`]+)""")
    private val BARE = Regex("""(?i)(?<![\w@./:-])((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24})(?::\d{1,5})?(/[^\s<>"'`]*)?""")
    private const val TRAILING = ".,;:!?)]}>'\"\u3002\u3001\u300D\u300F\uFF09"

    /** TLDs accepted for scheme-less "example.com" style links when no path follows. */
    private val BARE_TLDS = setOf(
        "com", "net", "org", "info", "biz", "io", "co", "ly", "gl", "cc", "ws", "jp", "uk", "de", "cn", "ru", "fr", "au", "ca", "kr", "tw",
        "top", "xyz", "click", "icu", "cfd", "sbs", "cyou", "buzz", "rest", "monster", "vip", "loan", "zip", "mov", "tk", "ml", "ga", "cf", "gq",
        "men", "stream", "gdn", "download", "racing", "win", "bid", "review", "party", "trade", "science", "shop", "site", "online", "live",
        "app", "link", "page", "support", "help",
    )

    fun extract(text: String): List<String> {
        val found = LinkedHashSet<String>()
        val taken = mutableListOf<IntRange>()
        for (m in EXPLICIT.findAll(text)) {
            val url = m.groupValues[1].trimEnd(*TRAILING.toCharArray())
            if (url.length > 4) {
                found.add(url)
                taken.add(m.range)
            }
        }
        for (m in BARE.findAll(text)) {
            if (taken.any { it.first <= m.range.first && m.range.first <= it.last }) continue
            val host = m.groupValues[1]
            val path = m.groupValues[2]
            val tld = host.substringAfterLast('.').lowercase(Locale.ROOT)
            if (path.isEmpty() && tld !in BARE_TLDS) continue
            val whole = (host + path).trimEnd(*TRAILING.toCharArray())
            if (whole.isNotEmpty()) found.add(whole)
        }
        return found.toList()
    }
}

object UrlAnalyzer {
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")
    private const val TRAILING = ".,;:!?)]}>'\"\u3002\u3001\u300D\u300F\uFF09"
    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val NUMERIC_HOST = Regex("^\\d{8,10}$")
    private val HEX_HOST = Regex("^(0x[0-9a-f]+)(\\.(0x[0-9a-f]+|\\d+))*$")

    private val MULTI_PART_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "me.uk", "ltd.uk", "plc.uk", "com.au", "net.au", "org.au", "co.jp", "ne.jp", "or.jp", "ac.jp",
        "go.jp", "co.nz", "co.za", "com.br", "com.mx", "com.tr", "co.kr", "or.kr", "com.sg", "com.hk", "com.tw", "com.cn", "net.cn",
        "org.cn", "co.in", "net.in", "org.in", "com.ar", "com.co", "com.pe", "com.ua", "com.ng", "co.id", "com.my", "com.ph", "com.vn",
        "com.pk", "com.bd", "com.eg", "co.il", "com.sa",
    )

    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "ow.ly", "buff.ly", "shorturl.at", "tiny.cc",
        "s.id", "rebrand.ly", "t.ly", "lnkd.in", "soo.gd", "v.gd", "bl.ink", "short.io", "qr.ae", "x.co", "adf.ly", "clck.ru",
    )

    private val SUSPICIOUS_TLDS = setOf(
        "top", "xyz", "click", "icu", "cfd", "sbs", "cyou", "buzz", "rest", "monster", "vip", "loan", "zip", "mov", "tk", "ml", "ga",
        "cf", "gq", "men", "country", "stream", "gdn", "download", "racing", "win", "bid", "review", "date", "party", "trade",
        "webcam", "science", "accountant", "faith", "cricket",
    )

    private val AUTH_WORDS = listOf("login", "signin", "sign-in", "verify", "verification", "secure", "account", "update", "confirm", "wallet", "password")

    fun parse(text: String): ParsedUrl? {
        val s = text.trim().trimEnd(*TRAILING.toCharArray())
        if (s.isEmpty()) return null
        var scheme: String? = null
        var rest = s
        SCHEME.find(s)?.let {
            scheme = it.groupValues[1].lowercase(Locale.ROOT)
            rest = s.substring(it.range.last + 1)
        }
        val authEnd = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authEnd)
        val tail = rest.substring(authEnd).substringBefore('#')

        var userInfo: String? = null
        var hostPort = authority
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
            userInfo = authority.substring(0, at)
            hostPort = authority.substring(at + 1)
        }

        var port: Int? = null
        var host: String
        if (hostPort.startsWith("[")) {
            val end = hostPort.indexOf(']')
            if (end < 0) return null
            host = hostPort.substring(0, end + 1)
            val after = hostPort.substring(end + 1)
            if (after.startsWith(":")) port = after.drop(1).toIntOrNull()
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0) {
                port = hostPort.substring(colon + 1).toIntOrNull()
                host = hostPort.substring(0, colon)
            } else {
                host = hostPort
            }
        }
        host = host.trimEnd('.')
        if (host.isEmpty()) return null

        val ascii = toAscii(host)
        val unicode = toUnicode(ascii)
        val ip = isIpHost(ascii)
        val registrable = registrableDomain(ascii, ip)
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val portPart = if (port != null && !defaultPort) ":$port" else ""
        val path = tail.ifEmpty { "/" }
        val normalized = "${scheme ?: "http"}://$ascii$portPart$path"
        return ParsedUrl(s, scheme, ascii, unicode, port, path, userInfo, registrable, ip, normalized)
    }

    fun normalize(text: String): String? = parse(text)?.normalized

    /** Returns the weighted findings for one URL. Deterministic and offline. */
    fun analyze(url: ParsedUrl): List<Finding> {
        val out = mutableListOf<Finding>()
        val shown = url.unicodeHost
        fun add(id: String, weight: Int, title: String, explanation: String) {
            out.add(Finding("url.$id", ThreatCategory.SUSPICIOUS_URL, weight, title, explanation, url.original.take(120)))
        }

        if (url.isIpHost) {
            add("ip_host", 30, "Link points to a raw IP address", "The link uses the address $shown instead of a domain name. Legitimate organizations almost always link to a named domain.")
        }
        url.userInfo?.let { info ->
            if (info.contains('.')) {
                add("userinfo_domain", 35, "Link hides its real destination", "Text before '@' ($info) looks like a domain, but the browser would actually open $shown.")
            } else {
                add("userinfo", 20, "Link contains embedded credentials", "The link has a user name before '@'. This is unusual in messages and is sometimes used to disguise the destination ($shown).")
            }
        }
        val labels = url.host.split('.')
        if (!url.isIpHost && labels.any { it.startsWith("xn--") }) {
            add("punycode", 20, "Link uses an internationalized domain", "The domain is written with non-ASCII characters (shown as $shown). Look-alike characters are sometimes used to imitate real sites.")
        }
        if (!url.isIpHost && hasMixedScriptLabel(url.unicodeHost)) {
            add("homograph", 40, "Domain mixes alphabets", "One part of the domain mixes letters from different alphabets (for example Latin and Cyrillic), a common look-alike trick: $shown.")
        }
        if (url.registrableDomain in SHORTENERS) {
            add("shortener", 15, "Link uses a URL shortener", "${url.registrableDomain} hides the final destination. This app does not follow links, so the real target is unknown.")
        }
        val tld = labels.last()
        if (!url.isIpHost && tld in SUSPICIOUS_TLDS) {
            add("tld", 15, "Domain ends in .$tld", "The .$tld ending is frequently used for throwaway domains. This is not proof of fraud on its own.")
        }
        val registrableLabels = url.registrableDomain.count { it == '.' } + 1
        if (!url.isIpHost && labels.size - registrableLabels >= 3) {
            add("subdomains", 10, "Unusually many subdomains", "The host $shown has ${labels.size - registrableLabels} subdomain levels, which can be used to push the real domain out of view.")
        }
        val mainLabel = url.registrableDomain.substringBefore('.')
        if (!url.isIpHost && mainLabel.count { it == '-' } >= 3) {
            add("hyphens", 10, "Domain name has many hyphens", "$mainLabel contains several hyphens, a pattern common in made-up domains.")
        }
        if (url.scheme == "http") {
            add("no_tls", 8, "Link is not encrypted", "The link uses http:// rather than https://.")
        }

        val lookalike = findLookalike(url)
        if (lookalike != null) {
            add("brand_lookalike", 40, "Domain imitates ${lookalike.first.name}", "The domain ${url.registrableDomain} contains \"${lookalike.second}\" but is not a domain ${lookalike.first.name} uses.")
        }

        val authHit = AUTH_WORDS.firstOrNull { (url.host + url.path).lowercase(Locale.ROOT).contains(it) }
        if (authHit != null && Brands.all.none { Brands.isLegitFor(it, url.registrableDomain) }) {
            add("auth_words", 8, "Link asks for sign-in or account action", "The link contains \"$authHit\" and points to a domain this app does not recognize.")
        }
        return out
    }

    /** The brand (and matching token) this URL's domain imitates, if any. */
    fun findLookalike(url: ParsedUrl): Pair<Brand, String>? {
        if (url.isIpHost) return null
        val flat = leetVariants(url.host.replace("-", "").replace(".", ""))
        for (brand in Brands.all) {
            if (Brands.isLegitFor(brand, url.registrableDomain)) continue
            for (token in brand.lookalikeTokens) {
                if (token.length >= 4 && flat.any { it.contains(token) }) return brand to token
            }
        }
        return null
    }

    private fun leetVariants(s: String): List<String> {
        val a = StringBuilder()
        val b = StringBuilder()
        for (c in s) {
            val mapped = when (c) {
                '0' -> 'o'
                '1' -> 'l'
                '3' -> 'e'
                '4' -> 'a'
                '5' -> 's'
                '7' -> 't'
                '$' -> 's'
                '@' -> 'a'
                else -> c
            }
            a.append(mapped)
            b.append(if (c == '1') 'i' else mapped)
        }
        return listOf(s, a.toString(), b.toString()).distinct()
    }

    private fun toAscii(host: String): String = try {
        IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT)
    } catch (e: IllegalArgumentException) {
        host.lowercase(Locale.ROOT)
    }

    private fun toUnicode(ascii: String): String = try {
        IDN.toUnicode(ascii, IDN.ALLOW_UNASSIGNED)
    } catch (e: IllegalArgumentException) {
        ascii
    }

    private fun isIpHost(host: String): Boolean =
        host.startsWith("[") || IPV4.matches(host) || NUMERIC_HOST.matches(host) || HEX_HOST.matches(host)

    private fun registrableDomain(host: String, isIp: Boolean): String {
        if (isIp) return host
        val labels = host.split('.')
        if (labels.size <= 2) return host
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in MULTI_PART_SUFFIXES) labels.takeLast(3).joinToString(".") else lastTwo
    }

    private fun hasMixedScriptLabel(unicodeHost: String): Boolean = unicodeHost.split('.').any { label ->
        val scripts = HashSet<Character.UnicodeScript>()
        label.codePoints().forEach { cp ->
            if (Character.isLetter(cp)) {
                val script = Character.UnicodeScript.of(cp)
                if (script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED) scripts.add(script)
            }
        }
        scripts.size > 1
    }
}
