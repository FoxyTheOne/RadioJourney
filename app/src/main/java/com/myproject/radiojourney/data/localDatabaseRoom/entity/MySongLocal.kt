package com.myproject.radiojourney.data.localDatabaseRoom.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Песня, которую пользователь сохранил долгим нажатием на плеер ("Мои песни").
 *
 * Ключ - само название: станция присылает песню одной строкой ("Исполнитель - Песня"), никакого id у неё нет.
 * Поэтому одна и та же песня не может попасть в список дважды: повторное сохранение заменяет старую запись
 */
@Entity
data class MySongLocal(
    @PrimaryKey
    @ColumnInfo(name = "title") val title: String,
    // Название станции храним текстом, а не ссылкой на станцию: станцию могут удалить, а песня должна остаться
    @ColumnInfo(name = "stationName") val stationName: String,
    // Когда сохранили (System.currentTimeMillis): новые песни показываем сверху
    @ColumnInfo(name = "savedAt") val savedAt: Long
)