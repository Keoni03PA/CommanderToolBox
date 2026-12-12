package com.keoniacco.commandertoolbox.data

import android.content.Context
import android.util.JsonReader
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStreamReader

data class CardCombo(
    val id: String,
    val name: String,
    val card1: String,
    val card2: String,
    val explanation: String
)

object ComboCatalog {
    const val COMBOS_FOLDER = "combos"
    const val CHUNK_PREFIX = "combos_part_"
    const val EXPECTED_CHUNK_COUNT = 4
    const val DEFAULT_ASSET_PATH = "$COMBOS_FOLDER/${CHUNK_PREFIX}1.json"

    private val multiSpaceRegex = Regex("\\s+")
    private val cacheMutex = Mutex()

    @Volatile
    private var cachedChunkLists: List<List<CardCombo>>? = null

    @Volatile
    private var cachedFlattenedCombos: List<CardCombo>? = null

    private val fallbackTestCombos = listOf(
        CardCombo(
            id = "test_combo_1",
            name = "Combo Test 1",
            card1 = "Sol Ring",
            card2 = "Command Tower",
            explanation = "Combo di test definita direttamente in Kotlin."
        ),
        CardCombo(
            id = "test_combo_2",
            name = "Combo Test 2",
            card1 = "Arcane Signet",
            card2 = "Path to Exile",
            explanation = "Seconda combo di test definita direttamente in Kotlin."
        )
    )

    suspend fun loadOrderedComboLists(
        context: Context,
        chunkCount: Int = EXPECTED_CHUNK_COUNT,
        forceReload: Boolean = false
    ): List<List<CardCombo>> = withContext(Dispatchers.IO) {
        val safeCount = chunkCount.coerceAtLeast(1)

        if (!forceReload && cachedChunkLists != null) {
            return@withContext cachedChunkLists!!
        }

        cacheMutex.withLock {
            if (!forceReload && cachedChunkLists != null) {
                return@withLock cachedChunkLists!!
            }

            val appContext = context.applicationContext
            val orderedLists = ArrayList<List<CardCombo>>(safeCount)

            for (partIndex in 1..safeCount) {
                val assetPath = "$COMBOS_FOLDER/$CHUNK_PREFIX$partIndex.json"
                val chunkCombos = readCombosFromAssetOrNull(appContext, assetPath).orEmpty()
                orderedLists.add(chunkCombos)
            }

            val finalLists = if (orderedLists.all { it.isEmpty() }) {
                listOf(fallbackTestCombos)
            } else {
                orderedLists
            }

            cachedChunkLists = finalLists
            cachedFlattenedCombos = finalLists.flatten().distinctBy { it.id }
            finalLists
        }
    }

    suspend fun loadAllCombos(
        context: Context,
        assetPath: String = DEFAULT_ASSET_PATH,
        forceReload: Boolean = false
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        if (!forceReload && cachedFlattenedCombos != null && assetPath == DEFAULT_ASSET_PATH) {
            return@withContext cachedFlattenedCombos!!
        }

        val lists = loadOrderedComboLists(
            context = context,
            chunkCount = EXPECTED_CHUNK_COUNT,
            forceReload = forceReload
        )
        val flat = lists.flatten().distinctBy { it.id }
        if (assetPath == DEFAULT_ASSET_PATH) {
            cachedFlattenedCombos = flat
        }
        flat
    }

    suspend fun findTwoCardCombos(
        context: Context,
        deckCardNames: Set<String>,
        assetPath: String = DEFAULT_ASSET_PATH,
        forceReload: Boolean = false
    ): List<CardCombo> = withContext(Dispatchers.IO) {
        val orderedLists = loadOrderedComboLists(
            context = context,
            chunkCount = EXPECTED_CHUNK_COUNT,
            forceReload = forceReload
        )
        findCombosInOrderedLists(deckCardNames, orderedLists)
    }

    fun findCombosInOrderedLists(
        deckCardNames: Set<String>,
        comboLists: List<List<CardCombo>>
    ): List<CardCombo> {
        if (deckCardNames.isEmpty() || comboLists.isEmpty()) return emptyList()

        val allDeckKeys = buildDeckLookupKeys(deckCardNames)
        if (allDeckKeys.isEmpty()) return emptyList()

        val indexedLists = comboLists.map { list ->
            list.map { combo ->
                IndexedCombo(
                    combo = combo,
                    c1Keys = cardKeys(combo.card1),
                    c2Keys = cardKeys(combo.card2)
                )
            }
        }

        val matchedCombos = LinkedHashMap<String, CardCombo>()

        for (rawCardName in deckCardNames) {
            val singleCardKeys = cardKeys(rawCardName)
            if (singleCardKeys.isEmpty()) continue

            var cardFoundInAnyList = false

            for (listIndex in indexedLists.indices) {
                val entriesInList = indexedLists[listIndex]
                if (entriesInList.isEmpty()) continue

                val hasCardNameInList = entriesInList.any { item ->
                    item.c1Keys.any { it in singleCardKeys } || item.c2Keys.any { it in singleCardKeys }
                }

                if (!hasCardNameInList) {
                    continue
                }

                cardFoundInAnyList = true

                for (item in entriesInList) {
                    val inCard1 = item.c1Keys.any { it in singleCardKeys }
                    val inCard2 = item.c2Keys.any { it in singleCardKeys }
                    if (!inCard1 && !inCard2) continue

                    val partnerMatchesDeck = if (inCard1) {
                        item.c2Keys.any { it in allDeckKeys }
                    } else {
                        item.c1Keys.any { it in allDeckKeys }
                    }

                    val notSameCard = item.c1Keys.intersect(item.c2Keys).isEmpty()
                    if (partnerMatchesDeck && notSameCard) {
                        val dedupKey = item.combo.id.ifBlank {
                            "${normalizeCardKey(item.combo.card1)}|${normalizeCardKey(item.combo.card2)}"
                        }
                        if (!matchedCombos.containsKey(dedupKey)) {
                            matchedCombos[dedupKey] = item.combo
                        }
                    }
                }
            }

            if (!cardFoundInAnyList) {
                continue
            }
        }

        return matchedCombos.values.toList()
    }

    fun findCombosInLocalList(
        deckCardNames: Set<String>,
        allKnown: List<CardCombo>
    ): List<CardCombo> {
        if (allKnown.isEmpty()) return emptyList()
        return findCombosInOrderedLists(deckCardNames, listOf(allKnown))
    }

    suspend fun clearCache() {
        cacheMutex.withLock {
            cachedChunkLists = null
            cachedFlattenedCombos = null
        }
    }

    private fun readCombosFromAssetOrNull(context: Context, assetPath: String): List<CardCombo>? {
        return try {
            val result = ArrayList<CardCombo>()
            val seenIds = HashSet<String>()

            context.assets.open(assetPath).use { inputStream ->
                JsonReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
                    reader.beginArray()
                    var index = 0
                    while (reader.hasNext()) {
                        var id = ""
                        var name = ""
                        var card1 = ""
                        var card2 = ""
                        var explanation = ""

                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "id" -> id = reader.nextString().trim()
                                "name" -> name = reader.nextString().trim()
                                "card1" -> card1 = reader.nextString().trim()
                                "card2" -> card2 = reader.nextString().trim()
                                "explanation" -> explanation = reader.nextString().trim()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()

                        if (card1.isNotEmpty() && card2.isNotEmpty()) {
                            val resolvedId = id.ifEmpty { "${assetPath}_$index" }
                            if (seenIds.add(resolvedId)) {
                                result.add(
                                    CardCombo(
                                        id = resolvedId,
                                        name = name.ifEmpty { "$card1 + $card2" },
                                        card1 = card1,
                                        card2 = card2,
                                        explanation = explanation.ifEmpty {
                                            "Combo infinita a 2 carte rilevata."
                                        }
                                    )
                                )
                            }
                        }
                        index++
                    }
                    reader.endArray()
                }
            }
            result
        } catch (e: Exception) {
            Log.e("ComboCatalog", "Errore lettura asset combo: $assetPath", e)
            null
        }
    }

    private fun buildDeckLookupKeys(deckCardNames: Set<String>): Set<String> {
        val keys = HashSet<String>(deckCardNames.size * 2)
        for (raw in deckCardNames) {
            keys.addAll(cardKeys(raw))
        }
        return keys
    }

    private fun cardKeys(raw: String): Set<String> {
        val normalized = normalizeCardKey(raw)
        if (normalized.isEmpty()) return emptySet()

        val splitNormalized = normalized.replace("//", " // ")
        val keys = LinkedHashSet<String>(2)
        keys.add(splitNormalized)

        val front = splitNormalized.substringBefore(" // ").trim()
        if (front.isNotEmpty()) {
            keys.add(front)
        }
        return keys
    }

    private fun normalizeCardKey(raw: String): String {
        return raw.trim()
            .replace(multiSpaceRegex, " ")
            .lowercase()
    }

    private data class IndexedCombo(
        val combo: CardCombo,
        val c1Keys: Set<String>,
        val c2Keys: Set<String>
    )
}
