package com.myproject.radiojourney.utils.exoplayer.callback

import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.myproject.radiojourney.other.Constants.ADD_SONGS
import com.myproject.radiojourney.other.Constants.CANCEL_PLAYLIST_DOWNLOAD
import com.myproject.radiojourney.other.Constants.COUNTRY_CODE_ID
import com.myproject.radiojourney.other.Constants.DEFAULT_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.FAVOURITES_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.FAVOURITES_COUNTRY_CODE_SUFFIX
import com.myproject.radiojourney.other.Constants.MEDIA_ROOT_ID
import com.myproject.radiojourney.other.Constants.MY_STATIONS_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.NETWORK_ERROR
import com.myproject.radiojourney.utils.exoplayer.RadioPlaylistSource
import com.myproject.radiojourney.utils.exoplayer.ReadinessState
import com.myproject.radiojourney.utils.exoplayer.State.STATE_INITIALIZED
import com.myproject.radiojourney.utils.exoplayer.State.STATE_INITIALIZING
import com.myproject.radiojourney.utils.exoplayer.startStationIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Колбэк медиасессии media3 (MediaLibrarySession). Заменяет MusicPlaybackPreparer (MediaSessionConnector.PlaybackPreparer)
 * и onGetRoot / onLoadChildren из MediaBrowserServiceCompat:
 * - onCustomCommand: команды экрана "загрузить плейлист" (ADD_SONGS) и "отменить загрузку" (CANCEL_PLAYLIST_DOWNLOAD) - раньше onCommand;
 * - onSetMediaItems: включить станцию по mediaId - раньше onPrepareFromMediaId;
 * - onGetLibraryRoot / onGetItem / onGetChildren: список станций для экрана - раньше onGetRoot / onLoadChildren.
 *
 * Все методы вызываются в главном потоке.
 */
@OptIn(UnstableApi::class) // AcceptedResultBuilder, DEFAULT_SESSION_AND_LIBRARY_COMMANDS, onSetMediaItems, MediaItemsWithStartPosition (см. ServiceModule)
class MusicLibrarySessionCallback(
    private val radioPlaylistSource: RadioPlaylistSource,
    private val serviceScope: CoroutineScope,
    private val player: Player,
    private val getLastUsedRadioStationUrl: suspend () -> String,
    private val onNetworkError: () -> Unit
) : MediaLibrarySession.Callback {

    companion object {
        private const val TAG = "MusicSessionCallback"

        val ADD_SONGS_COMMAND = SessionCommand(ADD_SONGS, Bundle.EMPTY)
        val CANCEL_PLAYLIST_DOWNLOAD_COMMAND =
            SessionCommand(CANCEL_PLAYLIST_DOWNLOAD, Bundle.EMPTY)
        val NETWORK_ERROR_COMMAND = SessionCommand(NETWORK_ERROR, Bundle.EMPTY)
    }

    private var lastCountryCode: String? = null

    // Код страны плейлиста, который сейчас скачивается (защита от двух одновременных загрузок одного и того же плейлиста)
    private var downloadingCountryCode: String? = null

    // Текущая загрузка плейлиста (команда ADD_SONGS), чтобы её можно было отменить
    private var downloadJob: Job? = null

    // Корень "библиотеки": папка со станциями текущего плейлиста
    private val rootItem = MediaItem.Builder()
        .setMediaId(MEDIA_ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                .build()
        )
        .build()

    // Отменяет загрузку плейлиста, если она идёт
    private fun cancelPlaylistDownload() {
        if (downloadJob?.isActive == true) {
            downloadJob?.cancel() // вложенные загрузки (launch внутри) отменятся вместе с ней
            downloadingCountryCode = null
            // Текущий плейлист остаётся рабочим - разблокируем лямбды whenReady()
            readiness.state = STATE_INITIALIZED
        }
        downloadJob = null
    }

    // Состояние загрузки плейлиста по команде ADD_SONGS и ожидающие её действия (общий класс, см. ReadinessState)
    // Начинаем с "готово": пока экран ничего не просил скачать, ждать нечего. С состоянием по умолчанию (STATE_CREATED)
    // выбор станции, которой нет в плейлисте, ждал бы загрузку, которую никто не начинал, и плеер переставал бы
    // включать любые станции - команды выполняются по очереди, и все следующие ждали бы эту
    private val readiness = ReadinessState().apply { state = STATE_INITIALIZED }

    // Разрешаем подключившимся (экрану приложения, уведомлению) наши команды
    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val sessionCommands =
            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(ADD_SONGS_COMMAND)
                .add(CANCEL_PLAYLIST_DOWNLOAD_COMMAND)
                .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(sessionCommands)
            .build()
    }

    // Раньше - MusicPlaybackPreparer.onCommand()
    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            //edit data or fetch more data from api
            ADD_SONGS -> addSongs(args.getString(COUNTRY_CODE_ID))

            // Полоса загрузки висела слишком долго (MainViewModel, PROGRESS_TIMEOUT): отменяем загрузку,
            // чтобы её результат (например, ошибка) не появился позже, когда пользователь уже делает что-то другое
            CANCEL_PLAYLIST_DOWNLOAD -> {
                Log.d(
                    TAG,
                    "PLAYLIST_UPDATE: Загрузка плейлиста $downloadingCountryCode отменена по таймауту"
                )
                cancelPlaylistDownload()
            }

            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    // isRefresh = true - скачать плейлист заново, даже если он уже в плеере (см. onSetMediaItems)
    private fun addSongs(countryCode: String?, isRefresh: Boolean = false) {
        // fetchSongs() вызывается два раза подряд (RadioListFragment и HomeRadioFragment). Если этот плейлист уже скачивается,
        // вторую загрузку не запускаем, иначе две параллельные загрузки дважды перезаписывают плейлист
        if (countryCode != null && countryCode == downloadingCountryCode) {
            Log.d(
                TAG,
                "PLAYLIST_UPDATE: Плейлист countryCode = $countryCode уже скачивается, повторную загрузку не запускаем"
            )
            return
        }

        // Если ещё скачивается ДРУГОЙ плейлист - отменяем его. Иначе старая загрузка могла закончиться позже новой
        // и перезаписать плейлист, или показать ошибку "получен пустой список", которая относится уже не к этому запросу
        cancelPlaylistDownload()
        downloadingCountryCode = countryCode

        // Загрузка выполняется прямо в downloadJob: при отмене downloadJob отменяется и она.
        // Раньше здесь были вложенные launch + join и catch (IOException), который не мог сработать: загрузка не бросает IOException
        downloadJob = serviceScope.launch {
            readiness.state = STATE_INITIALIZING

            // Чтобы проверить, может быть такой плейлист уже скачан и сейчас используется, обновим переменную
            radioPlaylistSource.radioStations.firstOrNull()?.let {
                lastCountryCode = it.mediaMetadata.subtitle.toString()
            }

            when {
                // Свои станции: список из Room, сети не требует. В отличие от плейлистов страны, перечитываем его всегда -
                // пользователь мог добавить, изменить или удалить станцию, и плеер должен это увидеть
                countryCode == MY_STATIONS_COUNTRY_CODE -> {
                    Log.d(TAG, "PLAYLIST_UPDATE: 5. Загружаем список своих станций в exoplayer")
                    radioPlaylistSource.fetchMyStationsMediaData()
                }

                countryCode == FAVOURITES_COUNTRY_CODE && lastCountryCode.orEmpty()
                    .endsWith(FAVOURITES_COUNTRY_CODE_SUFFIX) ->
                    Log.d(
                        TAG,
                        "!! PLAYLIST_UPDATE: 5. FAV_STAR: Список избранного уже скачан в exoplayer"
                    )

                countryCode == FAVOURITES_COUNTRY_CODE -> {
                    Log.d(
                        TAG,
                        "PLAYLIST_UPDATE: 5. FAV_STAR: Скачиваем список избранного в exoplayer"
                    )
                    radioPlaylistSource.fetchFavouriteMediaData()
                }

                isRefresh || lastCountryCode != countryCode || lastCountryCode?.endsWith(
                    FAVOURITES_COUNTRY_CODE_SUFFIX,
                    true
                ) == true -> {
                    Log.d(
                        TAG,
                        "PLAYLIST_UPDATE: 2.$TAG, addSongs(). Скачиваем плейлист, т.к. $lastCountryCode != $countryCode"
                    )
                    radioPlaylistSource.fetchMediaData(
                        if (!countryCode.isNullOrBlank() && countryCode != "null") countryCode else DEFAULT_COUNTRY_CODE
                    )
                }

                else -> Log.d(
                    TAG,
                    "PLAYLIST_UPDATE: Список countryCode = $countryCode уже скачан в exoplayer"
                )
            }

            // Плейлист готов (или загрузка не удалась, а текущий плейлист остался рабочим): ожидающие получают ответ.
            // При пустом избранном ожидающий выбор станции получит "станции нет в плейлисте" и не будет ждать бесконечно
            readiness.state = STATE_INITIALIZED
            downloadingCountryCode = null
        }
    }

    // Включить станцию по mediaId. Экран вызывает MediaBrowser.setMediaItem(MediaItem с одним mediaId) - раньше playFromMediaId().
    // Сессия заменяет этот MediaItem на весь текущий плейлист и начинает с нужной станции.
    // Если плейлист ещё скачивается - ждём окончания загрузки
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<MediaItemsWithStartPosition> {
        val requestedItem = mediaItems.singleOrNull()
        if (requestedItem == null || requestedItem.localConfiguration != null) {
            // Пришли готовые станции с адресами - ставим как есть
            return Futures.immediateFuture(
                MediaItemsWithStartPosition(
                    mediaItems,
                    startIndex,
                    startPositionMs
                )
            )
        }

        val mediaId = requestedItem.mediaId
        val result = SettableFuture.create<MediaItemsWithStartPosition>()

        // true - станция найдена в текущем плейлисте, результат отправлен
        fun completeIfFound(): Boolean {
            val radioStations = radioPlaylistSource.radioStations
            val index = radioStations.indexOfFirst { it.mediaId == mediaId }
            if (index == -1) return false
            lastCountryCode =
                radioStations[index].mediaMetadata.subtitle.toString() // Обновляем переменную класса после поиска
            Log.d(
                TAG,
                "PLAYLIST_UPDATE: 2.$TAG, onSetMediaItems(). Включаем станцию ${radioStations[index].mediaMetadata.title}"
            )
            result.set(MediaItemsWithStartPosition(radioStations, index, C.TIME_UNSET))
            return true
        }

        radioPlaylistSource.whenReady {
            serviceScope.launch(Dispatchers.Main) {
                if (completeIfFound()) return@launch
                // Станции нет в плейлисте: возможно, как раз скачивается новый плейлист - ждём его
                readiness.whenReady {
                    serviceScope.launch(Dispatchers.Main) {
                        if (completeIfFound()) return@launch

                        // Плейлист этой страны в плеере есть, но станции в нём нет: он старее списка, из которого её выбрали.
                        // Так бывает, если плеер начал с сохранённого списка (не было сети) или давно открыт, а популярные
                        // станции за это время сменились. Скачиваем плейлист заново. Раньше станция не включалась,
                        // а полоса "Подключаемся" висела до таймаута
                        val countryCode = requestedItem.mediaMetadata.subtitle?.toString()
                        if (isCountryPlaylistInPlayer(countryCode)) {
                            addSongs(countryCode, isRefresh = true)
                            downloadJob?.join() // ждём, пока скачается (или загрузку отменят)
                        }
                        if (!completeIfFound()) {
                            Log.d(
                                TAG,
                                "PLAYLIST_UPDATE: 2.$TAG, onSetMediaItems(). Станция $mediaId не найдена в плейлисте"
                            )
                            result.setException(IllegalStateException("Radio station $mediaId is not in the playlist"))
                        }
                    }
                }
            }
        }
        return result
    }

    // В плеере плейлист именно этой страны. Избранное и свои станции не считаются: они берутся из базы, а не с сервера
    private fun isCountryPlaylistInPlayer(countryCode: String?): Boolean =
        countryCode != null && countryCode != MY_STATIONS_COUNTRY_CODE &&
                !countryCode.endsWith(FAVOURITES_COUNTRY_CODE_SUFFIX) &&
                radioPlaylistSource.radioStations.firstOrNull()?.mediaMetadata?.subtitle?.toString() == countryCode

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))

    // Нужен для подписки на список станций (MediaBrowser.subscribe): по умолчанию сессия проверяет, что корень - папка
    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (mediaId == MEDIA_ROOT_ID) return Futures.immediateFuture(
            LibraryResult.ofItem(
                rootItem,
                null
            )
        )
        val item = radioPlaylistSource.radioStations.find { it.mediaId == mediaId }
        return Futures.immediateFuture(
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(
                SessionError.ERROR_BAD_VALUE
            )
        )
    }

    // Список станций текущего плейлиста для экрана. Раньше - onLoadChildren(MEDIA_ROOT_ID)
    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId != MEDIA_ROOT_ID) {
            return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        }

        val result = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
        radioPlaylistSource.whenReady { isInitialized ->
            serviceScope.launch(Dispatchers.Main) {
                if (isInitialized) {
                    val radioStations = radioPlaylistSource.radioStations
                    setInitialPlaylistIfEmpty(radioStations)
                    result.set(LibraryResult.ofItemList(radioStations, params))
                } else {
                    // Сеть недоступна - сообщаем экрану (MusicServiceConnection.errorMessages)
                    onNetworkError()
                    result.set(LibraryResult.ofError(SessionError.ERROR_IO))
                }
            }
        }
        return result
    }

    // При первом запуске кладём плейлист в плейер (без prepare()), чтобы в плеере на экране сразу была станция,
    // которую слушали в прошлый раз. prepare() не вызываем: иначе плеер сразу начнёт загружать поток
    // и media3 покажет уведомление, хотя радио не включали
    private suspend fun setInitialPlaylistIfEmpty(radioStations: List<MediaItem>) {
        if (player.mediaItemCount > 0 || radioStations.isEmpty()) return
        val lastUsedRadioStationUrl = getLastUsedRadioStationUrl()
        val lastIndex =
            radioStations.indexOfFirst { it.localConfiguration?.uri.toString() == lastUsedRadioStationUrl }
        val startIndex = if (lastIndex != -1) lastIndex else radioStations.startStationIndex()
        player.setMediaItems(radioStations, startIndex, C.TIME_UNSET)
        Log.d(
            TAG,
            "PLAYLIST_UPDATE: 5.$TAG, плейлист положен в плейер, станция $startIndex"
        )
    }
}