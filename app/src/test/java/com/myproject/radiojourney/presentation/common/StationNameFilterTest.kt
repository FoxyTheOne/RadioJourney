package com.myproject.radiojourney.presentation.common

import com.myproject.radiojourney.presentation.model.RadioStationPresentation
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** Проверки поиска по списку станций (StationNameFilter.kt) */
class StationNameFilterTest {

    private val stations = listOf(
        "BBC Radio 1",
        "Ёлка FM",
        "Radio Swiss Jazz",
        "Radio ŻET",
        "Радыё Мінск Ў",
        "São Paulo FM",
        "Złote Przeboje",
        "Мой Город 101.7"
    ).map { station(it) }

    private fun station(name: String) = RadioStationPresentation(
        stationuuid = name,
        stationName = name,
        urlResolved = "",
        clickCount = 0,
        countryCode = "",
        country = "",
        isStationInFavourite = false
    )

    private fun find(query: String) = stations.filterByName(query).map { it.stationName }

    @Test
    fun `case does not matter`() {
        assertEquals(listOf("BBC Radio 1"), find("bbc"))
        assertEquals(listOf("Мой Город 101.7"), find("гОРОД"))
    }

    @Test
    fun `diacritics do not matter in both directions`() {
        assertEquals(listOf("Ёлка FM"), find("елка"))
        assertEquals(listOf("Radio ŻET"), find("zet"))
        assertEquals(listOf("São Paulo FM"), find("sao"))
        assertEquals(listOf("Złote Przeboje"), find("zlote"))
        assertEquals(listOf("BBC Radio 1"), find("bbć"))
        assertEquals(listOf("Мой Город 101.7"), find("мой"))
    }

    @Test
    fun `words can be in any order and incomplete`() {
        assertEquals(listOf("Radio Swiss Jazz"), find("jazz sw"))
        assertEquals(emptyList<String>(), find("jazz bbc"))
    }

    @Test
    fun `blank query returns the whole list in the same order`() {
        assertEquals(stations, stations.filterByName(""))
        assertEquals(stations, stations.filterByName("   "))
        assertEquals(listOf("BBC Radio 1"), find("  bbc  "))
    }

    @Test
    fun `special characters are searched as plain text`() {
        assertEquals(listOf("Мой Город 101.7"), find("101.7"))
        assertEquals(emptyList<String>(), find(".*"))
        assertEquals(emptyList<String>(), find("[("))
    }

    @Test
    fun `phone language does not affect the search`() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            assertEquals(
                listOf("Radio Swiss Jazz"),
                stations.filterByName("SWISS").map { it.stationName })
        } finally {
            Locale.setDefault(saved)
        }
    }
}