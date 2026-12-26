package com.myproject.radiojourney.presentation.common

import com.myproject.radiojourney.presentation.model.RadioStationPresentation
import java.text.Normalizer
import java.util.Locale

/**
 * Поиск станции по названию в уже скачанном списке.
 *
 * Правила:
 * - большие и маленькие буквы не различаются: "bbc" находит "BBC Radio 1";
 * - надстрочные знаки не важны: "елка" находит "Ёлка FM", "zet" - "Radio ŻET", "sao" - "São Paulo FM".
 *   На телефоне их часто не набирают, а на чужом языке и не знают, как набрать;
 * - слова можно вводить в любом порядке и не целиком: "jazz sw" находит "Radio Swiss Jazz"
 */

// Знаки, которые Normalizer отделил от букв: точки над ё, чёрточка над й, хвостик у ç
private val COMBINING_MARKS = Regex("\\p{Mn}+")

private val SPACES = Regex("\\s+")

// Буквы, которые выглядят как "буква со знаком", но в Unicode они самостоятельные, и Normalizer их не разбирает
private val SPECIAL_LETTERS = mapOf('ł' to 'l', 'ø' to 'o', 'đ' to 'd', 'ı' to 'i')

/**
 * Привести текст к виду для сравнения: маленькие буквы без надстрочных знаков.
 * NFD раскладывает букву на части: "ё" превращается в "е" и отдельный знак "две точки", который мы затем убираем.
 *
 * Locale.ROOT - "правила без языка". С языком телефона поиск зависел бы от него: в турецком маленькая буква от I - это ı
 */
internal fun normalizeForSearch(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .map { SPECIAL_LETTERS[it] ?: it }
        .joinToString("")

/** Станции, в названии которых есть все слова из [query]. Порядок не меняется. Пустой запрос - весь список */
fun List<RadioStationPresentation>.filterByName(query: String): List<RadioStationPresentation> {
    val words = normalizeForSearch(query).split(SPACES).filter { it.isNotEmpty() }
    if (words.isEmpty()) return this
    return filter { station ->
        val name = normalizeForSearch(station.stationName)
        words.all { word -> name.contains(word) }
    }
}