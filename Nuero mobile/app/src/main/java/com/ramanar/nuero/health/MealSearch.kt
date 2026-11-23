package com.ramanar.nuero.health

import java.net.URLEncoder

/**
 * Nuero Health looks up healthy meals on the web (owner, 23 Nov): a DuckDuckGo search, no key needed
 * (checked from the laptop, 23 Nov: Tarla Dalal, no-oil no-boil ragi flakes...). Only the food words of
 * the search leave the phone. Plain rules, no Android, so GitHub tests them.
 */
object MealSearch {
    data class Found(val title: String, val snippet: String, val site: String)

    fun url(query: String): String =
        "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode("$query healthy recipe India", "UTF-8")

    private val TITLE = Regex("""class="result__a"[^>]*href="([^"]*)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val SNIPPET = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]+>")
    private val SITE = Regex("""(?:https?%3A%2F%2F|https?://)(?:www\.)?([^/%&"]+)""")

    fun parse(html: String, max: Int = 5): List<Found> {
        val titles = TITLE.findAll(html).toList()
        val snippets = SNIPPET.findAll(html).map { clean(it.groupValues[1]) }.toList()
        return titles.take(max).mapIndexed { i, m ->
            Found(clean(m.groupValues[2]), snippets.getOrElse(i) { "" }.take(220),
                SITE.find(m.groupValues[1])?.groupValues?.get(1) ?: "")
        }.filter { it.title.isNotEmpty() }
    }

    /** What Gemini gets back: a few results to suggest from, in its own words. */
    fun forGemini(found: List<Found>): String {
        if (found.isEmpty()) return "Nothing found online right now. Suggest healthy home food from what you know."
        return "From the web (suggest 2 or 3 of these in order, as home food, in your own words; say the site " +
            "only if asked): " + found.joinToString(" | ") { "${it.title} (${it.site}): ${it.snippet}" }
    }

    private fun clean(text: String) = TAG.replace(text, "")
        .replace("&amp;", "&").replace("&#x27;", "'").replace("&#39;", "'").replace("&quot;", "\"")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()
}
