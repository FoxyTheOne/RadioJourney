package com.myproject.radiojourney.presentation.content.radioStationList.current

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.myproject.radiojourney.R
import com.myproject.radiojourney.presentation.MainViewModel
import com.myproject.radiojourney.presentation.common.InfoDialog
import com.myproject.radiojourney.presentation.common.collectWhenStarted
import com.myproject.radiojourney.presentation.common.navigateSafely
import com.myproject.radiojourney.presentation.common.popBackStackSafely
import com.myproject.radiojourney.presentation.content.radioStationList.adapter.ListRadioStationAdapter
import com.myproject.radiojourney.presentation.content.radioStationList.base.BaseRadioListFragmentAbstract
import com.myproject.radiojourney.presentation.content.radioStationList.base.StationSearch
import dagger.hilt.android.AndroidEntryPoint

/**
 * Экран "Текущий плейлист": станции, которые сейчас загружены в плеер (открывается кликом по названию станции внизу экрана).
 *
 * Список никуда не ходит за данными: он берёт готовый плейлист у MainViewModel. Играющая станция подсвечена,
 * и список сразу открывается на ней. Лупа в заголовке ищет станцию по названию (StationSearch)
 */
@AndroidEntryPoint
class CurrentPlaylistFragment : BaseRadioListFragmentAbstract() {

    // ViewModel плейера привязана к Activity, а не к фрагменту
    private val mainViewModel by activityViewModels<MainViewModel>()

    private lateinit var infoDialog: InfoDialog
    private lateinit var recyclerViewRadioStationList: RecyclerView
    private val radioListAdapter = ListRadioStationAdapter()

    // null - плейлист пуст, искать не в чем
    private var stationSearch: StationSearch? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<AppCompatTextView>(R.id.text_myFavorites_title).text =
            getString(R.string.currentPlaylist_title)
        view.findViewById<AppCompatTextView>(R.id.text_radioStationDialogTitleSelect).isVisible =
            false
        view.findViewById<AppCompatTextView>(R.id.text_radioStationDialogTitleDownload).isVisible =
            false
        recyclerViewRadioStationList = view.findViewById(R.id.recyclerView_radioStationList)

        infoDialog = InfoDialog(requireContext())
        infoDialog.showIfNoInternet()

        // Список станций текущего плейлиста - тот же, что в плейере
        val radioStationPlaylist = mainViewModel.currentPlaylistStations
        if (radioStationPlaylist.isNotEmpty()) {
            val currentStationUuid = mainViewModel.curPlayingSong.value?.mediaId
            radioListAdapter.setItemClickListener { radioStation ->
                // Открываем по клику другой фрагмент, передаём туда нашу радиостанцию
                navigateSafely(
                    CurrentPlaylistFragmentDirections.actionCurrentPlaylistFragmentToHomeRadioFragment(
                        radioStation
                    )
                )
            }
            recyclerViewRadioStationList.adapter = radioListAdapter
            val search = StationSearch(
                rootView = view,
                window = requireActivity().window,
                adapter = radioListAdapter,
                viewLifecycleOwner = viewLifecycleOwner,
                backPressedDispatcher = requireActivity().onBackPressedDispatcher,
                // Поиск закрыли - возвращаемся к играющей станции. Берём её заново: пока искали, она могла смениться
                onClosed = { scrollToStation(radioListAdapter.indexOf(mainViewModel.curPlayingSong.value?.mediaId)) }
            )
            stationSearch = search
            search.setStations(radioStationPlaylist) {
                // Список открывается на играющей станции (она подсвечена)
                radioListAdapter.setCurrentStation(currentStationUuid)
                scrollToStation(radioListAdapter.indexOf(currentStationUuid))
            }

            // Станция переключилась, пока открыт список - переносим подсветку
            viewLifecycleOwner.collectWhenStarted(mainViewModel.curPlayingSong) { mediaItem ->
                radioListAdapter.setCurrentStation(mediaItem?.mediaId)
            }
        } else {
            view.findViewById<TextView>(R.id.text_favouritesEmpty).apply {
                text = getString(R.string.currentPlaylist_empty)
                isVisible = true
            }
        }

        // Назад на карту - так же, как системная кнопка "Назад" (см. комментарий в app_navigation.xml).
        // Если открыт поиск, сначала закрываем его
        view.findViewById<AppCompatImageView>(R.id.image_arrowBack).setOnClickListener {
            if (stationSearch?.isOpen == true) stationSearch?.close() else popBackStackSafely()
        }
    }

    // Прокручиваем список так, чтобы играющая станция была примерно на трети высоты экрана
    private fun scrollToStation(position: Int) {
        if (position < 0) return
        recyclerViewRadioStationList.doOnLayout {
            recyclerViewRadioStationList.post {
                (recyclerViewRadioStationList.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(position, recyclerViewRadioStationList.height / 3)
            }
        }
    }

    override fun onDestroyView() {
        infoDialog.dismiss() // Открытый диалог закрываем вместе с экраном, иначе WindowLeaked
        stationSearch = null // Хранит view этого экрана, а их уже нет
        super.onDestroyView()
    }
}