package com.patronhubdevs.callsmsguard.core.threat

import java.util.regex.Pattern

/**
 * Offline, deterministic message scanner. The same input always yields the same score, verdict and
 * findings. Nothing is fetched, nothing is learned, and nothing here claims AI detection: it is
 * weighted pattern matching whose every contribution is shown to the user.
 */
class ThreatScanner(private val config: ScanConfig = ScanConfig()) {

    fun scan(
        body: String,
        userRules: List<ThreatRule> = emptyList(),
        reputation: SenderReputation? = null,
    ): ScanResult {
        val clean = TextNormalizer.clean(body)
        val lower = TextNormalizer.lower(clean)
        val findings = mutableListOf<Finding>()
        val notes = mutableListOf<String>()

        val urls = UrlExtractor.extract(clean)
        val parsed = urls.mapNotNull { UrlAnalyzer.parse(it) }

        keywordFindings(lower, findings)
        credentialRequestFinding(lower)?.let { findings.add(it) }
        regexFinding(
            Lexicon.authority, lower, ThreatCategory.AUTHORITY, "authority", 25,
            "Official-authority payment demand",
            "The message invokes an authority (tax office, police, court, customs...) in connection with a payment or penalty.",
        )?.let { findings.add(it) }
        regexFinding(
            Lexicon.relationshipScam, lower, ThreatCategory.RELATIONSHIP_SCAM, "relationship", 25,
            "\"New number\" family impersonation pattern",
            "The message pretends to be a relative who has a new phone number, a common setup for money requests.",
        )?.let { findings.add(it) }

        for (url in parsed) findings.addAll(UrlAnalyzer.analyze(url))
        impersonationFindings(lower, parsed, findings)
        pressureWithLink(findings, parsed)?.let { findings.add(it) }
        userRuleFindings(clean, userRules, findings, notes)

        if (reputation != null && reputation.adjustment != 0) {
            val title = if (reputation.adjustment > 0) "Sender history is unfavourable" else "Sender history is favourable"
            findings.add(Finding("reputation", ThreatCategory.REPUTATION, reputation.adjustment, title, reputation.explanation))
        }

        val score = findings.sumOf { it.weight }.coerceIn(0, 100)
        val verdict = when {
            score >= config.highRiskThreshold -> Verdict.HIGH_RISK
            score >= config.suspiciousThreshold -> Verdict.SUSPICIOUS
            else -> Verdict.CLEAN
        }
        return ScanResult(score, verdict, findings.toList(), urls, summarize(verdict, score, findings), notes)
    }

    private fun keywordFindings(lower: String, out: MutableList<Finding>) {
        for (cat in Lexicon.categories) {
            val hits = cat.phrases.filter { phraseRegex(it).containsMatchIn(lower) }
            if (hits.isEmpty()) continue
            val weight = cat.baseWeight + 5 * (minOf(hits.size, 3) - 1)
            out.add(
                Finding(
                    id = "kw.${cat.category.name.lowercase()}",
                    category = cat.category,
                    weight = weight,
                    title = cat.title,
                    explanation = cat.explanation,
                    evidence = hits.take(3).joinToString(", ") { "\"$it\"" },
                ),
            )
        }
    }

    private fun credentialRequestFinding(lower: String): Finding? {
        for (m in Lexicon.credentialRequest.findAll(lower)) {
            val before = lower.substring(maxOf(0, m.range.first - 16), m.range.first)
            if (Lexicon.negators.any { before.contains(it) }) continue
            return Finding(
                "kw.credential_request", ThreatCategory.CREDENTIAL_REQUEST, 30,
                "Asks you to hand over a password, PIN or code",
                "Legitimate organizations do not ask you to send passwords, PINs or one-time codes by message.",
                "\"${m.value.take(80)}\"",
            )
        }
        return null
    }

    private fun regexFinding(
        regex: Regex, lower: String, category: ThreatCategory, id: String, weight: Int, title: String, explanation: String,
    ): Finding? {
        val m = regex.find(lower) ?: return null
        return Finding("kw.$id", category, weight, title, explanation, "\"${m.value.take(100)}\"")
    }

    private fun impersonationFindings(lower: String, urls: List<ParsedUrl>, out: MutableList<Finding>) {
        if (urls.isEmpty()) return
        for (brand in Brands.all) {
            val mention = brand.mentionTokens.firstOrNull { phraseRegex(it).containsMatchIn(lower) } ?: continue
            if (urls.any { Brands.isLegitFor(brand, it.registrableDomain) }) continue
            val shown = urls.first().registrableDomain
            out.add(
                Finding(
                    "impersonation.${brand.name.lowercase().replace(' ', '_')}", ThreatCategory.IMPERSONATION, 40,
                    "Mentions ${brand.name} but links elsewhere",
                    "The message refers to ${brand.name}, yet none of its links go to a domain ${brand.name} is known to use (link goes to $shown).",
                    "\"$mention\"",
                ),
            )
        }
    }

    private fun pressureWithLink(findings: List<Finding>, urls: List<ParsedUrl>): Finding? {
        if (urls.isEmpty()) return null
        val unverified = urls.filter { u -> Brands.all.none { Brands.isLegitFor(it, u.registrableDomain) } }
        if (unverified.isEmpty()) return null
        val pressure = setOf(ThreatCategory.URGENCY, ThreatCategory.ACCOUNT_THREAT, ThreatCategory.FINANCIAL_LURE, ThreatCategory.DELIVERY_FEE)
        if (findings.none { it.category in pressure }) return null
        return Finding(
            "combo.pressure_link", ThreatCategory.PRESSURE_WITH_LINK, 10,
            "Pressure wording combined with a link",
            "The message pushes you to act and includes a link to ${unverified.first().registrableDomain}, a domain this app cannot verify.",
        )
    }

    private fun userRuleFindings(clean: String, rules: List<ThreatRule>, out: MutableList<Finding>, notes: MutableList<String>) {
        for (rule in rules) {
            if (!rule.enabled) continue
            if (ThreatRuleValidator.validate(rule.pattern, rule.isRegex, rule.weight) != null) {
                notes.add("Rule \"${rule.name}\" was skipped because it is invalid.")
                continue
            }
            val evidence: String? = if (rule.isRegex) {
                val flags = if (rule.caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                val matcher = Pattern.compile(rule.pattern, flags)
                    .matcher(DeadlineCharSequence(clean, System.nanoTime() + config.regexTimeoutMillis * 1_000_000))
                try {
                    if (matcher.find()) matcher.group().take(80) else null
                } catch (e: RegexTimeoutException) {
                    notes.add("Rule \"${rule.name}\" was skipped because it took too long to evaluate.")
                    null
                }
            } else {
                val idx = clean.indexOf(rule.pattern, ignoreCase = !rule.caseSensitive)
                if (idx >= 0) clean.substring(idx, idx + rule.pattern.length).take(80) else null
            }
            if (evidence != null) {
                out.add(
                    Finding(
                        "user.${rule.id}", ThreatCategory.USER_RULE, rule.weight,
                        "Matched your rule \"${rule.name}\"",
                        "Your ${if (rule.isRegex) "regular-expression" else "keyword"} rule \"${rule.name}\" matched this message (weight ${rule.weight}).",
                        "\"$evidence\"",
                    ),
                )
            }
        }
    }

    private val phraseCache = HashMap<String, Regex>()

    private fun phraseRegex(phrase: String): Regex = synchronized(phraseCache) {
        phraseCache.getOrPut(phrase) {
            val pre = if (phrase.first().isAsciiAlnum()) "(?<![a-z0-9])" else ""
            val post = if (phrase.last().isAsciiAlnum()) "(?![a-z0-9])" else ""
            Regex(pre + Regex.escape(phrase) + post)
        }
    }

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    private fun summarize(verdict: Verdict, score: Int, findings: List<Finding>): String {
        if (verdict == Verdict.CLEAN && findings.none { it.weight > 0 }) {
            return "No threat indicators found (score $score/100)."
        }
        val top = findings.filter { it.weight > 0 }.sortedByDescending { it.weight }.take(3).joinToString("; ") { it.title }
        return "${verdict.label} (score $score/100)" + if (top.isNotEmpty()) ": $top." else "."
    }
}
