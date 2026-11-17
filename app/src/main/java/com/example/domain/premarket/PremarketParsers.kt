package com.example.domain.premarket

import com.example.domain.model.KlineBar
import org.json.JSONObject
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class IndustryCatalogPage(
    val totalCount: Int,
    val items: List<IndustryCatalogItem>,
)

object PremarketParsers {

    private val shanghaiTz: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "fbclid", "gclid"
    )

    private val NVIDIA_EXEC_KEYWORDS = listOf(
        "ceo", "chief executive", "cfo", "chief financial", "coo", "chief operating",
        "cto", "president", "executive", "appoint", "appoints", "appointed",
        "steps down", "step down", "resign", "resigns", "retire", "retires",
        "board of directors", "leadership transition", "首席执行官", "高管", "任命", "辞任"
    )

    private val EIA_CRUDE_SUPPLY_KEYWORDS = listOf(
        "crude", "brent", "wti", "strait of hormuz", "hormuz", "opec",
        "tanker", "oil supply", "petroleum supply", "oil production", "oil export",
        "原油", "霍尔木兹"
    )

    private val EIA_FUEL_COST_KEYWORDS = listOf(
        "jet fuel", "diesel", "gasoline", "distillate", "refining", "refinery",
        "fuel cost", "motor fuel", "heating oil", "燃油", "航油", "柴油", "汽油", "炼油"
    )

    fun parseEastmoneyIndustryCatalogPage(jsonText: String): IndustryCatalogPage {
        val root = JSONObject(jsonText)
        val data = root.optJSONObject("data") ?: return IndustryCatalogPage(0, emptyList())
        val total = data.optInt("total", 0)
        val diff = data.optJSONArray("diff") ?: return IndustryCatalogPage(total, emptyList())
        val items = ArrayList<IndustryCatalogItem>(diff.length())
        for (i in 0 until diff.length()) {
            val obj = diff.optJSONObject(i) ?: continue
            val bkCode = obj.optString("f12").trim()
            val name = obj.optString("f14").trim()
            if (bkCode.isBlank() || name.isBlank()) continue
            items.add(IndustryCatalogItem(bkCode = bkCode, name = name))
        }
        return IndustryCatalogPage(totalCount = total, items = items)
    }

    fun parseEastmoneyKlineBars(jsonText: String): List<KlineBar> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONObject("data")?.optJSONArray("klines") ?: return emptyList()
        val list = ArrayList<KlineBar>(arr.length())
        for (i in 0 until arr.length()) {
            val parts = arr.optString(i).split(",")
            if (parts.size < 5) continue
            val date = parts[0].trim()
            val open = parts[1].toDoubleOrNull() ?: continue
            val close = parts[2].toDoubleOrNull() ?: continue
            val high = parts[3].toDoubleOrNull() ?: continue
            val low = parts[4].toDoubleOrNull() ?: continue
            val volume = parts.getOrNull(5)?.toDoubleOrNull() ?: 0.0
            val turnover = parts.getOrNull(6)?.toDoubleOrNull() ?: 0.0
            val changePct = parts.getOrNull(8)?.toDoubleOrNull() ?: 0.0
            list.add(
                KlineBar(
                    date = date,
                    open = open,
                    close = close,
                    high = high,
                    low = low,
                    volume = volume,
                    turnover = turnover,
                    changePct = changePct
                )
            )
        }
        return list
    }

    fun parseTreasuryYieldXml(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): List<TreasuryYieldPoint> {
        val doc = parseSecureXmlDocument(xmlText, factoryProvider)
        val entries = doc.getElementsByTagNameNS("*", "entry").let { nsList ->
            if (nsList.length > 0) nsList else doc.getElementsByTagName("entry")
        }
        val points = mutableListOf<TreasuryYieldPoint>()
        for (i in 0 until entries.length) {
            val entry = entries.item(i) as? Element ?: continue
            val dateRaw = findFirstDescendantText(entry, "NEW_DATE")?.trim().orEmpty()
            val dateIso = dateRaw.take(10)
            if (!PremarketCutoffAndAlignment.isValidIsoDate(dateIso)) continue

            val yieldElem = findFirstDescendantElement(entry, "BC_10YEAR") ?: continue
            val isNullAttr = yieldElem.getAttribute("m:null").equals("true", ignoreCase = true) ||
                yieldElem.getAttributeNS("*", "null").equals("true", ignoreCase = true)
            if (isNullAttr) continue

            val yieldVal = yieldElem.textContent?.trim()?.toDoubleOrNull() ?: continue
            if (!yieldVal.isFinite() || yieldVal <= 0.0) continue

            points.add(TreasuryYieldPoint(date = dateIso, yieldPct = yieldVal))
        }
        return points.sortedBy { it.date }
    }

    fun parseNvidiaNewsroomRss(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): List<ParsedBriefingEvent> {
        val items = parseRssOrAtomItems(xmlText, factoryProvider)
        val results = mutableListOf<ParsedBriefingEvent>()
        for (item in items) {
            val haystack = "${item.title} ${item.description}".lowercase(Locale.US)
            val matchesExec = NVIDIA_EXEC_KEYWORDS.any { kw ->
                if (kw.all { it.isLetter() && it.code < 128 }) {
                    Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(haystack)
                } else {
                    haystack.contains(kw)
                }
            }
            if (!matchesExec) continue
            val canonicalUrl = canonicalizeUrl(item.link)
            if (canonicalUrl.isBlank() || item.title.isBlank() || item.publishedMillis <= 0L) continue
            val dedupeKey = buildEventDedupeKey(BriefingEventSource.NVIDIA_RSS, item.guid, canonicalUrl)
            results.add(
                ParsedBriefingEvent(
                    dedupeKey = dedupeKey,
                    source = BriefingEventSource.NVIDIA_RSS,
                    title = item.title,
                    publishedDate = item.publishedDate,
                    publishedAtMillis = item.publishedMillis,
                    publishedDisplay = item.publishedDisplay,
                    docTypeLabel = null,
                    canonicalUrl = canonicalUrl,
                    themes = setOf(MacroTheme.CHIP_COMPUTE),
                    isManual = false
                )
            )
        }
        return results
    }

    fun parseFederalRegisterBisJson(jsonText: String): List<ParsedBriefingEvent> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("results") ?: return emptyList()
        val list = mutableListOf<ParsedBriefingEvent>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            val pubDate = obj.optString("publication_date").trim()
            val htmlUrl = obj.optString("html_url").trim()
            val docNum = obj.optString("document_number").trim().ifBlank { null }
            val docType = obj.optString("type").trim().ifBlank { "Document" }
            if (title.isBlank() || !PremarketCutoffAndAlignment.isValidIsoDate(pubDate) || htmlUrl.isBlank()) {
                continue
            }
            val canonicalUrl = canonicalizeUrl(htmlUrl)
            if (canonicalUrl.isBlank()) continue
            val millis = parseIsoDayMiddayBeijing(pubDate) ?: continue
            val dedupeKey = buildEventDedupeKey(BriefingEventSource.FEDERAL_REGISTER_BIS, docNum, canonicalUrl)
            list.add(
                ParsedBriefingEvent(
                    dedupeKey = dedupeKey,
                    source = BriefingEventSource.FEDERAL_REGISTER_BIS,
                    title = title,
                    publishedDate = pubDate,
                    publishedAtMillis = millis,
                    publishedDisplay = pubDate,
                    docTypeLabel = "published · $docType · $pubDate",
                    canonicalUrl = canonicalUrl,
                    themes = setOf(MacroTheme.CHIP_COMPUTE),
                    isManual = false
                )
            )
        }
        return list
    }

    fun parseFedMonetaryRss(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): List<ParsedBriefingEvent> {
        val items = parseRssOrAtomItems(xmlText, factoryProvider)
        val results = mutableListOf<ParsedBriefingEvent>()
        for (item in items) {
            val haystack = "${item.title} ${item.description}".lowercase(Locale.US)
            val isFomcStatement = haystack.contains("fomc") &&
                (haystack.contains("statement") || haystack.contains("issues"))
            if (!isFomcStatement) continue
            val canonicalUrl = canonicalizeUrl(item.link)
            if (canonicalUrl.isBlank() || item.title.isBlank() || item.publishedMillis <= 0L) continue
            val dedupeKey = buildEventDedupeKey(BriefingEventSource.FED_FOMC_RSS, item.guid, canonicalUrl)
            results.add(
                ParsedBriefingEvent(
                    dedupeKey = dedupeKey,
                    source = BriefingEventSource.FED_FOMC_RSS,
                    title = item.title,
                    publishedDate = item.publishedDate,
                    publishedAtMillis = item.publishedMillis,
                    publishedDisplay = item.publishedDisplay,
                    docTypeLabel = "FOMC 声明（以原文为准）",
                    canonicalUrl = canonicalUrl,
                    themes = setOf(MacroTheme.US_RATES),
                    isManual = false
                )
            )
        }
        return results
    }

    fun parseEiaTodayInEnergyRss(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): List<ParsedBriefingEvent> {
        val items = parseRssOrAtomItems(xmlText, factoryProvider)
        val results = mutableListOf<ParsedBriefingEvent>()
        for (item in items) {
            val haystack = "${item.title} ${item.description}".lowercase(Locale.US)
            val themes = mutableSetOf<MacroTheme>()
            if (EIA_CRUDE_SUPPLY_KEYWORDS.any { haystack.contains(it) }) {
                themes.add(MacroTheme.CRUDE_SUPPLY)
            }
            if (EIA_FUEL_COST_KEYWORDS.any { haystack.contains(it) }) {
                themes.add(MacroTheme.FUEL_COST)
            }
            if (themes.isEmpty()) continue
            val canonicalUrl = canonicalizeUrl(item.link)
            if (canonicalUrl.isBlank() || item.title.isBlank() || item.publishedMillis <= 0L) continue
            val dedupeKey = buildEventDedupeKey(BriefingEventSource.EIA_RSS, item.guid, canonicalUrl)
            results.add(
                ParsedBriefingEvent(
                    dedupeKey = dedupeKey,
                    source = BriefingEventSource.EIA_RSS,
                    title = item.title,
                    publishedDate = item.publishedDate,
                    publishedAtMillis = item.publishedMillis,
                    publishedDisplay = item.publishedDisplay,
                    docTypeLabel = "能源研究资讯（非突发快讯，可能滞后）",
                    canonicalUrl = canonicalUrl,
                    themes = themes,
                    isManual = false
                )
            )
        }
        return results
    }

    fun canonicalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return runCatching {
            val uri = URI(trimmed)
            val scheme = (uri.scheme ?: "").lowercase(Locale.US)
            if (scheme != "http" && scheme != "https") return ""
            val host = (uri.host ?: "").lowercase(Locale.US)
            if (host.isBlank()) return ""
            val portPart = if (uri.port != -1 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
            val rawPath = uri.rawPath.orEmpty()
            val cleanPath = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
            val filteredQuery = uri.rawQuery?.split("&")
                ?.mapNotNull { param ->
                    if (param.isBlank()) return@mapNotNull null
                    val key = param.substringBefore("=").lowercase(Locale.US)
                    if (key in TRACKING_PARAMS) null else param
                }
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString("&")
            buildString {
                append(scheme).append("://").append(host).append(portPart).append(cleanPath)
                if (!filteredQuery.isNullOrBlank()) {
                    append("?").append(filteredQuery)
                }
            }
        }.getOrDefault("")
    }

    fun buildEventDedupeKey(
        source: BriefingEventSource,
        externalId: String?,
        canonicalUrl: String,
    ): String {
        val cleanId = externalId?.trim()?.takeIf { it.isNotBlank() }
        val base = cleanId ?: canonicalUrl.ifBlank { "empty" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${source.key}|$base".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return "${source.key}_$digest"
    }

    private data class RawFeedItem(
        val guid: String?,
        val title: String,
        val link: String,
        val description: String,
        val publishedMillis: Long,
        val publishedDate: String,
        val publishedDisplay: String,
    )

    private fun parseRssOrAtomItems(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): List<RawFeedItem> {
        val doc = parseSecureXmlDocument(xmlText, factoryProvider)
        val rssItems = doc.getElementsByTagName("item")
        val list = mutableListOf<RawFeedItem>()
        if (rssItems.length > 0) {
            for (i in 0 until rssItems.length) {
                val elem = rssItems.item(i) as? Element ?: continue
                val title = findDirectOrFirstText(elem, "title").trim()
                val link = findDirectOrFirstText(elem, "link").trim()
                val guid = findDirectOrFirstText(elem, "guid").trim().ifBlank { null }
                val desc = findDirectOrFirstText(elem, "description").replace(Regex("<[^>]*>"), " ").trim()
                val pubRaw = findDirectOrFirstText(elem, "pubDate")
                    .ifBlank { findDirectOrFirstText(elem, "dc:date") }
                    .trim()
                val (millis, isoDate, display) = parseFeedTimestamp(pubRaw)
                list.add(RawFeedItem(guid, title, link, desc, millis, isoDate, display))
            }
            return list
        }

        // Atom fallback
        val atomEntries = doc.getElementsByTagName("entry")
        for (i in 0 until atomEntries.length) {
            val elem = atomEntries.item(i) as? Element ?: continue
            val title = findDirectOrFirstText(elem, "title").trim()
            val guid = findDirectOrFirstText(elem, "id").trim().ifBlank { null }
            var link = ""
            val linkNodes = elem.getElementsByTagName("link")
            for (j in 0 until linkNodes.length) {
                val le = linkNodes.item(j) as? Element ?: continue
                val href = le.getAttribute("href").trim()
                if (href.isNotBlank()) {
                    link = href
                    break
                }
            }
            if (link.isBlank()) link = findDirectOrFirstText(elem, "link").trim()
            val desc = findDirectOrFirstText(elem, "summary")
                .ifBlank { findDirectOrFirstText(elem, "content") }
                .replace(Regex("<[^>]*>"), " ")
                .trim()
            val pubRaw = findDirectOrFirstText(elem, "published")
                .ifBlank { findDirectOrFirstText(elem, "updated") }
                .trim()
            val (millis, isoDate, display) = parseFeedTimestamp(pubRaw)
            list.add(RawFeedItem(guid, title, link, desc, millis, isoDate, display))
        }
        return list
    }

    private fun parseSecureXmlDocument(
        xmlText: String,
        factoryProvider: () -> DocumentBuilderFactory = { DocumentBuilderFactory.newInstance() },
    ): Document {
        val trimmed = xmlText.trim()
        if (trimmed.isBlank()) {
            throw IllegalArgumentException("XML 响应为空")
        }
        val lower = trimmed.lowercase(Locale.US)
        if (lower.contains("<!doctype") || lower.contains("<!entity")) {
            throw SecurityException("拒绝包含 DOCTYPE 或外部实体的 XML")
        }

        val factory = factoryProvider().apply {
            isNamespaceAware = true
            runCatching { isXIncludeAware = false }
            runCatching { isExpandEntityReferences = false }
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val builder = factory.newDocumentBuilder()
        return builder.parse(InputSource(StringReader(trimmed)))
    }

    private fun findFirstDescendantElement(parent: Element, localName: String): Element? {
        val nsMatches = parent.getElementsByTagNameNS("*", localName)
        if (nsMatches.length > 0) {
            return nsMatches.item(0) as? Element
        }
        val plainMatches = parent.getElementsByTagName(localName)
        if (plainMatches.length > 0) {
            return plainMatches.item(0) as? Element
        }
        return null
    }

    private fun findFirstDescendantText(parent: Element, localName: String): String? =
        findFirstDescendantElement(parent, localName)?.textContent

    private fun findDirectOrFirstText(parent: Element, tagName: String): String {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                if (el.localName == tagName || el.tagName == tagName) {
                    return el.textContent.orEmpty()
                }
            }
        }
        val list = parent.getElementsByTagName(tagName)
        return if (list.length > 0) list.item(0).textContent.orEmpty() else ""
    }

    private fun parseFeedTimestamp(raw: String): Triple<Long, String, String> {
        if (raw.isBlank()) return Triple(0L, "", "")
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    if (!pattern.contains("Z") && !pattern.contains("z") && !pattern.contains("X")) {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                }.parse(raw)
            }.getOrNull()
            if (parsed != null) {
                val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = shanghaiTz }.format(parsed)
                val disp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = shanghaiTz }.format(parsed)
                return Triple(parsed.time, iso, "$disp (北京时间)")
            }
        }
        val isoPrefix = raw.take(10)
        if (PremarketCutoffAndAlignment.isValidIsoDate(isoPrefix)) {
            val ms = parseIsoDayMiddayBeijing(isoPrefix) ?: 0L
            return Triple(ms, isoPrefix, isoPrefix)
        }
        return Triple(0L, "", raw)
    }

    fun parseIsoDayMiddayBeijing(isoDate: String): Long? {
        if (!PremarketCutoffAndAlignment.isValidIsoDate(isoDate)) return null
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply {
                isLenient = false
                timeZone = shanghaiTz
            }.parse("$isoDate 12:00")?.time
        }.getOrNull()
    }
}
