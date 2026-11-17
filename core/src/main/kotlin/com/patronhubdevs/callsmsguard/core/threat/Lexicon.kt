package com.patronhubdevs.callsmsguard.core.threat

internal data class KeywordCategory(
    val category: ThreatCategory,
    val baseWeight: Int,
    val title: String,
    val explanation: String,
    val phrases: List<String>,
)

/**
 * Built-in phrase lists (English plus a few Japanese terms). They are plain, auditable data: every
 * match is reported to the user with the phrase that triggered it. Users add their own rules on
 * top; nothing here is learned or fetched.
 */
internal object Lexicon {
    val categories: List<KeywordCategory> = listOf(
        KeywordCategory(
            ThreatCategory.URGENCY, 10, "Pressure to act quickly",
            "Scam messages often rush the reader so they act before thinking.",
            listOf(
                "urgent", "urgently", "immediately", "act now", "final notice", "final warning", "last warning",
                "within 24 hours", "within 48 hours", "expires today", "right away", "failure to comply",
                "\u81F3\u6025", "\u672C\u65E5\u4E2D", "\u76F4\u3061\u306B",
            ),
        ),
        KeywordCategory(
            ThreatCategory.ACCOUNT_THREAT, 25, "Account problem or security alert wording",
            "The message claims an account, card or login has a problem to make you click or reply.",
            listOf(
                "account has been suspended", "account is suspended", "account suspended", "account has been locked",
                "account locked", "account will be closed", "account will be suspended", "account has been limited",
                "unusual activity", "suspicious activity", "unauthorized login", "unauthorised login", "security alert",
                "verify your account", "verify your identity", "confirm your identity", "confirm your account",
                "update your account", "update your payment", "payment failed", "billing information",
                "card has been blocked", "card is blocked", "login attempt",
                "\u30A2\u30AB\u30A6\u30F3\u30C8\u505C\u6B62", "\u672C\u4EBA\u78BA\u8A8D", "\u672A\u6255\u3044",
            ),
        ),
        KeywordCategory(
            ThreatCategory.FINANCIAL_LURE, 25, "Prize, refund or easy-money wording",
            "Unexpected prizes, refunds, loans or guaranteed returns are a common lure.",
            listOf(
                "you have won", "you've won", "you are a winner", "you have been selected", "lottery", "prize",
                "claim your", "cash reward", "free gift", "tax refund", "refund is pending", "loan approved",
                "pre-approved", "inheritance", "guaranteed returns", "guaranteed profit", "double your money",
                "investment opportunity", "\u5F53\u9078",
            ),
        ),
        KeywordCategory(
            ThreatCategory.DELIVERY_FEE, 20, "Delivery problem or fee wording",
            "Fake parcel notices ask for a small fee or address confirmation through a link.",
            listOf(
                "redelivery fee", "customs fee", "delivery fee", "delivery failed", "failed delivery",
                "could not be delivered", "unable to deliver", "missed delivery", "reschedule your delivery",
                "package is held", "parcel is held", "address is incomplete", "address incomplete", "confirm your address",
                "\u518D\u914D\u9054", "\u304A\u5C4A\u3051\u306B\u3042\u304C\u308A\u307E\u3057\u305F\u304C", "\u4E0D\u5728\u306E\u305F\u3081",
            ),
        ),
        KeywordCategory(
            ThreatCategory.PAYMENT_METHOD, 25, "Unusual payment method requested",
            "Gift cards, crypto and wire transfers are hard to reverse and are favoured by scammers.",
            listOf("gift card", "gift cards", "itunes card", "google play card", "bitcoin", "usdt", "wire transfer", "western union", "moneygram"),
        ),
    )

    /** "send/share/enter ... password/PIN/OTP/..." (negated forms such as "do not share" are ignored). */
    val credentialRequest = Regex(
        """\b(send|reply with|provide|give|tell|share|enter|confirm|submit)\b[^.!?]{0,30}?\b(password|passcode|pin|otp|one[- ]time (?:code|password|passcode)|verification code|security code|card number|cvv|cvc)\b""",
    )
    val negators = listOf("do not", "don't", "dont", "never", "not ", "no one", "nobody", "without")

    val authority = Regex(
        """\b(irs|hmrc|tax (?:office|authority|agency)|police|court|customs|immigration|social security|law enforcement)\b.{0,80}?\b(fine|penalty|arrest|warrant|unpaid|owe|owed|legal action|pay|payment)\b""",
    )

    val relationshipScam = Regex(
        """\b(hi|hello|hey)\s+(mum|mom|dad|mother|father|grandma|grandpa)\b.{0,80}?\b(new (?:phone|number)|lost my phone|phone (?:broke|is broken|fell|died))""",
    )
}
