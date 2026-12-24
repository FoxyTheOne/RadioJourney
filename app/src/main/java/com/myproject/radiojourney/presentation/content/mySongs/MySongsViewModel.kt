package com.myproject.radiojourney.presentation.content.mySongs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myproject.radiojourney.domain.model.MySong
import com.myproject.radiojourney.domain.mySongsUseCase.IMySongsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Presentation layer, ViewModel экрана "Мои песни".
 *
 * Список приходит из Room подпиской: удалили песню, вернули её или сохранили новую из плеера - экран обновится сам
 */
@HiltViewModel
class MySongsViewModel @Inject constructor(
    private val mySongsInteractor: IMySongsUseCase
) : ViewModel() {

    // Одноразовые события для экрана (показать сообщение внизу)
    sealed interface Event {
        // Песня удалена - предлагаем вернуть её
        data class SongDeleted(val song: MySong) : Event

        // База не смогла сохранить изменение (например, закончилось место)
        data object ChangeNotSaved : Event
    }

    // null - список ещё читается из базы (тогда не показываем ни список, ни надпись "пока пусто")
    val mySongs: StateFlow<List<MySong>?> = mySongsInteractor.getMySongList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _events = Channel<Event>(Channel.BUFFERED)
    val events: Flow<Event> = _events.receiveAsFlow()

    fun deleteSong(song: MySong) {
        viewModelScope.launch {
            val isDeleted = mySongsInteractor.deleteSong(song)
            _events.trySend(if (isDeleted) Event.SongDeleted(song) else Event.ChangeNotSaved)
        }
    }

    fun restoreSong(song: MySong) {
        viewModelScope.launch {
            if (!mySongsInteractor.restoreSong(song)) _events.trySend(Event.ChangeNotSaved)
        }
    }

    // Весь список одним текстом - для кнопки "Скопировать все". null - копировать нечего
    fun allSongsAsText(): String? =
        mySongs.value?.takeIf { it.isNotEmpty() }?.let(mySongsInteractor::songsAsText)
}