package com.myproject.radiojourney.domain.mySongsUseCase

import com.myproject.radiojourney.domain.iRepository.IMySongRepository
import com.myproject.radiojourney.domain.model.MySong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверка MySongsUseCase: что попадает в базу при сохранении песни и как выглядит список, скопированный целиком.
 *
 * Вместо настоящего репозитория - FakeRepository: он просто запоминает, что ему передали. Так use case проверяется
 * без базы данных и телефона - это и есть польза от интерфейса IMySongRepository в domain
 */
class MySongsUseCaseTest {

    private class FakeRepository(private val isWriteSuccessful: Boolean = true) :
        IMySongRepository {
        val saved = mutableListOf<MySong>()
        val restored = mutableListOf<MySong>()
        val deletedTitles = mutableListOf<String>()

        override fun getMySongList(): Flow<List<MySong>> = flowOf(saved)
        override suspend fun saveMySong(song: MySong): Boolean =
            isWriteSuccessful.also { saved += song }

        override suspend fun restoreMySong(song: MySong): Boolean =
            isWriteSuccessful.also { restored += song }

        override suspend fun deleteMySong(title: String): Boolean =
            isWriteSuccessful.also { deletedTitles += title }
    }

    @Test
    fun savedSong_hasTrimmedTextsAndCurrentTime() = runBlocking {
        val repository = FakeRepository()
        val before = System.currentTimeMillis()

        assertTrue(MySongsUseCase(repository).saveSong(" Toto - Africa ", " Radio Nova "))

        val song = repository.saved.single()
        assertEquals("Toto - Africa", song.title)
        assertEquals("Radio Nova", song.stationName)
        assertTrue(song.savedAt in before..System.currentTimeMillis())
    }

    @Test
    fun undo_returnsSongWithItsOldTime() = runBlocking {
        val repository = FakeRepository()
        val useCase = MySongsUseCase(repository)
        val song = MySong("Toto - Africa", "Radio Nova", savedAt = 1L)

        useCase.deleteSong(song)
        useCase.restoreSong(song)

        assertEquals(listOf("Toto - Africa"), repository.deletedTitles)
        // Время прежнее - значит, песня вернётся на своё место в списке, а не наверх
        assertEquals(listOf(song), repository.restored)
    }

    @Test
    fun failedWrite_isReported() = runBlocking {
        assertFalse(
            MySongsUseCase(FakeRepository(isWriteSuccessful = false)).saveSong(
                "Toto - Africa",
                "Radio Nova"
            )
        )
    }

    @Test
    fun allSongs_areCopiedOnePerLine() {
        val songs = listOf(
            MySong("Toto - Africa", "Radio Nova", 2L),
            MySong("Кино - Группа крови", "Наше радио", 1L)
        )

        assertEquals(
            "Toto - Africa\nКино - Группа крови",
            MySongsUseCase(FakeRepository()).songsAsText(songs)
        )
    }
}