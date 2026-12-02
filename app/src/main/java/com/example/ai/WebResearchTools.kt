package com.example.ai

import com.example.model.ProxyProfile
import com.example.model.WebSourceSnippet
import com.example.network.NetworkDiagnosticsEngine
import com.example.network.ProxyClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

data class WebResearchBundle(
    val sources: List<WebSourceSnippet>,
    val contextBlock: String
)

object WebResearchTools {

    private const val USER_AGENT = "NetPulse/1.0 (Android Network Diagnostics)"
    private val urlRegex = Regex("""https?://[^\s<>"')]+""", RegexOption.IGNORE_CASE)
    private val domainRegex = Regex("""\b([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,12}\b""")

    private val stopWords = setOf(
        "explain", "what", "whats", "is", "are", "was", "were", "how", "does", "do", "did",
        "work", "works", "working", "tell", "me", "about", "define", "definition", "overview",
        "describe", "summary", "summarize", "search", "find", "lookup", "check", "latest",
        "please", "can", "you", "could", "would", "should", "why", "when", "where", "who",
        "which", "the", "a", "an", "of", "for", "in", "on", "at", "by", "to", "and", "or",
        "with", "from", "via", "into", "give", "show", "help", "understand"
    )

    internal fun extractSearchTerms(query: String): String {
        val cleaned = query
            .replace(Regex("""[?!,;:'"()\[\]{}]"""), " ")
            .trim()
        val tokens = cleaned.split(Regex("""\s+""")).filter { it.isNotBlank() }
        val filtered = tokens.filterNot { token ->
            token.lowercase().trimEnd('.') in stopWords
        }
        return (if (filtered.isNotEmpty()) filtered else tokens)
            .joinToString(" ")
            .take(120)
            .ifBlank { query.trim().take(120) }
    }

    suspend fun gatherInternetContext(
        query: String,
        activeProxy: ProxyProfile?
    ): WebResearchBundle = withContext(Dispatchers.IO) {
        val client = ProxyClientFactory.buildOkHttpClient(activeProxy, timeoutSeconds = 10L)
        val collected = mutableListOf<WebSourceSnippet>()

        val explicitUrls = urlRegex.findAll(query).map { it.value }.distinct().take(2).toList()
        val mentionedDomain = domainRegex.find(query)?.value
        val wantsNetworkCheck = listOf("dns", "ip", "osint", "whois", "rdap", "ssl", "tls", "port", "header", "ping")
            .any { query.contains(it, ignoreCase = true) }

        coroutineScope {
            val urlTask = async {
                explicitUrls.mapNotNull { url -> fetchWebPageSnippet(client, url) }
            }

            val netTask = async {
                if (wantsNetworkCheck && !mentionedDomain.isNullOrBlank()) {
                    runCatching {
                        val osint = NetworkDiagnosticsEngine.runInfrastructureOsint(mentionedDomain, activeProxy)
                        val summary = buildString {
                            append("IPs: ${osint.resolvedIps.joinToString(", ").ifEmpty { "—" }}")
                            osint.geoAsn?.let { append(" | ${it.asn} ${it.org} (${it.city}, ${it.country})") }
                            osint.rdap?.let { append(" | Registrar: ${it.registrarOrRir}, Expires: ${it.expiresAt ?: "—"}") }
                            osint.securityPosture?.let {
                                append(" | SPF=${it.spfRecord != null}, DMARC=${it.dmarcRecord != null}, security.txt=${it.hasSecurityTxt}")
                            }
                            if (osint.discoveredHostnames.isNotEmpty()) {
                                append(" | CT Subdomains: ${osint.discoveredHostnames.take(5).joinToString(", ")}")
                            }
                        }
                        WebSourceSnippet(
                            title = "NetPulse Live Telemetry: $mentionedDomain",
                            url = "https://$mentionedDomain",
                            snippet = summary,
                            kind = "NET_DIAG"
                        )
                    }.getOrNull()
                } else {
                    null
                }
            }

            val searchTask = async {
                if (explicitUrls.isEmpty()) {
                    runWebSearch(client, query)
                } else {
                    emptyList()
                }
            }

            collected.addAll(urlTask.await())
            netTask.await()?.let { collected.add(it) }
            collected.addAll(searchTask.await())
        }

        val unique = collected.distinctBy { "${it.url}:${it.title}" }.take(6)
        val contextBlock = if (unique.isEmpty()) {
            ""
        } else {
            buildString {
                append("Live Internet Context (fetched via ${activeProxy?.displayAddress() ?: "Direct"}):\n")
                unique.forEachIndexed { idx, src ->
                    append("[${idx + 1}] ${src.title} (${src.url})\n")
                    append(src.snippet.take(700)).append("\n\n")
                }
            }.take(4500)
        }

        WebResearchBundle(sources = unique, contextBlock = contextBlock)
    }

    private fun fetchWebPageSnippet(client: OkHttpClient, url: String): WebSourceSnippet? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use WebSourceSnippet(
                        title = "HTTP ${resp.code} ($url)",
                        url = url,
                        snippet = "Server responded with HTTP ${resp.code} ${resp.message}.",
                        kind = "WEB_PAGE"
                    )
                }
                val raw = resp.peekBody(96_000L).string()
                val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(raw)?.groupValues?.getOrNull(1)?.replace(Regex("\\s+"), " ")?.trim()
                    ?.takeIf { it.isNotBlank() } ?: url
                val cleaned = stripHtmlToText(raw).take(1400)
                WebSourceSnippet(
                    title = title,
                    url = resp.request.url.toString(),
                    snippet = cleaned.ifBlank { "(Empty text body)" },
                    kind = "WEB_PAGE"
                )
            }
        }.getOrNull()
    }

    private fun runWebSearch(client: OkHttpClient, rawQuery: String): List<WebSourceSnippet> {
        val results = mutableListOf<WebSourceSnippet>()
        val searchTerms = extractSearchTerms(rawQuery)
        val encodedTerms = URLEncoder.encode(searchTerms, "UTF-8")

        // 1. DuckDuckGo Instant Answer API (Abstract + RelatedTopics)
        runCatching {
            val req = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encodedTerms&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val abstractText = json.optString("AbstractText")
                    val abstractUrl = json.optString("AbstractURL")
                    val heading = json.optString("Heading").ifBlank { searchTerms }
                    if (abstractText.isNotBlank() && abstractUrl.isNotBlank()) {
                        results.add(
                            WebSourceSnippet(
                                title = heading,
                                url = abstractUrl,
                                snippet = abstractText.take(800),
                                kind = "SEARCH"
                            )
                        )
                    } else {
                        val related = json.optJSONArray("RelatedTopics")
                        if (related != null) {
                            for (i in 0 until related.length().coerceAtMost(3)) {
                                val topic = related.optJSONObject(i) ?: continue
                                val text = topic.optString("Text")
                                val firstUrl = topic.optString("FirstURL")
                                if (text.isNotBlank() && firstUrl.startsWith("http")) {
                                    results.add(
                                        WebSourceSnippet(
                                            title = text.substringBefore(" - ").take(64),
                                            url = firstUrl,
                                            snippet = text.take(500),
                                            kind = "SEARCH"
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Wikipedia REST Page Summary for direct topic match
        runCatching {
            val titleSlug = URLEncoder.encode(searchTerms.replace(" ", "_"), "UTF-8")
                .replace("+", "%20")
            val req = Request.Builder()
                .url("https://en.wikipedia.org/api/rest_v1/page/summary/$titleSlug")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val extract = json.optString("extract")
                    val title = json.optString("title")
                    val pageUrl = json.optJSONObject("content_urls")
                        ?.optJSONObject("desktop")
                        ?.optString("page")
                    if (extract.isNotBlank() && title.isNotBlank()) {
                        results.add(
                            WebSourceSnippet(
                                title = "Wikipedia: $title",
                                url = pageUrl?.takeIf { it.isNotBlank() }
                                    ?: "https://en.wikipedia.org/wiki/$titleSlug",
                                snippet = extract.take(800),
                                kind = "SEARCH"
                            )
                        )
                    }
                }
            }
        }

        // 3. Wikipedia MediaWiki Search API (+ clean REST summary for top hit)
        if (results.size < 3) {
            runCatching {
                val req = Request.Builder()
                    .url("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedTerms&srlimit=3&format=json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val arr = json.optJSONObject("query")?.optJSONArray("search")
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val item = arr.optJSONObject(i) ?: continue
                                val title = item.optString("title")
                                val rawSnippet = stripHtmlToText(item.optString("snippet"))
                                if (title.isNotBlank() && rawSnippet.isNotBlank()) {
                                    val slug = URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
                                        .replace("+", "%20")
                                    val enrichedExtract = if (i == 0 && results.none { it.title == "Wikipedia: $title" }) {
                                        fetchWikipediaExtract(client, slug) ?: rawSnippet
                                    } else {
                                        rawSnippet
                                    }
                                    results.add(
                                        WebSourceSnippet(
                                            title = "Wikipedia: $title",
                                            url = "https://en.wikipedia.org/wiki/$slug",
                                            snippet = enrichedExtract,
                                            kind = "SEARCH"
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. DuckDuckGo Lite fallback for general web queries
        if (results.size < 2) {
            runCatching {
                val req = Request.Builder()
                    .url("https://lite.duckduckgo.com/lite/?q=$encodedTerms")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        val linkRegex = Regex(
                            """<a[^>]*class=['"]result-link['"][^>]*href=['"]([^'"]+)['"][^>]*>(.*?)</a>""",
                            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                        )
                        val snipRegex = Regex(
                            """<td[^>]*class=['"]result-snippet['"][^>]*>(.*?)</td>""",
                            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                        )
                        val links = linkRegex.findAll(html).take(3).toList()
                        val snips = snipRegex.findAll(html).take(3).toList()
                        links.forEachIndexed { idx, m ->
                            val resolvedUrl = resolveDuckDuckGoHref(m.groupValues[1])
                            val title = stripHtmlToText(m.groupValues[2])
                            val snippet = snips.getOrNull(idx)?.groupValues?.getOrNull(1)
                                ?.let { stripHtmlToText(it) }.orEmpty()
                            if (title.isNotBlank() && resolvedUrl.startsWith("http")) {
                                results.add(
                                    WebSourceSnippet(
                                        title = title,
                                        url = resolvedUrl,
                                        snippet = snippet.ifBlank { title },
                                        kind = "SEARCH"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        return results
    }

    private fun fetchWikipediaExtract(client: OkHttpClient, titleSlug: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://en.wikipedia.org/api/rest_v1/page/summary/$titleSlug")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    JSONObject(resp.body?.string().orEmpty())
                        .optString("extract")
                        .takeIf { it.isNotBlank() }
                        ?.take(900)
                } else null
            }
        }.getOrNull()
    }

    private fun resolveDuckDuckGoHref(href: String): String {
        val normalized = if (href.startsWith("//")) "https:$href" else href
        val uddgMatch = Regex("""[?&]uddg=([^&]+)""").find(normalized)
        return if (uddgMatch != null) {
            runCatching { URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }.getOrDefault(normalized)
        } else {
            normalized
        }
    }

    private fun stripHtmlToText(html: String): String {
        return html
            .replace(Regex("(?is)<script.*?>.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?>.*?</style>"), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
