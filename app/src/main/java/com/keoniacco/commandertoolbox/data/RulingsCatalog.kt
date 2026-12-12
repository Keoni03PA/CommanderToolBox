package com.keoniacco.commandertoolbox.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.Locale

data class OfflineCardRuling(
    val source: String,
    val publishedAt: String,
    val comment: String
)

object RulingsCatalog {
    @Volatile
    private var cachedRulings: Map<String, List<OfflineCardRuling>>? = null

    private val multiSpaceRegex = Regex("""\s+""")

    private val candidateAssetNames = listOf(
        "rulings/rulings_commander.json",
        "rulings/ruling.json",
        "rulings_commander.json",
        "ruling.json"
    )

    private fun normalizeCardKey(raw: String): String =
        raw
            .replace("’", "'")
            .replace("‘", "'")
            .replace("`", "'")
            .replace("´", "'")
            .replace(multiSpaceRegex, " ")
            .trim()
            .lowercase(Locale.ROOT)

    private fun JSONObject.optFirstNonBlank(vararg keys: String): String =
        keys.firstNotNullOfOrNull { key ->
            optString(key).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        }.orEmpty()

    suspend fun getRulingsForCard(
        context: Context,
        cardName: String
    ): List<OfflineCardRuling>? = withContext(Dispatchers.IO) {
        val map = getOrLoadMap(context) ?: return@withContext null
        val normalized = normalizeCardKey(cardName)
        if (normalized.isEmpty()) return@withContext emptyList()

        map[normalized]
            ?: map[normalized.substringBefore(" // ").trim()]
            ?: emptyList()
    }

    private fun getOrLoadMap(context: Context): Map<String, List<OfflineCardRuling>>? {
        cachedRulings?.let { return it }

        synchronized(this) {
            cachedRulings?.let { return it }

            val rawJson = readFirstAvailableAsset(context) ?: return null
            val parsed = parseRulingsJson(rawJson) ?: return null
            cachedRulings = parsed
            return parsed
        }
    }

    private fun readFirstAvailableAsset(context: Context): String? {
        for (fileName in candidateAssetNames) {
            try {
                context.assets.open(fileName).use { stream ->
                    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            } catch (_: FileNotFoundException) {
                // Prova il percorso successivo
            } catch (_: Exception) {
                // Ignora errori sul candidato corrente
            }
        }
        return null
    }

    private fun parseRulingsJson(rawJson: String): Map<String, List<OfflineCardRuling>>? {
        return try {
            val root = JSONObject(rawJson)
            val result = HashMap<String, List<OfflineCardRuling>>(root.length())
            val keys = root.keys()

            while (keys.hasNext()) {
                val rawKey = keys.next()
                val normKey = normalizeCardKey(rawKey)
                if (normKey.isEmpty()) continue

                val arr: JSONArray = root.optJSONArray(rawKey) ?: continue
                val list = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val comment = item.optFirstNonBlank("c", "comment")
                        if (comment.isEmpty()) continue

                        add(
                            OfflineCardRuling(
                                source = item.optFirstNonBlank("s", "source").uppercase(Locale.ROOT),
                                publishedAt = item.optFirstNonBlank("d", "published_at"),
                                comment = comment
                            )
                        )
                    }
                }

                if (list.isNotEmpty()) {
                    result[normKey] = list
                }
            }

            result
        } catch (_: Exception) {
            null
        }
    }
}
