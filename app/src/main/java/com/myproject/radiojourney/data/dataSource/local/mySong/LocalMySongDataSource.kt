package com.myproject.radiojourney.data.dataSource.local.mySong

import com.myproject.radiojourney.data.localDatabaseRoom.IMySongDAO
import com.myproject.radiojourney.data.localDatabaseRoom.entity.MySongLocal
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * Data layer, Local data source. Сохранённые песни из Room
 */
class LocalMySongDataSource @Inject constructor(
    private val mySongDAO: IMySongDAO
) : ILocalMySongDataSource {

    override fun getMySongList(): Flow<List<MySongLocal>> = mySongDAO.getMySongList()

    override suspend fun saveMySong(mySong: MySongLocal) = mySongDAO.saveMySong(mySong)

    override suspend fun restoreMySong(mySong: MySongLocal) = mySongDAO.restoreMySong(mySong)

    override suspend fun deleteMySong(title: String) = mySongDAO.deleteMySong(title)
}