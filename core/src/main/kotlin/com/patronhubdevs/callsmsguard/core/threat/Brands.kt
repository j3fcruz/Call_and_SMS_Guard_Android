package com.patronhubdevs.callsmsguard.core.threat

/**
 * A small, built-in registry of frequently impersonated brands and the registrable domains they
 * really use. It is intentionally short and conservative: it is a local heuristic, not threat
 * intelligence, and an unknown brand or bank is simply not covered.
 */
data class Brand(
    val name: String,
    /** Lowercase words that indicate the message claims to come from / be about this brand. */
    val mentionTokens: List<String>,
    /** Distinctive tokens (>= 4 letters, not ordinary words) used to detect look-alike domains. */
    val lookalikeTokens: List<String>,
    val legitDomains: Set<String>,
)

object Brands {
    val all: List<Brand> = listOf(
        Brand("PayPal", listOf("paypal"), listOf("paypal"), setOf("paypal.com", "paypal.me")),
        Brand(
            "Amazon", listOf("amazon"), listOf("amazon"),
            setOf(
                "amazon.com", "amazon.co.uk", "amazon.de", "amazon.fr", "amazon.it", "amazon.es", "amazon.ca",
                "amazon.co.jp", "amazon.in", "amazon.com.au", "amazon.com.br", "amazon.com.mx", "amzn.to", "amzn.com", "a.co",
            ),
        ),
        Brand("Apple", listOf("apple id", "apple", "icloud"), listOf("icloud", "appleid"), setOf("apple.com", "icloud.com")),
        Brand(
            "Microsoft", listOf("microsoft", "office 365", "office365"), listOf("microsoft", "office365"),
            setOf("microsoft.com", "live.com", "outlook.com", "office.com", "microsoftonline.com", "office365.com"),
        ),
        Brand("Google", listOf("google", "gmail"), listOf("google", "gmail"), setOf("google.com", "gmail.com", "google.co.jp", "google.co.uk")),
        Brand("Netflix", listOf("netflix"), listOf("netflix"), setOf("netflix.com")),
        Brand(
            "Meta", listOf("facebook", "instagram", "whatsapp"), listOf("facebook", "instagram", "whatsapp"),
            setOf("facebook.com", "fb.com", "instagram.com", "whatsapp.com", "meta.com"),
        ),
        Brand("DHL", listOf("dhl"), emptyList(), setOf("dhl.com", "dhl.de")),
        Brand("FedEx", listOf("fedex"), listOf("fedex"), setOf("fedex.com")),
        Brand("USPS", listOf("usps"), listOf("usps"), setOf("usps.com", "usps.gov")),
        Brand("Royal Mail", listOf("royal mail"), listOf("royalmail"), setOf("royalmail.com")),
        Brand("Binance", listOf("binance"), listOf("binance"), setOf("binance.com")),
        Brand("Coinbase", listOf("coinbase"), listOf("coinbase"), setOf("coinbase.com")),
        Brand("IRS", listOf("irs"), emptyList(), setOf("irs.gov")),
        Brand("HMRC", listOf("hmrc"), listOf("hmrc"), setOf("gov.uk")),
        Brand("Japan Post", listOf("japan post", "\u65E5\u672C\u90F5\u4FBF"), listOf("japanpost"), setOf("japanpost.jp")),
        Brand("Yamato Transport", listOf("yamato", "\u30E4\u30DE\u30C8\u904B\u8F38", "\u30AF\u30ED\u30CD\u30B3"), listOf("yamato", "kuroneko"), setOf("kuronekoyamato.co.jp", "yamato-hd.co.jp")),
        Brand("Sagawa Express", listOf("sagawa", "\u4F50\u5DDD\u6025\u4FBF"), listOf("sagawa"), setOf("sagawa-exp.co.jp")),
        Brand("Rakuten", listOf("rakuten", "\u697D\u5929"), listOf("rakuten"), setOf("rakuten.co.jp", "rakuten.com")),
        Brand("MUFG", listOf("mufg", "\u4E09\u83F1ufj"), listOf("mufg"), setOf("mufg.jp")),
    )

    fun isLegitFor(brand: Brand, registrableDomain: String): Boolean = registrableDomain in brand.legitDomains
}
