package com.myproject.radiojourney.presentation.content.radioStationList.radioList

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.myproject.radiojourney.R
import com.myproject.radiojourney.presentation.MainViewModel
import com.myproject.radiojourney.presentation.common.InfoDialog
import com.myproject.radiojourney.presentation.common.collectWhenStarted
import com.myproject.radiojourney.presentation.common.fallbackStationListMessage
import com.myproject.radiojourney.presentation.common.navigateSafely
import com.myproject.radiojourney.presentation.common.popBackStackSafely
import com.myproject.radiojourney.presentation.content.radioStationList.adapter.ListRadioStationAdapter
import com.myproject.radiojourney.presentation.content.radioStationList.base.BaseRadioListFragmentAbstract
import com.myproject.radiojourney.presentation.content.radioStationList.base.StationSearch
import com.myproject.radiojourney.presentation.model.RadioStationPresentation
import com.myproject.radiojourney.utils.extension.startStationIndex
import dagger.hilt.android.AndroidEntryPoint

/**
 * Экран со списком станций одной страны (открывается с карты).
 *
 * Пока плейлист этой страны не загружен в плеер, станции выбрать нельзя: вверху надпись "скачать и включить".
 * Исключение - открытый поиск (лупа в заголовке, см. StationSearch): найденную станцию можно нажать сразу,
 * плейлист загрузится, и включится именно она.
 * Если сервер недоступен, а список этой страны уже скачивали раньше, показывается сохранённый - с сообщением,
 * когда он был сохранён (см. RadioStationList)
 */
@AndroidEntryPoint
class RadioListFragment : BaseRadioListFragmentAbstract() {

    // ViewModel плейера привязана к Activity, а не к фрагменту
    private val mainViewModel by activityViewModels<MainViewModel>()

    private val viewModel by viewModels<RadioListViewModel>()

    private lateinit var infoDialog: InfoDialog
    private lateinit var textRadioListSecondTitleSelect: AppCompatTextView
    private lateinit var textRadioListSecondTitleDownload: AppCompatTextView
    private lateinit var textRadioStationsEmpty: TextView
    private lateinit var recyclerViewRadioStationList: RecyclerView
    private lateinit var stationSearch: StationSearch
    private val listRadioStationAdapter = ListRadioStationAdapter()

    // Скачанные станции страны (весь список, даже если поиск показывает только часть). Пусто - ещё не загружены
    private var radioStations: List<RadioStationPresentation> = emptyList()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<AppCompatTextView>(R.id.text_myFavorites_title).text =
            viewModel.countryName

        textRadioListSecondTitleSelect = view.findViewById(R.id.text_radioStationDialogTitleSelect)
        textRadioListSecondTitleSelect.isVisible = true
        textRadioListSecondTitleSelect.text = getString(R.string.radioStationList_title_loading)

        textRadioListSecondTitleDownload =
            view.findViewById(R.id.text_radioStationDialogTitleDownload)
        textRadioStationsEmpty = view.findViewById(R.id.text_radioStationsEmpty)
        recyclerViewRadioStationList = view.findViewById(R.id.recyclerView_radioStationList)

        infoDialog = InfoDialog(requireContext())
        infoDialog.showIfNoInternet()

        recyclerViewRadioStationList.adapter = listRadioStationAdapter
        listRadioStationAdapter.setItemClickListener { radioStation ->
            // Станцию нашли поиском, а плейлист страны ещё не в плеере - загружаем его, как кнопка "скачать и включить"
            if (!isPlaylistInPlayer()) mainViewModel.fetchSongs(radioStation.countryCode)
            // Открываем по клику другой фрагмент, передаём туда нашу радиостанцию
            openHomeRadio(radioStation)
        }

        stationSearch = StationSearch(
            rootView = view,
            window = requireActivity().window,
            adapter = listRadioStationAdapter,
            viewLifecycleOwner = viewLifecycleOwner,
            backPressedDispatcher = requireActivity().onBackPressedDispatcher,
            onOpenChanged = { changeTextSelectOrDownload() }
        )

        // Назад на карту - так же, как системная кнопка "Назад" (см. комментарий в app_navigation.xml).
        // Если открыт поиск, сначала закрываем его
        view.findViewById<AppCompatImageView>(R.id.image_arrowBack).setOnClickListener {
            if (stationSearch.isOpen) stationSearch.close() else popBackStackSafely()
        }

        subscribeOnFlow()
    }

    private fun subscribeOnFlow() {
        viewLifecycleOwner.collectWhenStarted(viewModel.uiState) { uiState ->
            val radioStationList = when (uiState) {
                RadioListViewModel.UiState.Loading -> return@collectWhenStarted
                is RadioListViewModel.UiState.ServerIsDown -> {
                    // Диалоговое окно при ошибке сервера: текст зависит от причины (нет сети, сервер молчит, ответ обрывается)
                    infoDialog.showServerError(uiState.reason)
                    return@collectWhenStarted
                }

                is RadioListViewModel.UiState.Loaded -> {
                    // Список запасной (сохранённый или только популярные станции) - говорим об этом, не закрывая список
                    requireContext().fallbackStationListMessage(
                        uiState.savedAt,
                        uiState.isOnlyPopular,
                        uiState.radioStations.size
                    )?.let { message ->
                        Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG)
                            .setTextMaxLines(4).show()
                    }
                    uiState.radioStations
                }
            }

            radioStations = radioStationList
            if (radioStationList.isEmpty()) {
                textRadioStationsEmpty.isVisible = true
                textRadioListSecondTitleSelect.isVisible = false
                textRadioListSecondTitleDownload.isVisible = false
                return@collectWhenStarted
            }

            textRadioStationsEmpty.isVisible = false
            stationSearch.setStations(radioStationList)
            changeTextSelectOrDownload()

            textRadioListSecondTitleDownload.setOnClickListener {
                // Иногда после скачивания нового плейлиста экзоплейер не обновляется. Поэтому перед тем, как включить первую станцию нового плейлиста, укажем явно, что его нужно скачать
                mainViewModel.fetchSongs(radioStationList[0].countryCode)
                // Передаём станцию, с которой начнётся плейлист (самую популярную - ту же выберет MainActivity).
                // Для неё же отправляется отметка "популярная" на сервер radio-browser
                openHomeRadio(radioStationList[radioStationList.startStationIndex()])
            }
        }
    }

    // Плейлист этой страны уже загружен в плеер
    private fun isPlaylistInPlayer(): Boolean =
        radioStations.firstOrNull()?.countryCode == mainViewModel.currentPlaylistStations.firstOrNull()?.countryCode

    // Если у нас играет другой плейлист, нужно показать надпись "скачать". Если же этот плейлист уже скачан - "выберите радиостанцию".
    // Когда открыт поиск, обе надписи прячем: место на экране нужнее найденным станциям, и нажимать можно на любую из них
    private fun changeTextSelectOrDownload() {
        if (radioStations.isEmpty()) return // ещё загружаются: пока висит надпись "запрашиваем у сервера"
        val isPlaylistInPlayer = isPlaylistInPlayer()
        val isSearchOpen = stationSearch.isOpen

        textRadioListSecondTitleSelect.isVisible = isPlaylistInPlayer && !isSearchOpen
        textRadioListSecondTitleSelect.text = getString(R.string.radioStationList_title_select)
        textRadioListSecondTitleDownload.isVisible = !isPlaylistInPlayer && !isSearchOpen
        listRadioStationAdapter.isClickableRecyclerView = isPlaylistInPlayer || isSearchOpen
    }

    private fun openHomeRadio(radioStation: RadioStationPresentation) {
        navigateSafely(
            RadioListFragmentDirections.actionRadioListFragmentToHomeRadioFragment(
                radioStation
            )
        )
    }

    override fun onDestroyView() {
        infoDialog.dismiss() // Открытый диалог закрываем вместе с экраном, иначе WindowLeaked
        super.onDestroyView()
    }
}