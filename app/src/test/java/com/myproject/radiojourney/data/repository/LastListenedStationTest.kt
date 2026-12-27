package com.myproject.radiojourney.data.repository

import com.myproject.radiojourney.domain.model.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Проверка withLastListenedStation: станция, которую слушали последней, остаётся в списке страны,
 * даже если выпала из самых популярных
 */
class LastListenedStationTest {

    private fun station(name: String, url: String = "http://$name", uuid: String = "id-$name") =
        RadioStation(
            stationUuid = uuid,
            name = name,
            urlResolved = url,
            clickCount = 1,
            country = "Poland",
            countryCode = "PL",
            isFavourite = false
        )

    private val fresh = listOf(station("Alpha"), station("Charlie"))

    @Test
    fun missingStation_isReturnedToItsAlphabeticalPlace() {
        val saved = listOf(station("Alpha"), station("bravo"), station("Charlie"))

        val result = fresh.withLastListenedStation(saved, lastListenedUrl = "http://bravo")

        assertEquals(listOf("Alpha", "bravo", "Charlie"), result.map { it.name })
    }

    @Test
    fun otherMissingStations_areNotReturned() {
        val saved = listOf(station("bravo"), station("Delta"))

        assertEquals(
            listOf("Alpha", "Charlie", "Delta"),
            fresh.withLastListenedStation(saved, lastListenedUrl = "http://Delta").map { it.name }
        )
    }

    @Test
    fun stationStillInList_isNotDuplicated() {
        assertEquals(fresh, fresh.withLastListenedStation(fresh, lastListenedUrl = "http://Alpha"))
        // Та же станция, но её адрес на сервере изменился
        val saved = listOf(station("Alpha", url = "http://old"))
        assertEquals(fresh, fresh.withLastListenedStation(saved, lastListenedUrl = "http://old"))
    }

    @Test
    fun nothingListenedOrNothingSaved_listIsUnchanged() {
        assertEquals(
            fresh,
            fresh.withLastListenedStation(emptyList(), lastListenedUrl = "http://bravo")
        )
        assertEquals(
            fresh,
            fresh.withLastListenedStation(listOf(station("bravo")), lastListenedUrl = "")
        )
    }
}