package com.myproject.radiojourney.domain.mySongsUseCase

import com.myproject.radiojourney.domain.model.MySong
import kotlinx.coroutines.flow.Flow

/**
 * UseCase списка "Мои песни": сохранить песню из плеера, показать список, удалить песню и вернуть удалённую.
 *
 * Методы записи возвращают false, если изменение не сохранилось (см. IMySongRepository)
 */
interface IMySongsUseCase {
    fun getMySongList(): Flow<List<MySong>>

    // Сохранить песню, которая сейчас играет
    suspend fun saveSong(title: String, stationName: String): Boolean

    // Вернуть только что удалённую песню ("Отменить")
    suspend fun restoreSong(song: MySong): Boolean

    suspend fun deleteSong(song: MySong): Boolean

    // Весь список одним текстом, чтобы вставить его в заметки или отправить: каждая песня с новой строки
    fun songsAsText(songs: List<MySong>): String
}