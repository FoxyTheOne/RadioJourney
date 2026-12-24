package com.myproject.radiojourney.data.localDatabaseRoom

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.myproject.radiojourney.data.localDatabaseRoom.entity.MySongLocal
import kotlinx.coroutines.flow.Flow

/**
 * DAO сохранённых песен ("Мои песни").
 *
 * Два вида вставки - пример того, как OnConflictStrategy меняет поведение, если запись с таким ключом уже есть:
 * REPLACE заменяет её новой, IGNORE оставляет старую
 */
@Dao
interface IMySongDAO {
    // Новые сверху. Второй ключ сортировки - чтобы порядок был однозначным, даже если время совпало
    @Query("SELECT * FROM MySongLocal ORDER BY savedAt DESC, title")
    fun getMySongList(): Flow<List<MySongLocal>>

    // Песня уже есть в списке - запись заменится новой, со свежим временем, и песня поднимется наверх
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveMySong(mySong: MySongLocal)

    // Вернуть удалённую песню на её прежнее место ("Отменить"). IGNORE: если песню за это время сохранили снова,
    // новая запись важнее - старая не должна её затереть
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreMySong(mySong: MySongLocal)

    @Query("DELETE FROM MySongLocal WHERE title = :title")
    suspend fun deleteMySong(title: String)
}