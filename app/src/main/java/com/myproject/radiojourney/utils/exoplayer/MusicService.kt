package com.myproject.radiojourney.utils.exoplayer

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.myproject.radiojourney.R
import com.myproject.radiojourney.domain.iRepository.IMainRadioStationRepository
import com.myproject.radiojourney.domain.iRepository.IMyStationRepository
import com.myproject.radiojourney.other.Constants.DEFAULT_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.FAVOURITES_COUNTRY_CODE_SUFFIX
import com.myproject.radiojourney.other.Constants.MEDIA_ROOT_ID
import com.myproject.radiojourney.other.Constants.MY_STATIONS_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.NOTIFICATION_CHANNEL_ID
import com.myproject.radiojourney.other.Constants.NOTIFICATION_ID
import com.myproject.radiojourney.other.Constants.OLD_MY_STATIONS_COUNTRY_CODE
import com.myproject.radiojourney.other.Constants.PAUSED_NOTIFICATION_TIMEOUT
import com.myproject.radiojourney.utils.exoplayer.callback.MusicLibrarySessionCallback
import com.myproject.radiojourney.utils.exoplayer.callback.MusicPlayerEventListener
import com.myproject.radiojourney.utils.exoplayer.callback.NowPlayingListener
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Сервис с плеером (media3): играет радио, когда приложение свёрнуто или закрыто, и показывает уведомление.
 *
 * Наследуется от MediaLibraryService (раньше MediaBrowserServiceCompat). Медиасессия (MediaLibrarySession) соединяет
 * плеер с экраном приложения (MusicServiceConnection), уведомлением, наушниками и кнопками в машине.
 * Уведомление и foreground-режим media3 ведёт сама (раньше - PlayerNotificationManager и MusicPlayerNotificationListener).
 *
 * Что делает сам класс: создаёт сессию и плеер, при запуске загружает последний слушанный плейлист
 * (при первом запуске - станции страны телефона, см. fetchDefaultPlaylist), прячет уведомление, если радио
 * долго стоит на паузе, и отдаёт свой CoroutineScope для фоновых задач сервиса (не забыть serviceScope.cancel() в onDestroy).
 * Сам плейлист и станции - в RadioPlaylistSource, команды от экрана - в MusicLibrarySessionCallback
 */
// @OptIn, а не @UnstableApi: @UnstableApi на классе требовал бы такой же пометки везде, где упоминается MusicService
@OptIn(UnstableApi::class) // setForegroundServiceTimeoutMs, setShowNotificationForIdlePlayer, isPlaybackOngoing, DefaultMediaNotificationProvider.setSmallIcon
@AndroidEntryPoint
class MusicService : MediaLibraryService() {

    @Inject
    lateinit var exoPlayer: ExoPlayer

    @Inject
    lateinit var radioPlaylistSource: RadioPlaylistSource

    @Inject
    lateinit var mainRadioStationRepository: IMainRadioStationRepository

    @Inject
    lateinit var myStationRepository: IMyStationRepository

    // Create a coroutine scope to avoid using main thread for our tasks.
    // SupervisorJob, а не Job: с обычным Job ошибка в одной корутине отменяет весь serviceScope, и сервис до перезапуска
    // не смог бы загрузить ни один плейлист. С SupervisorJob падает только та корутина, в которой случилась ошибка
    private val serviceJob = SupervisorJob()

    // Непойманное исключение в корутине сервиса (например, некорректный ответ сервера при загрузке плейлиста)
    // раньше роняло всё приложение. Теперь записываем его в лог, а плеер продолжает работать с текущим плейлистом
    private val serviceExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in MusicService coroutine", throwable)
    }
    private val serviceScope =
        CoroutineScope(Dispatchers.Main + serviceJob + serviceExceptionHandler)

    private lateinit var mediaLibrarySession: MediaLibrarySession

    private lateinit var musicPlayerEventListener: MusicPlayerEventListener

    private lateinit var nowPlayingListener: NowPlayingListener

    // Ожидание интернета, чтобы повторить загрузку плейлиста по умолчанию (см. retryDefaultPlaylistWhenOnline)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var retryJob: Job? = null

    // Уведомление на паузе. media3 показывает уведомление, пока плеер подготовлен (не STATE_IDLE), и после паузы держит
    // сервис в foreground не дольше 10 минут - потом уведомление остаётся уже без foreground-сервиса.
    // Xiaomi (MIUI) в таком состоянии убивает процесс при смахивании приложения, и уведомление остаётся "мёртвым".
    // Поэтому через PAUSED_NOTIFICATION_TIMEOUT на паузе останавливаем плеер (STATE_IDLE) - media3 убирает уведомление
    // (setShowNotificationForIdlePlayer NEVER). Foreground держим чуть дольше этого таймаута
    private var pauseTimeoutJob: Job? = null
    private val pauseTimeoutListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED
                )
            ) return
            if (isPlayingOrStarting()) {
                pauseTimeoutJob?.cancel()
                pauseTimeoutJob = null
            } else if (player.playbackState != Player.STATE_IDLE && pauseTimeoutJob == null) {
                pauseTimeoutJob = serviceScope.launch {
                    delay(PAUSED_NOTIFICATION_TIMEOUT)
                    Log.d(
                        TAG,
                        "Радио на паузе дольше $PAUSED_NOTIFICATION_TIMEOUT мс - останавливаем плеер и убираем уведомление"
                    )
                    pauseTimeoutJob = null
                    exoPlayer.stop() // освобождаем поток. Нажатие play подготовит станцию заново
                }
            }
        }
    }

    // Станцию переключили кнопками "вперёд/назад" в уведомлении, на наушниках или в машине - запоминаем её как последнюю.
    // О станциях, выбранных в самом приложении, заботится MainViewModel, а об этих кнопках она не знает:
    // приложение может быть закрыто. Раньше при следующем запуске открывалась не та станция, которую слушали
    private val stationButtonsListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) mediaItem?.let {
                saveAsLastStation(it)
            }
        }
    }

    companion object {
        private const val TAG = "MusicService"
    }

    private fun saveAsLastStation(station: MediaItem) {
        val url = station.streamUrl ?: return
        val countryCode = station.stationCountryCode ?: return
        serviceScope.launch {
            mainRadioStationRepository.saveLastUsedRadioStationUrlAndCode(url, countryCode)
        }
    }

    /**
     * Пользователь добавил, изменил или удалил свою станцию, а в плеере сейчас плейлист "Мои радиостанции":
     * обновляем и его. Раньше обновлялся только список на экране, а плеер до выбора другой станции помнил старый:
     * играл станцию по прежней ссылке, а кнопка "вперёд" в уведомлении включала удалённую.
     *
     * Играющую станцию не трогаем, меняем то, что вокруг неё, - иначе звук прервался бы
     */
    private fun updateMyStationsInPlayer() {
        val stations = radioPlaylistSource.radioStations
        val current = exoPlayer.currentMediaItem ?: return
        if (stations.firstOrNull()?.stationCountryCode != MY_STATIONS_COUNTRY_CODE ||
            current.stationCountryCode != MY_STATIONS_COUNTRY_CODE
        ) return

        val newIndex = stations.indexOfFirst { it.mediaId == current.mediaId }
        if (newIndex == -1) {
            // Удалили станцию, которая была в плеере: останавливаем его и показываем первую из оставшихся.
            // Сами её не включаем - пользователь об этом не просил
            exoPlayer.pause()
            exoPlayer.stop()
            exoPlayer.setMediaItems(stations)
            saveAsLastStation(stations.first())
            return
        }

        val station = stations[newIndex]
        if (station.streamUrl != current.streamUrl) {
            // Новая ссылка: плеер подключится по ней сам (или останется на паузе, если стоял на паузе)
            exoPlayer.setMediaItems(stations, newIndex, C.TIME_UNSET)
            saveAsLastStation(station)
            return
        }

        val currentIndex = exoPlayer.currentMediaItemIndex
        exoPlayer.removeMediaItems(currentIndex + 1, exoPlayer.mediaItemCount)
        exoPlayer.removeMediaItems(0, currentIndex)
        exoPlayer.addMediaItems(0, stations.subList(0, newIndex))
        exoPlayer.addMediaItems(stations.subList(newIndex + 1, stations.size))

        if (station.mediaMetadata.title?.toString() != current.mediaMetadata.title?.toString()) {
            // Новое название: звук не прерывается, название песни сохраняем
            exoPlayer.replaceMediaItem(
                newIndex,
                station.withNowPlaying(current.mediaMetadata.nowPlayingTitle)
            )
        }
    }

    // Какой плейлист слушали в прошлый раз.
    // Раньше у своих станций был тот же код, что у Малайзии ("MY"). Если записан он, смотрим на последнюю станцию:
    // её адрес есть среди своих станций - значит, слушали их, нет - Малайзию
    private suspend fun getLastPlayedCountryCode(): String {
        val countryCode = mainRadioStationRepository.getLastUsedRadioStationCountryCode()
        if (countryCode != OLD_MY_STATIONS_COUNTRY_CODE) return countryCode
        val lastStationUrl = mainRadioStationRepository.getLastUsedRadioStationUrl()
        val isMyStation = myStationRepository.findStationUuidByUrl(lastStationUrl) != null
        return if (isMyStation) MY_STATIONS_COUNTRY_CODE else countryCode
    }

    override fun onCreate() {
        super.onCreate()

        // Загружаем плейлист, который слушали в прошлый раз (при первом запуске - страну телефона, см. fetchDefaultPlaylist).
        // Ошибки загрузки обрабатывает RadioPlaylistSource, а непредвиденные исключения - serviceExceptionHandler
        // (раньше здесь были catch SocketTimeoutException / IOException, которые не могли сработать)
        serviceScope.launch {
            val lastPlayedCountryCode = getLastPlayedCountryCode()
            Log.d(TAG, "Узнаём последний используемый код страны - $lastPlayedCountryCode")

            when {
                lastPlayedCountryCode.endsWith(FAVOURITES_COUNTRY_CODE_SUFFIX, true) ->
                    radioPlaylistSource.fetchFavouriteMediaData()

                // Это не страна, а плейлист своих станций: он в базе, на сервере искать нечего
                lastPlayedCountryCode == MY_STATIONS_COUNTRY_CODE -> {
                    radioPlaylistSource.fetchMyStationsMediaData()
                    // Пользователь удалил все свои станции - плейлист оказался бы пустым, и плеер внизу экрана
                    // остался бы без станций. В этом случае показываем плейлист по умолчанию
                    if (radioPlaylistSource.radioStations.isEmpty()) fetchDefaultPlaylist()
                }

                lastPlayedCountryCode.isNotBlank() && lastPlayedCountryCode != "null" ->
                    radioPlaylistSource.fetchMediaData(lastPlayedCountryCode)

                // Первый запуск: ещё ничего не слушали
                else -> fetchDefaultPlaylist()
            }
            // Ничего не скачалось (обычно - первый запуск без интернета, когда сохранённых списков ещё нет).
            // Раньше плеер так и оставался пустым: на карте висела "Загрузка плейлиста", хотя её никто не вёл
            if (radioPlaylistSource.radioStations.isEmpty()) retryDefaultPlaylistWhenOnline()
        }

        // Pending intent for opening our activity when we click on notification
        val openActivityIntent = packageManager?.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        val sessionCallback = MusicLibrarySessionCallback(
            radioPlaylistSource = radioPlaylistSource,
            serviceScope = serviceScope,
            player = exoPlayer,
            getLastUsedRadioStationUrl = { mainRadioStationRepository.getLastUsedRadioStationUrl() },
            onNetworkError = {
                // Where we will set the NETWORK_ERROR, so that we can catch it in MusicServiceConnection
                mediaLibrarySession.broadcastCustomCommand(
                    MusicLibrarySessionCallback.NETWORK_ERROR_COMMAND,
                    Bundle.EMPTY
                )
            }
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, exoPlayer, sessionCallback)
            .apply { openActivityIntent?.let { setSessionActivity(it) } }
            .build()

        // Уведомление плеера: наш канал, id и значок. Название станции, страна и картинка берутся из MediaMetadata станции
        // (RadioPlaylistSource.toRadioStationMediaItem)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(NOTIFICATION_CHANNEL_ID)
                .setChannelName(R.string.notification_channel_name)
                .setNotificationId(NOTIFICATION_ID)
                .build()
                .apply { setSmallIcon(R.drawable.ic_music_note_orange) }
        )
        // Не показывать уведомление, пока плеер не подготовлен (радио ещё не включали или его остановили по таймауту паузы)
        setShowNotificationForIdlePlayer(MediaSessionService.SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        // На паузе держим сервис в foreground, пока не сработает наш таймаут (см. pauseTimeoutListener)
        setForegroundServiceTimeoutMs(PAUSED_NOTIFICATION_TIMEOUT + 10_000L)

        // Скачан новый плейлист - экран (MusicServiceConnection) запросит список станций заново.
        // Раньше - LiveData с observeForever, которую нужно было не забыть отписать в onDestroy; корутина serviceScope отменится сама
        serviceScope.launch {
            radioPlaylistSource.playlistChanged.collect {
                updateMyStationsInPlayer()
                mediaLibrarySession.notifyChildrenChanged(
                    MEDIA_ROOT_ID,
                    radioPlaylistSource.radioStations.size,
                    null
                )
            }
        }

        // Прогресс загрузки плейлиста и ошибку сервера экран получает напрямую из PlaylistDownloadStatus (раньше сервис пересылал их бродкастами)

        musicPlayerEventListener = MusicPlayerEventListener(this)
        exoPlayer.addListener(musicPlayerEventListener)
        exoPlayer.addListener(pauseTimeoutListener)
        exoPlayer.addListener(stationButtonsListener)

        // Название песни, которое присылает станция, - в уведомление и на экран (см. NowPlayingListener)
        nowPlayingListener = NowPlayingListener(exoPlayer)
        exoPlayer.addListener(nowPlayingListener)

    }

    // Запущенный сервис будет работать пока у него не вызван stopSelf().
    // Передавать данные в сервис можно так же с помощью startService(intent),
    // новый сервис запускаться при этом не будет, а у запущенного сервиса будет вызван onStartCommand.

    // Плейлист по умолчанию: страна телефона (по сотовой сети, SIM-карте или региону - см. getHomeCountryCode).
    // Если её список не скачался (например, провайдер обрывает соединение с сервером) и сохранённого нет,
    // берём Антарктиду: её список маленький (~14 КБ) и проходит даже там, где большие списки обрываются.
    // Раньше Антарктида была всегда
    private suspend fun fetchDefaultPlaylist() {
        val homeCountryCode = mainRadioStationRepository.getHomeCountryCode()
        Log.d(TAG, "Плейлист по умолчанию - страна телефона $homeCountryCode")
        radioPlaylistSource.fetchMediaData(homeCountryCode)
        if (radioPlaylistSource.radioStations.isEmpty() && homeCountryCode != DEFAULT_COUNTRY_CODE) {
            radioPlaylistSource.fetchMediaData(DEFAULT_COUNTRY_CODE)
        }
    }

    private fun isPlayingOrStarting(): Boolean =
        exoPlayer.playWhenReady &&
                (exoPlayer.playbackState == Player.STATE_BUFFERING || exoPlayer.playbackState == Player.STATE_READY)

    // Сессия для подключающихся контроллеров (экран приложения, уведомление, наушники)
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession =
        mediaLibrarySession

    // Приложение закрыли (смахнули из недавних).
    // Радио играет - продолжаем играть, уведомление остаётся (на паузе оно уберётся само через PAUSED_NOTIFICATION_TIMEOUT).
    // Радио не играет - останавливаем плеер (media3 убирает уведомление) и завершаем сервис
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isPlaybackOngoing() && isPlayingOrStarting()) return
        exoPlayer.stop()
        pauseAllPlayersAndStopSelf()
    }

    // Ждём интернет и скачиваем плейлист по умолчанию ещё раз. NetworkCallback.onAvailable система вызывает, когда сеть
    // появилась (и сразу, если она уже есть). Подписка одна на весь сервис: networkCallback != null - уже ждём
    private fun retryDefaultPlaylistWhenOnline() {
        if (networkCallback != null) return
        val connectivityManager = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // onAvailable приходит в фоновом потоке - переходим в serviceScope (главный поток сервиса)
                serviceScope.launch {
                    // Повтор уже идёт (сеть "появилась" дважды) или пользователь сам выбрал страну - не мешаем
                    if (retryJob?.isActive == true || radioPlaylistSource.radioStations.isNotEmpty()) return@launch
                    retryJob = launch {
                        Log.d(TAG, "Появилась сеть - ещё раз скачиваем плейлист по умолчанию")
                        fetchDefaultPlaylist()
                        if (radioPlaylistSource.radioStations.isNotEmpty()) stopWaitingForNetwork()
                    }
                }
            }
        }
        val request =
            NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
        connectivityManager.registerNetworkCallback(request, callback)
        networkCallback = callback
    }

    private fun stopWaitingForNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
    }

    override fun onDestroy() {
        Log.d(TAG, "MUSIC SERVICE IS DESTROYED -> вызван метод onDestroy()")

        stopWaitingForNetwork()
        serviceScope.cancel()

        exoPlayer.removeListener(musicPlayerEventListener)
        exoPlayer.removeListener(pauseTimeoutListener)
        exoPlayer.removeListener(stationButtonsListener)
        exoPlayer.removeListener(nowPlayingListener)
        mediaLibrarySession.release()
        exoPlayer.release()

        super.onDestroy()
    }

}