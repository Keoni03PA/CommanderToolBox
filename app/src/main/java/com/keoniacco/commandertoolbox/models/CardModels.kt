package com.keoniacco.commandertoolbox.models

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import java.util.Locale

@Entity(tableName = "cards")
data class CardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val typeLine: String = "",
    val oracleText: String = "",
    val imageUrl: String = "",
    val cmc: Double = 0.0,
    val isLegalCommander: Boolean = true,
    val hasDataError: Boolean = false,
    val priceEur: String = "N/D",
    val priceEurFoil: String = "N/D",
    val priceUsd: String = "N/D",
    val priceUsdFoil: String = "N/D"
)

@Dao
interface CardDao {
    @Query("SELECT * FROM cards ORDER BY name ASC")
    suspend fun getAllCards(): List<CardEntity>

    @Query("SELECT * FROM cards WHERE name LIKE '%' || :query || '%' ORDER BY name ASC LIMIT 100")
    suspend fun searchCardsByName(query: String): List<CardEntity>

    @Query("SELECT COUNT(*) FROM cards")
    suspend fun getCardCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(cards: List<CardEntity>)

    @Query("DELETE FROM cards")
    suspend fun clearAll()
}

private val nonAlphaNumRegex = Regex("[^a-z0-9]+")

internal fun sanitizeCardPrice(raw: String): String {
    val clean = raw.trim()
    return if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) {
        "N/D"
    } else {
        clean
    }
}

fun sanitizeCardEntities(rawList: List<CardEntity>): List<CardEntity> {
    return rawList.mapIndexed { index, item ->
        val cleanName = item.name.trim()
        val hasInvalidCmc = item.cmc.isNaN() || item.cmc.isInfinite()
        val isCorrupted = item.id.isBlank() || cleanName.isEmpty() || hasInvalidCmc

        val fallbackId = item.id.ifBlank {
            val slug = cleanName
                .lowercase(Locale.ROOT)
                .replace(nonAlphaNumRegex, "_")
                .trim('_')
            "card_${slug.ifEmpty { "item" }}_$index"
        }

        item.copy(
            id = fallbackId,
            name = cleanName.ifEmpty { "Carta non valida" },
            cmc = if (hasInvalidCmc) 0.0 else item.cmc,
            hasDataError = item.hasDataError || isCorrupted,
            priceEur = sanitizeCardPrice(item.priceEur),
            priceEurFoil = sanitizeCardPrice(item.priceEurFoil),
            priceUsd = sanitizeCardPrice(item.priceUsd),
            priceUsdFoil = sanitizeCardPrice(item.priceUsdFoil)
        )
    }
}
