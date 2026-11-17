package com.patronhubdevs.callsmsguard.core

import com.patronhubdevs.callsmsguard.core.threat.UrlAnalyzer
import com.patronhubdevs.callsmsguard.core.threat.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlTest {
    private fun ids(url: String) = UrlAnalyzer.analyze(UrlAnalyzer.parse(url)!!).map { it.id.removePrefix("url.") }.toSet()

    @Test fun extractsExplicitAndBareLinksButNotEmails() {
        val urls = UrlExtractor.extract("Visit www.example.com/login, or http://1.2.3.4/x. Mail me@example.com or bit.ly/abc123 e.g. now")
        assertTrue(urls.toString(), "www.example.com/login" in urls)
        assertTrue(urls.toString(), "http://1.2.3.4/x" in urls)
        assertTrue(urls.toString(), "bit.ly/abc123" in urls)
        assertFalse(urls.toString(), urls.any { it.contains("me@") || it == "example.com" })
        assertEquals(3, urls.size)
    }

    @Test fun trailingPunctuationIsTrimmed() {
        assertEquals(listOf("https://example.com/a"), UrlExtractor.extract("(see https://example.com/a)."))
        assertEquals(listOf("https://example.com/a"), UrlExtractor.extract("https://example.com/a\u3002"))
    }

    @Test fun plainTextAndVersionNumbersAreNotLinks() {
        assertTrue(UrlExtractor.extract("See you at 5.30 tomorrow, version 2.1 e.g. fine").isEmpty())
    }

    @Test fun normalisationLowercasesDropsDefaultPortAndFragment() {
        assertEquals("http://example.com/a", UrlAnalyzer.normalize("HTTP://Example.COM:80/a#frag"))
        assertEquals("https://example.com:8443/", UrlAnalyzer.normalize("https://EXAMPLE.com:8443"))
        assertEquals("http://example.com/x?y=1", UrlAnalyzer.normalize("example.com/x?y=1"))
        assertNull(UrlAnalyzer.normalize(""))
    }

    @Test fun internationalDomainsAreConvertedToPunycode() {
        val p = UrlAnalyzer.parse("https://m\u00FCnchen.de/")!!
        assertEquals("xn--mnchen-3ya.de", p.host)
        assertEquals("m\u00FCnchen.de", p.unicodeHost)
        assertFalse("homograph" in ids("https://m\u00FCnchen.de/"))
        assertTrue("punycode" in ids("https://m\u00FCnchen.de/"))
    }

    @Test fun registrableDomainUnderMultiPartSuffix() {
        assertEquals("bbc.co.uk", UrlAnalyzer.parse("https://www.bbc.co.uk/news")!!.registrableDomain)
        assertEquals("example.com", UrlAnalyzer.parse("https://a.b.example.com")!!.registrableDomain)
        assertEquals("gov.uk", UrlAnalyzer.parse("https://www.gov.uk/x")!!.registrableDomain)
    }

    @Test fun ipHostsAreDetectedInSeveralForms() {
        assertTrue("ip_host" in ids("http://192.168.0.1/login"))
        assertTrue("ip_host" in ids("http://3232235777/"))
        assertTrue("ip_host" in ids("http://0x7f.0.0.1/"))
        assertTrue("ip_host" in ids("http://[2001:db8::1]/"))
    }

    @Test fun credentialsInUrlDisguiseTheDestination() {
        val p = UrlAnalyzer.parse("http://paypal.com@evil.top/x")!!
        assertEquals("evil.top", p.host)
        val found = ids("http://paypal.com@evil.top/x")
        assertTrue(found.toString(), "userinfo_domain" in found)
        assertTrue("tld" in found)
        assertTrue("no_tls" in found)
    }

    @Test fun mixedScriptHomographIsFlagged() {
        val found = ids("https://\u0440\u0430\u0443\u0440\u0430l.com/")
        assertTrue(found.toString(), "homograph" in found)
        assertTrue("punycode" in found)
    }

    @Test fun lookalikeBrandDomainsAreFlaggedButRealOnesAreNot() {
        assertTrue("brand_lookalike" in ids("https://paypa1-secure.com/login"))
        assertTrue("brand_lookalike" in ids("https://paypal.com.evil.xyz/"))
        assertTrue("brand_lookalike" in ids("https://amazon-parcel.top/"))
        val real = ids("https://www.paypal.com/signin")
        assertFalse(real.toString(), "brand_lookalike" in real)
        assertFalse(real.toString(), "auth_words" in real)
        assertFalse("brand_lookalike" in ids("https://www.amazon.co.jp/gp/css"))
    }

    @Test fun shortenersSubdomainsAndHyphens() {
        assertTrue("shortener" in ids("https://bit.ly/3x"))
        assertTrue("subdomains" in ids("http://a.b.c.d.example.com"))
        assertTrue("hyphens" in ids("https://my-secure-login-update.com"))
        assertTrue("no_tls" in ids("http://example.com"))
        assertFalse("no_tls" in ids("https://example.com"))
    }

    @Test fun everyFindingIsExplained() {
        val findings = UrlAnalyzer.analyze(UrlAnalyzer.parse("http://paypa1-secure.top/login")!!)
        assertTrue(findings.isNotEmpty())
        for (f in findings) {
            assertTrue(f.title.isNotBlank())
            assertTrue(f.explanation.length > 20)
            assertNotNull(f.evidence)
            assertTrue(f.weight > 0)
        }
    }

    @Test fun malformedInputDoesNotThrow() {
        for (s in listOf("http://", "https://[::1", "://", "http://@", "http://.", "a", "http://exa mple.com")) {
            UrlAnalyzer.parse(s)?.let { UrlAnalyzer.analyze(it) }
        }
    }
}
