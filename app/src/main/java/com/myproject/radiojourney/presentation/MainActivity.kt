package com.myproject.radiojourney.presentation

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.snackbar.Snackbar
import com.myproject.radiojourney.R
import com.myproject.radiojourney.databinding.ActivityMainBinding
import com.myproject.radiojourney.other.Constants
import com.myproject.radiojourney.other.Constants.MESSAGE_WITH_BUTTON_MS
import com.myproject.radiojourney.presentation.common.InfoDialog
import com.myproject.radiojourney.presentation.common.bottomMessage
import com.myproject.radiojourney.presentation.common.collectWhenStarted
import com.myproject.radiojourney.presentation.common.fallbackStationListMessage
import com.myproject.radiojourney.presentation.common.isInternetAvailable
import com.myproject.radiojourney.presentation.common.navigateSafely
import com.myproject.radiojourney.presentation.content.homeRadio.HomeRadioFragmentDirections
import com.myproject.radiojourney.presentation.content.radioStationList.adapter.SwipeRadioStationAdapter
import com.myproject.radiojourney.presentation.model.RadioStationPresentation
import com.myproject.radiojourney.utils.ageSignals.AgeSignalsChecker
import com.myproject.radiojourney.utils.exoplayer.PlaybackStateInfo
import com.myproject.radiojourney.utils.extension.startStationIndex
import dagger.hilt.android.AndroidEntryPoint

/**
 * Единственная Activity приложения: держит экраны навигации и плеер внизу экрана.
 *
 * Экраны (карта, списки станций, "О программе") - фрагменты одного графа навигации (res/navigation/app_navigation.xml),
 * а нижняя панель плеера принадлежит Activity, поэтому она видна на всех экранах и не пересоздаётся при переходах.
 * Станции в панели листаются свайпом (ViewPager2 + SwipeRadioStationAdapter), звезда добавляет станцию в избранное,
 * клик по названию открывает текущий плейлист.
 *
 * Что ещё делает этот класс:
 * - выбирает стартовый экран (первый запуск или сразу карта) по данным MainViewModel;
 * - показывает полосы загрузки, диалоги и сообщения, о которых просит MainViewModel;
 * - держит панель плеера и содержимое в согласии с плеером: какая станция играет, какой плейлист загружен (см. onPlaylistChanged);
 * - рисует фон под строкой состояния и панелью навигации (edge-to-edge, см. applySystemBarInsets).
 *
 * Логики радио здесь нет: за неё отвечают MainViewModel и сервис плеера (utils/exoplayer/MusicService)
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    companion object {
        private const val TAG = "MainActivity"
    }

    // VIEW BINDING -> 1. Объявляем переменную. This property is only valid between onCreateView and onDestroyView
    private var binding: ActivityMainBinding? = null

    private val mainViewModel by viewModels<MainViewModel>() // Такую же view model мы зарегистрировали в homeFragment. Основная ViewModel, для общения с плейером в bottom bar

    // Variable for currently playing song
    private var curPlayingRadioStation: RadioStationPresentation? = null

    // Пользователь сейчас листает станции пальцем (см. onPageScrollStateChanged)
    private var isUserSwiping = false

    // Плеер сменил станцию, пока пользователь листал: покажем её, когда страница остановится (см. showStationPage)
    private var isStationPagePostponed = false
    private var playbackState: PlaybackStateInfo? = null

    private var mOnPageChangeCallback: ViewPager2.OnPageChangeCallback? = null
    private val swipeRadioStationAdapter = SwipeRadioStationAdapter()

    private lateinit var infoDialog: InfoDialog
    private lateinit var navController: NavController

    // Действия, которые ждут, пока плейлист появится в ViewPager (см. whenPlaylistReady)
    private val pendingWhenPlaylistReady = mutableListOf<() -> Unit>()

    // Граф навигации уже задан (см. onCreate)
    private var isNavGraphSet = false

    // Версия плейлиста, которая уже показана в ViewPager (см. onPlaylistChanged)
    private var shownPlaylistVersion = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // VIEW BINDING -> 2. Инициализация
        binding = ActivityMainBinding.inflate(layoutInflater)
        val view: View = binding!!.root
        setContentView(view)
        applySystemBarInsets(view)

        // Возрастной сигнал Google Play - только где его требует закон, и только при запуске,
        // а не при каждом пересоздании экрана (поворот, смена темы): тогда savedInstanceState не null
        if (savedInstanceState == null) AgeSignalsChecker.checkOnLaunch(this)

        // Навигация. Условная навигация по рекомендации developer.android.com: стартовый экран выбирается до его создания.
        // Раньше первый экран открывался всегда, а уже в его onCreate выполнялся переход на карту (BaseAuthFragmentAbstract)
        val navHostFragment =
            supportFragmentManager.findFragmentById(R.id.navHostFragment) as NavHostFragment
        navController = navHostFragment.navController
        // Стартовый экран зависит от того, входил ли пользователь раньше. Значение хранится в DataStore и читается
        // с диска в фоновом потоке, поэтому граф навигации задаётся, как только придёт ответ (обычно в тот же кадр).
        // Раньше это значение читалось из SharedPreferences прямо здесь и блокировало главный поток
        collectWhenStarted(mainViewModel.startDestinationId) { startDestinationId ->
            // null - значение ещё не прочитано. Граф задаём один раз: второй setGraph сбросил бы открытые экраны
            if (startDestinationId == null || isNavGraphSet) return@collectWhenStarted
            isNavGraphSet = true

            val navGraph = navController.navInflater.inflate(R.navigation.app_navigation)
                .apply { setStartDestination(startDestinationId) }
            // При пересоздании Activity NavController сам восстановит открытые экраны поверх этого графа
            navController.setGraph(navGraph, null)
        }

        binding?.imageStar?.setImageResource(R.drawable.ic_baseline_star_border_24_orange)

        mOnPageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {

                // Тестово добавляю это сюда тоже, т.к. прогресс не всегда убирается - 2
                // Favorite star
                if (swipeRadioStationAdapter.radioStationList.isNotEmpty()) {
                    checkFavoriteStarIfCountryCodeIsRight(
                        mainViewModel.curPlayingSong.value?.mediaMetadata?.subtitle.toString(),
                        swipeRadioStationAdapter.radioStationList[0].countryCode
                    )
                }

                super.onPageScrolled(position, positionOffset, positionOffsetPixels)
            }

            // Страницу листает пользователь (а не программа через setCurrentItem): состояние DRAGGING бывает только у пальца.
            // Порядок событий при свайпе: DRAGGING -> SETTLING -> onPageSelected -> IDLE
            override fun onPageScrollStateChanged(state: Int) {
                super.onPageScrollStateChanged(state)
                when (state) {
                    ViewPager2.SCROLL_STATE_DRAGGING -> isUserSwiping = true
                    ViewPager2.SCROLL_STATE_IDLE -> {
                        isUserSwiping = false
                        if (isStationPagePostponed) binding?.vpSong?.post { showPostponedStationPage() }
                    }
                }
            }

            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                // Пользователь долистал до другой станции - плеер включит её, возвращаться на прежнюю не нужно
                if (isUserSwiping) isStationPagePostponed = false

                // getOrNull: при смене плейлиста позиция может быть из старого, более длинного списка (раньше - IndexOutOfBoundsException)
                val station = swipeRadioStationAdapter.radioStationList.getOrNull(position)
                if (station != null) {
                    curPlayingRadioStation = station

                    // Командуем плейеру, только если станцию пролистал пользователь.
                    // Раньше плейер включал станцию при любой смене страницы, в том числе когда её переключала сама программа
                    // (switchViewPagerToCurrentSong - "покажи станцию, которая в плейере"). Получалась петля: плейер ещё не успел
                    // сообщить о новой станции -> экран возвращал страницу на старую -> onPageSelected включал старую станцию ->
                    // экран переключал на новую -> ... Станция в плейере и в уведомлении мигала, свайп не работал,
                    // а буферизация всё время начиналась заново, поэтому звука не было. Петля останавливалась, только когда
                    // экран уходил в фон (collectWhenStarted переставал получать события) - тогда станция наконец начинала играть.
                    // Сразу после запуска приложения (isNotJustLaunched == false) свайп только выбирает станцию, включит её кнопка play
                    if (isUserSwiping && mainViewModel.isNotJustLaunched.value) {
                        Log.d(
                            TAG,
                            "PLAYLIST_UPDATE: 4.$TAG. onPageSelected() - пользователь выбрал свайпом ${station.stationName}"
                        )
                        mainViewModel.playOrToggleSong(station)
                    }
                }

                // Тестово добавляю это сюда тоже, т.к. прогресс не всегда убирается
                // Favorite star
                if (swipeRadioStationAdapter.radioStationList.isNotEmpty()) {
                    checkFavoriteStarIfCountryCodeIsRight(
                        mainViewModel.curPlayingSong.value?.mediaMetadata?.subtitle.toString(),
                        swipeRadioStationAdapter.radioStationList[0].countryCode
                    )
                }

            }
        }

        infoDialog = InfoDialog(
            this,
            R.layout.layout_please_wait_dialog,
            R.id.title_pleaseWait,
            R.id.text_pleaseWait
        )

        // Разрешение на уведомления (POST_NOTIFICATIONS) здесь больше не запрашивается. Уведомление плеера - это уведомление
        // медиасессии (media3), а Android 13+ показывает такие уведомления и без этого разрешения (проверено на эмуляторе
        // с Android 17: разрешение не выдано, а уведомление с кнопками есть). Других уведомлений у приложения нет.
        // Раньше окно "Зачем нужны уведомления" появлялось сразу при запуске, поверх первого экрана, и путало:
        // его "Не сейчас" принимали за отказ от местоположения

        // COUNTRY LIST MARKERS ON MAP -> 1. Список стран загружается в MainViewModel (WorkManager, CountryCacheWorker) - один раз за запуск приложения

        initListeners()
        subscribeToObservers()

    }

    private fun initListeners() {
        // To detect if it is swiped
        mOnPageChangeCallback?.let {
            binding?.vpSong?.registerOnPageChangeCallback(it)
        }

        // Click listener (on play image)
        binding?.ivPlayPause?.setOnClickListener {

            // Проверяем подключение к интернету
            if (!isInternetAvailable()) {
                // Диалоговое окно при отсутствии интернета
                infoDialog.show(
                    R.string.dialogInternetTrouble_title,
                    R.string.dialogInternetTrouble_text3
                )
            }

            curPlayingRadioStation?.let {
                mainViewModel.playOrToggleSong(it, true) // true, because now we want to autoplay
                mainViewModel.notJustLaunchedEnableAutoplay()
            }
        }

        // При нажатии на плейер, открывается список радиостанций в текущем плейлисте
        swipeRadioStationAdapter.setItemClickListener {
            navController.navigateSafely(HomeRadioFragmentDirections.actionHomeRadioFragmentToCurrentPlaylistFragment())
        }

        // Долгое нажатие на плеер скопировало название песни - сохраняем её в "Мои песни"
        swipeRadioStationAdapter.onSongCopied =
            { title, stationName -> mainViewModel.saveSong(title, stationName) }

        // Let's add a listener to our NavController to hide BottomBar when we are on the first page, where we are cashing
        navController
            .addOnDestinationChangedListener { _, destination, _ ->
                when (destination.id) {
                    R.id.firstScreenLoadingFragment -> hideBottomBar()
                    R.id.homeRadioFragment -> showBottomBar()
                    else -> showBottomBar()
                }
            }

        binding?.imageStar?.setOnClickListener {
            val radioStationPosition = binding?.vpSong?.currentItem ?: return@setOnClickListener
            // getOrNull, а не [index]: сразу после смены плейлиста на более короткий ViewPager ещё может стоять
            // на позиции из старого списка (такое падение уже было, см. "Index: 14, Size: 4" ниже)
            swipeRadioStationAdapter.radioStationList.getOrNull(radioStationPosition)?.let {
                mainViewModel.checkIsStationInFavouritesAndChangeTheStar(it)
            }
        }
    }

    private fun switchViewPagerToCurrentSong(mediaId: String, countryCode: String) {
        val curPlayingMediaId = mainViewModel.curPlayingSong.value?.mediaId
        if (mediaId != curPlayingMediaId) return

        Log.d(
            TAG,
            "PLAYLIST_UPDATE: 4.$TAG, switchViewPagerToCurrentSong() вызван"
        )
        var radioStationNeedToFind: RadioStationPresentation? = null

        if (swipeRadioStationAdapter.radioStationList.isNotEmpty()) {
            swipeRadioStationAdapter.radioStationList.forEach {
                if (it.stationuuid == mediaId) {
                    radioStationNeedToFind = it
                }
            }
        }

        radioStationNeedToFind?.let {
            val newItemIndex =
                swipeRadioStationAdapter.radioStationList.indexOf(radioStationNeedToFind) // looking for the index of that song

            // That function will return -1 if the song doesn't exist, so we must check:
            if (newItemIndex != -1) {

                binding?.vpSong?.doOnLayout {
                    Log.d(
                        TAG,
                        "PLAYLIST_UPDATE: 4.$TAG, switchViewPagerToCurrentSong(). Обновляем наш vpSong, newItemIndex = $newItemIndex"
                    )
                    showStationPage(newItemIndex)
                }

                curPlayingRadioStation =
                    radioStationNeedToFind // we also update our curPlayingRadioStation
            }

        }
    }

    /**
     * Показать в нижнем плеере страницу станции, которая в плеере. Во время свайпа страницу не трогаем:
     * - пока страницу держит палец, её нельзя выдёргивать из-под него. Палец уже отпустили, и страница доезжает
     *   до этой же станции - сразу ставим её на место: пока она едет, следующий быстрый свайп мог бы пропасть;
     * - другая - значит, пользователь листает быстрее, чем плеер переключает станции, и это сообщение о предыдущей.
     *   Раньше страница возвращалась на неё, и при быстром листании включалась не та станция, до которой долистали.
     *   Если же пользователь в итоге никуда не перелистнул, покажем станцию, когда страница остановится
     */
    private fun showStationPage(position: Int) {
        val vpSong = binding?.vpSong ?: return
        when {
            vpSong.currentItem == position -> {
                isStationPagePostponed = false
                if (vpSong.scrollState == ViewPager2.SCROLL_STATE_SETTLING) vpSong.setCurrentItem(
                    position,
                    false
                )
            }

            isUserSwiping -> isStationPagePostponed = true
            else -> vpSong.setCurrentItem(position, false)
        }
    }

    private fun showPostponedStationPage() {
        if (!isStationPagePostponed || isUserSwiping) return
        isStationPagePostponed = false
        mainViewModel.curPlayingSong.value?.let {
            switchViewPagerToCurrentSong(it.mediaId, it.mediaMetadata.subtitle.toString())
        }
    }

    private fun subscribeToObservers() {
        // Полоса загрузки плейлиста: 0..70% - обработка станций (дальше 85% и 95% ставятся ниже, когда список показан и станция выбрана).
        // Раньше прогресс приходил бродкастом из MusicService
        collectWhenStarted(mainViewModel.playlistDownloadProgress) { percent ->
            binding?.progressBarHorizontalDp?.progress = 70 * percent / 100
        }

        // Не удалось скачать плейлист (раньше - LocalBroadcastManager из MusicService). Текст зависит от причины
        // Плейлист собран из запасного списка: сохранённого при прошлом скачивании или только самых популярных станций
        collectWhenStarted(mainViewModel.fallbackPlaylistUsed) { list ->
            val message =
                fallbackStationListMessage(list.savedAt, list.isOnlyPopular, list.stations.size)
                    ?: return@collectWhenStarted
            binding?.let { it.rootLayout.bottomMessage(message, Snackbar.LENGTH_LONG).show() }
        }

        collectWhenStarted(mainViewModel.serverIsDown) { reason ->
            // На первом экране плейлист по умолчанию скачивается заранее, пока пользователь читает приветствие.
            // Если он не скачался, второе окно поверх окна первого экрана ("нет интернета") только мешает:
            // сервис сам повторит загрузку, когда появится сеть (MusicService.retryDefaultPlaylistWhenOnline)
            if (navController.currentDestination?.id == R.id.firstScreenLoadingFragment) return@collectWhenStarted
            infoDialog.showServerError(reason)
            mainViewModel.hideProgressAndSetClickable(true)
        }

        // Плейлист плеера: заполняем ViewPager2 и выбираем станцию
        collectWhenStarted(mainViewModel.playlist) { playlist ->
            if (playlist != null) onPlaylistChanged(playlist) // null - плейлист ещё не загружен
        }

        // Every time we have new info about currently playing song (when the song switches)
        collectWhenStarted(mainViewModel.curPlayingSong) { curPlayingSong ->
            if (curPlayingSong == null) return@collectWhenStarted

            whenPlaylistReady {
                // Полоса прогресса: станция выбрана
                binding?.progressBarHorizontalDp?.progress = 95

                val countryCode = curPlayingSong.mediaMetadata.subtitle.toString()
                switchViewPagerToCurrentSong(curPlayingSong.mediaId, countryCode)

                // Favorite star. Если список радиостанций не пуст и код страны одинаковый в vpSong и плейере, скроется прогресс
                if (swipeRadioStationAdapter.radioStationList.isNotEmpty()) {
                    checkFavoriteStarIfCountryCodeIsRight(
                        countryCode,
                        swipeRadioStationAdapter.radioStationList[0].countryCode
                    )
                }
            }
        }

        // Название песни, которое присылает станция в плеере: вторая строка на странице станции (см. SwipeRadioStationAdapter.setNowPlaying)
        collectWhenStarted(mainViewModel.nowPlaying) { nowPlaying ->
            swipeRadioStationAdapter.setNowPlaying(nowPlaying?.stationKey, nowPlaying?.title)
        }

        // Песня скопирована и сохранена (или не сохранилась)
        collectWhenStarted(mainViewModel.songSaved) { isSaved -> showSongSavedMessage(isSaved) }

        // Выбрали станцию, которая уже в плеере: curPlayingSong об этом не сообщит (станция та же), а нижний плеер
        // мог показывать другую - возвращаем его на играющую (подробнее - MainViewModel.showPlayingStationInPager)
        collectWhenStarted(mainViewModel.showPlayingStationInPager) { radioStation ->
            whenPlaylistReady {
                switchViewPagerToCurrentSong(radioStation.stationuuid, radioStation.countryCode)
            }
        }

        // Will be called everytime the playback changes (pause the player, play a song etc.) -> change our image
        collectWhenStarted(mainViewModel.playbackState) { state ->
            playbackState = state
            binding?.ivPlayPause?.setImageResource(
                if (state?.isPlaying == true) R.drawable.ic_pause_orange else R.drawable.ic_play_arrow_orange
            )

            // "Connecting to radio station" прячем, как только плейер после её показа начал играть или сообщил об ошибке
            // (ошибка - это тот же момент, когда сервис показывает toast). Ждать смены метаданных нельзя:
            // при повторном выборе той же станции (например, после ошибки) метаданные не меняются, и полоса висела до таймаута
            val connectingShownAt = mainViewModel.connectingProgressShownAt
            if (connectingShownAt != null && state != null && state.updateTime >= connectingShownAt &&
                (state.isActuallyPlaying || state.hasError)
            ) {
                mainViewModel.hideProgressAndSetClickable()
            }
        }

        // Ошибки подключения к сервису, сети и прочие: сообщение, убираем прогресс и делаем кнопки снова кликабельными.
        // Раньше - три одинаковых наблюдателя LiveData с классом Event
        collectWhenStarted(mainViewModel.errorMessages) { messageRes ->
            Log.d(TAG, "Error: ${getString(messageRes)}")
            binding?.let { nonNullBinding ->
                nonNullBinding.rootLayout.bottomMessage(getString(messageRes), Snackbar.LENGTH_LONG)
                    .show()
            }
            mainViewModel.hideProgressAndSetClickable()
        }

        // Favourites: звезда нажата где угодно (в плейере, списке избранного).
        // Звезду в плейере меняем, только если показана именно эта станция. Признак в плейлисте обновляет MainViewModel
        collectWhenStarted(mainViewModel.favouriteChanges) { change ->
            val shownStation = swipeRadioStationAdapter.radioStationList.getOrNull(
                binding?.vpSong?.currentItem ?: -1
            )
            if (shownStation?.stationuuid == change.station.stationuuid) {
                binding?.imageStar?.setImageResource(
                    if (change.isFavourite) R.drawable.ic_baseline_star_24_orange else R.drawable.ic_baseline_star_border_24_orange
                )
            }
        }

        // Полоса загрузки поверх плейера. Раньше - три LiveData (setNonClickableDp, setNonClickableCRSt, setClickable)
        collectWhenStarted(mainViewModel.loadingState) { loadingState ->
            val isLoading = loadingState != MainViewModel.LoadingState.NONE
            swipeRadioStationAdapter.isClickableRecyclerView = !isLoading
            binding?.frameLayoutDp?.isVisible = isLoading
            binding?.text1Dp?.isVisible = isLoading
            binding?.progressBarHorizontalDp?.isVisible = isLoading
            when (loadingState) {
                MainViewModel.LoadingState.DOWNLOADING_PLAYLIST -> binding?.text1Dp?.text =
                    getString(R.string.downloading_playlist)

                MainViewModel.LoadingState.CONNECTING_STATION -> binding?.text1Dp?.text =
                    getString(R.string.downloading_radio_station)

                MainViewModel.LoadingState.NONE -> Unit
            }
        }
    }

    // "Песня скопирована и сохранена" с кнопкой "Открыть": так о списке "Мои песни" узнают в тот момент, когда он нужен
    private fun showSongSavedMessage(isSaved: Boolean) {
        val rootLayout = binding?.rootLayout ?: return
        val message = if (isSaved) R.string.mySongs_saved else R.string.mySongs_error
        val snackbar = rootLayout.bottomMessage(getString(message), MESSAGE_WITH_BUTTON_MS)
        // С Android 13 после копирования система показывает внизу слева своё окошко со скопированным текстом, и оно
        // закрывало бы половину нашего сообщения. Поэтому поднимаем сообщение ещё выше, над ним
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            snackbar.view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin =
                    resources.getDimensionPixelSize(R.dimen.snackbar_aboveClipboardMargin)
            }
        }
        // Список уже открыт - новая песня и так появится в нём сверху
        if (isSaved && navController.currentDestination?.id != R.id.mySongsFragment) {
            snackbar.setAction(R.string.mySongs_open) { navController.navigateSafely(R.id.action_global_mySongsFragment) }
        }
        snackbar.show()
    }

    private fun onPlaylistChanged(playlist: MainViewModel.Playlist) {
        val radioStations = playlist.stations

        // Та же версия плейлиста - у станции изменился только признак избранного (MainViewModel.notifyFavouriteChanged),
        // или экран снова стал видимым. Обновляем список в адаптере, но станцию не переключаем
        if (playlist.version == shownPlaylistVersion) {
            swipeRadioStationAdapter.radioStationList = radioStations
            return
        }
        shownPlaylistVersion = playlist.version

        if (radioStations.isEmpty()) {
            // Плейлист пуст (например, в "Моих радиостанциях" ещё ничего нет): показывать в плеере нечего,
            // но и полосу загрузки держать незачем - иначе она висела бы до таймаута
            mainViewModel.hideProgressAndSetClickable()
        }

        if (radioStations.isNotEmpty()) {
            // Всё, что ниже, выполняем только после того, как адаптер применит новый список.
            // Раньше onPageSelected(0) вызывался сразу после присваивания radioStationList, но AsyncListDiffer
            // ещё возвращал СТАРЫЙ список -> playOrToggleSong() получал первую станцию старого плейлиста,
            // считал её "той же самой" и новую станцию не включал
            swipeRadioStationAdapter.submitRadioStationList(radioStations) {
                binding?.vpSong?.adapter = swipeRadioStationAdapter

                // Станцию из этого плейлиста уже попросили включить (выбрали в списке избранного или страны), но плейер
                // мог ещё не успеть на неё переключиться - тогда открываемся на ней, а не на самой популярной
                val requestedStation = mainViewModel.requestedStation
                val requestedIndex = radioStations.indexOfFirst {
                    it.stationuuid == requestedStation?.stationuuid && it.countryCode == requestedStation.countryCode
                }
                // !!! Новый плейлист начинаем не с первой по алфавиту станции (во многих странах это одни и те же
                // станции вроде ".Quran" или "# TOP 100 ..."), а с самой популярной.
                // Но если в плеере уже станция из этого же плейлиста (например, Activity пересоздана при смене темы),
                // остаёмся на ней. Раньше ViewPager в этом случае уходил на самую популярную станцию
                // и переключал на неё плеер, если радио было на паузе
                val curPlayingSong = mainViewModel.curPlayingSong.value
                val curPlayingIndex = radioStations.indexOfFirst {
                    it.stationuuid == curPlayingSong?.mediaId &&
                            it.countryCode == curPlayingSong.mediaMetadata.subtitle.toString()
                }
                val knownIndex = if (requestedIndex != -1) requestedIndex else curPlayingIndex
                val startPosition =
                    if (knownIndex != -1) knownIndex else radioStations.startStationIndex()
                val vpSong = binding?.vpSong
                if (vpSong != null && vpSong.currentItem != startPosition) {
                    vpSong.setCurrentItem(
                        startPosition,
                        false
                    ) // ViewPager сам вызовет onPageSelected(startPosition)
                } else {
                    // Страница уже на этой позиции - onPageSelected не придёт, а он запоминает станцию для кнопки play
                    mOnPageChangeCallback?.onPageSelected(startPosition)
                }

                // Раньше станцию нового плейлиста включал onPageSelected. Теперь он включает только то, что пролистал пользователь,
                // поэтому включаем здесь - и только если ни одна станция этого плейлиста ещё не выбрана
                // (например, на карте выбрали страну). Сразу после запуска приложения ничего сами не включаем
                if (knownIndex == -1 && mainViewModel.isNotJustLaunched.value) {
                    mainViewModel.playOrToggleSong(radioStations[startPosition])
                }

                // Полоса прогресса: список показан
                binding?.progressBarHorizontalDp?.progress = 85

                updateStarVisibility()

                // Если не включать плейер, а просто листать от списка к списку, onPageScrolled перестаёт вызываться на четвёртый раз
                // и звезда перестаёт меняться (избранное/не избранное). Поэтому на всякий случай вызываю его дополнительно
                mOnPageChangeCallback?.onPageScrolled(0, 0.0f, 0)

                // Возвращаем ViewPager на станцию, которая сейчас в плейере. Берём её из метаданных, а не из curPlayingRadioStation:
                // onPageSelected выше уже записал туда станцию списка
                if (curPlayingSong != null) {
                    switchViewPagerToCurrentSong(
                        curPlayingSong.mediaId,
                        curPlayingSong.mediaMetadata.subtitle.toString()
                    )
                }
            }
        }

        mainViewModel.stateInitialized()
        runPendingWhenPlaylistReady()
    }

    // Начиная с targetSdk 35, на Android 15+ окно всегда рисуется под строкой состояния и панелью навигации (edge-to-edge),
    // а цвет строки состояния из темы (android:statusBarColor) не применяется: заголовок заходил под часы,
    // а плеер внизу - под полоску жестов. Добавляем отступы на размер системных панелей и сами рисуем
    // оранжевый фон под строкой состояния и панелью навигации. На старых версиях Android отступы равны 0,
    // а цвета панелей берутся из темы (android:statusBarColor, android:navigationBarColor)
    private fun applySystemBarInsets(rootView: View) {
        val barColor = ContextCompat.getColor(this, R.color.orange)
        val backgroundColor = ContextCompat.getColor(this, R.color.background)

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )

            // Фон: тёмный фон приложения, а по краям, под системными панелями, - оранжевые полосы.
            // Сверху строка состояния, снизу панель навигации. Слева и справа - тоже она (и вырез камеры),
            // если телефон повернули и кнопки навигации оказались сбоку
            v.background = LayerDrawable(
                arrayOf(
                    backgroundColor,
                    barColor,
                    barColor,
                    barColor,
                    barColor
                ).map { ColorDrawable(it) }.toTypedArray()
            ).apply {
                setLayerGravity(1, Gravity.TOP or Gravity.FILL_HORIZONTAL)
                setLayerHeight(1, bars.top)
                setLayerGravity(2, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                setLayerHeight(2, bars.bottom)
                setLayerGravity(3, Gravity.START or Gravity.FILL_VERTICAL)
                setLayerWidth(3, bars.left)
                setLayerGravity(4, Gravity.END or Gravity.FILL_VERTICAL)
                setLayerWidth(4, bars.right)
            }
            WindowInsetsCompat.CONSUMED
        }

        // На Android 10+ система кладёт под кнопки навигации ("назад / домой / приложения") полупрозрачную подложку,
        // чтобы кнопки были видны на любом фоне. На светлой теме телефона она белая - из-за неё полоса и была белой.
        // Наш фон оранжевый и однотонный, кнопки на нём видны и так, поэтому подложку отключаем
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        // Светлые значки на оранжевых строке состояния и панели навигации
        WindowCompat.getInsetsController(window, rootView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun checkFavoriteStarIfCountryCodeIsRight(
        countryCodeInExoplayer: String,
        countryCodeInVp: String
    ) {
        Log.d(
            TAG,
            "1. FAV_STAR: Radio station list is not empty = ${swipeRadioStationAdapter.radioStationList.isNotEmpty()}. Countrycode in exoplayer = $countryCodeInExoplayer. Countrycode in vp = $countryCodeInVp"
        )

        if (swipeRadioStationAdapter.radioStationList.isNotEmpty()) {

            if ((countryCodeInExoplayer.endsWith("_FAV", true)
                        && countryCodeInVp.endsWith("_FAV", true))
                || countryCodeInExoplayer == countryCodeInVp
            ) {

                Log.d(
                    TAG,
                    "2. FAV_STAR: Entered to check favorite star and hide progress"
                )

                val currentRadioStationPosition = binding?.vpSong?.currentItem

                currentRadioStationPosition?.let { position ->
                    // java.lang.IndexOutOfBoundsException: Index: 14, Size: 4
                    if (position < swipeRadioStationAdapter.radioStationList.size) {
                        Log.d(
                            TAG,
                            "2. FAV_STAR: Checking favorite star and hiding progress"
                        )

                        val currentStation = swipeRadioStationAdapter.radioStationList[position]
                        val isStationInFavourite = currentStation.isStationInFavourite

                        Log.d(
                            TAG, "2. FAV_STAR: isStationInFavourite = $isStationInFavourite"
                        )
                        if (isStationInFavourite) {
                            binding?.imageStar?.setImageResource(R.drawable.ic_baseline_star_24_orange)
                        } else {
                            binding?.imageStar?.setImageResource(R.drawable.ic_baseline_star_border_24_orange)
                        }

                        updateStarVisibility()

                        // Плейлист показан: убираем "Downloading playlist" (или сменяем на "Connecting", если станция ещё не заиграла)
                        mainViewModel.onPlaylistShown()
                        Log.d(
                            TAG,
                            "BROADCAST: Прячем прогресс. Вызываем метод hideProgressAndSetClickable()"
                        )
                    }
                }

            } else {
                Log.d(
                    TAG,
                    "2. FAV_STAR: DID NOT enter to check favorite star and hide progress"
                )
            }

        }

    }

    private fun hideBottomBar() {
        binding?.imageStar?.isVisible = false
        binding?.vpSong?.isVisible = false
        binding?.ivPlayPause?.isVisible = false
    }

    private fun showBottomBar() {
        updateStarVisibility()
        binding?.vpSong?.isVisible = true
        binding?.ivPlayPause?.isVisible = true
    }

    // У своих станций ("Мои радиостанции") звезды нет: избранное собирается из станций каталога,
    // а свою станцию добавляют и удаляют на её собственном экране.
    // Проверяем это в одном месте: звезда появляется снова при каждом переходе между экранами (showBottomBar)
    private fun updateStarVisibility() {
        val shownStation =
            swipeRadioStationAdapter.radioStationList.getOrNull(binding?.vpSong?.currentItem ?: -1)
        binding?.imageStar?.isVisible =
            shownStation?.countryCode != Constants.MY_STATIONS_COUNTRY_CODE
    }

    // Выполнить действие, когда плейлист показан в ViewPager (сразу, если уже показан).
    // Ожидающие действия хранятся в Activity, а не в MainViewModel: они ссылаются на Activity и должны исчезать вместе с ней
    private fun whenPlaylistReady(action: () -> Unit) {
        if (mainViewModel.isPlaylistReady) action() else pendingWhenPlaylistReady += action
    }

    private fun runPendingWhenPlaylistReady() {
        val actions = pendingWhenPlaylistReady.toList()
        pendingWhenPlaylistReady.clear()
        actions.forEach { it() }
    }

    override fun onDestroy() {
        mOnPageChangeCallback?.let {
            binding?.vpSong?.unregisterOnPageChangeCallback(it)
        }
        pendingWhenPlaylistReady.clear()
        infoDialog.dismiss() // Открытый диалог закрываем вместе с Activity, иначе WindowLeaked

        binding = null // VIEW BINDING -> 3. onDestroyView()

        super.onDestroy()
    }
}