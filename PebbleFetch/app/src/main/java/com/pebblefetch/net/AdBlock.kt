package com.pebblefetch.net

/**
 * The ad, tracker and analytics links the scanner leaves out.
 *
 * A page full of adverts carries dozens of URLs that look like a file and are not: pixels, beacons,
 * popunder scripts, prebid slots. Matching them here is what keeps the found list to the things the
 * page is actually showing.
 */
object AdBlock {
    private val hosts =
        listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
            "google-analytics.com", "googletagmanager.com", "adservice.google.com", "2mdn.net",
            "adnxs.com", "adsrvr.org", "adform.net", "advertising.com", "amazon-adsystem.com",
            "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net",
            "smartadserver.com", "casalemedia.com", "contextweb.com", "indexww.com", "yieldmo.com",
            "taboola.com", "outbrain.com", "mgid.com", "revcontent.com", "adskeeper.com",
            "popads.net", "popcash.net", "propellerads.com", "juicyads.com", "exoclick.com",
            "trafficjunky.com", "clickadu.com", "hilltopads.net", "adsterra.com", "onclickads.net",
            "quantserve.com", "scorecardresearch.com", "hotjar.com", "clarity.ms", "histats.com",
            "statcounter.com", "facebook.net", "connect.facebook.net", "analytics.tiktok.com",
            "adsrvr.org", "bidswitch.net", "sharethrough.com", "teads.tv", "spotxchange.com",
            "springserve.com", "aniview.com", "connatix.com", "primis.tech", "media.net",
        )

    private val pathWords =
        listOf(
            "/ads/", "/ad/", "/adserver", "/advert", "/pagead", "/adsbygoogle", "/prebid",
            "popunder", "pop-under", "banner_ad", "adframe", "adx_", "vast?",
            "/track", "/pixel", "/beacon", "/analytics", "/telemetry",
        )

    fun isAd(url: String): Boolean {
        val lower = url.lowercase()
        val host = lower.substringAfter("://", "").substringBefore('/').substringBefore(':')
        if (hosts.any { host == it || host.endsWith(".$it") }) return true
        return pathWords.any { lower.contains(it) }
    }
}
