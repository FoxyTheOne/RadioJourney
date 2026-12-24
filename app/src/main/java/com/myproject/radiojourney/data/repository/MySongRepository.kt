package com.myproject.radiojourney.data.repository

import android.database.sqlite.SQLiteException
import android.util.Log
import com.myproject.radiojourney.data.dataSource.local.mySong.ILocalMySongDataSource
import com.myproject.radiojourney.data.mapper.toDomain
import com.myproject.radiojourney.data.mapper.toLocal
import com.myproject.radiojourney.domain.iRepository.IMySongRepository
import com.myproject.radiojourney.domain.model.MySong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Data layer, Repository сохранённых песен. Работает с Local data source и преобразует local -> domain
 */
class MySongRepository @Inject constructor(
    private val localMySongDataSource: ILocalMySongDataSource
) : IMySongRepository {

    companion object {
        private const val TAG = "MySongRepository"
    }

    override fun getMySongList(): Flow<List<MySong>> =
        localMySongDataSource.getMySongList().map { songs -> songs.map { it.toDomain() } }

    override suspend fun saveMySong(song: MySong): Boolean =
        tryToWrite { localMySongDataSource.saveMySong(song.toLocal()) }

    override suspend fun restoreMySong(song: MySong): Boolean =
        tryToWrite { localMySongDataSource.restoreMySong(song.toLocal()) }

    override suspend fun deleteMySong(title: String): Boolean =
        tryToWrite { localMySongDataSource.deleteMySong(title) }

    // Ловим именно SQLiteException (нет места, ошибка диска), а не любой Exception: отмену корутины
    // (CancellationException) перехватывать нельзя, а ошибки в самом коде должны быть видны
    private suspend fun tryToWrite(write: suspend () -> Unit): Boolean =
        try {
            write()
            true
        } catch (e: SQLiteException) {
            Log.e(TAG, "Не удалось изменить список песен", e)
            false
        }
}