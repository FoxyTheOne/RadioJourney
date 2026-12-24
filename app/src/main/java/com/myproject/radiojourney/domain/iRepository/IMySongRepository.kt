package com.myproject.radiojourney.domain.iRepository

import com.myproject.radiojourney.domain.model.MySong
import kotlinx.coroutines.flow.Flow

/**
 * Репозиторий сохранённых песен ("Мои песни").
 *
 * Запись возвращает true, если получилось, и false, если база не смогла её выполнить (например, на телефоне
 * закончилось место). Так экран может показать понятное сообщение, а приложение не падает
 */
interface IMySongRepository {
    // Подписка: после каждого изменения список приходит заново. Новые песни сверху
    fun getMySongList(): Flow<List<MySong>>

    // Сохранить песню. Если такая уже есть, она поднимется наверх, а не появится второй раз
    suspend fun saveMySong(song: MySong): Boolean

    // Вернуть только что удалённую песню на прежнее место
    suspend fun restoreMySong(song: MySong): Boolean

    suspend fun deleteMySong(title: String): Boolean
}