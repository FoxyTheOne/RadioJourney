package com.myproject.radiojourney.data.dataSource.local.mySong

import com.myproject.radiojourney.data.localDatabaseRoom.entity.MySongLocal
import kotlinx.coroutines.flow.Flow

/**
 * Local data source сохранённых песен: таблица MySongLocal в Room
 */
interface ILocalMySongDataSource {
    fun getMySongList(): Flow<List<MySongLocal>>

    suspend fun saveMySong(mySong: MySongLocal)

    suspend fun restoreMySong(mySong: MySongLocal)

    suspend fun deleteMySong(title: String)
}