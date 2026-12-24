package com.myproject.radiojourney.domain.mySongsUseCase

import com.myproject.radiojourney.domain.iRepository.IMySongRepository
import com.myproject.radiojourney.domain.model.MySong
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * Domain layer, UseCase списка "Мои песни"
 */
class MySongsUseCase @Inject constructor(
    private val mySongRepository: IMySongRepository
) : IMySongsUseCase {

    override fun getMySongList(): Flow<List<MySong>> = mySongRepository.getMySongList()

    override suspend fun saveSong(title: String, stationName: String): Boolean =
        mySongRepository.saveMySong(
            MySong(
                title = title.trim(),
                stationName = stationName.trim(),
                savedAt = System.currentTimeMillis()
            )
        )

    override suspend fun restoreSong(song: MySong): Boolean = mySongRepository.restoreMySong(song)

    override suspend fun deleteSong(song: MySong): Boolean =
        mySongRepository.deleteMySong(song.title)

    override fun songsAsText(songs: List<MySong>): String = songs.joinToString("\n") { it.title }
}