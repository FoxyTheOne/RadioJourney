package com.myproject.radiojourney.presentation.content.radioStationList.base

import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.myproject.radiojourney.R
import com.myproject.radiojourney.other.Constants.MAX_STATIONS_COUNT
import com.myproject.radiojourney.other.Constants.MY_STATIONS_COUNTRY_CODE
import com.myproject.radiojourney.presentation.common.filterByName
import com.myproject.radiojourney.presentation.content.radioStationList.adapter.ListRadioStationAdapter
import com.myproject.radiojourney.presentation.model.RadioStationPresentation

// В коротком списке нужную станцию видно и так - лупу не показываем
private const val MIN_STATIONS_FOR_SEARCH = 10

/**
 * Поиск по списку станций: лупа в заголовке, поле ввода вместо заголовка и отбор станций по названию.
 * Общий для списка страны и текущего плейлиста - у них одна разметка (layout_radio_station_list_base.xml) и один адаптер.
 *
 * Ищем только среди скачанных станций, без запросов к серверу. Меняется лишь то, что показано на экране:
 * в плеере остаётся весь плейлист.
 *
 * Пользователь закрывает поиск крестиком, стрелкой в заголовке или системной кнопкой "Назад".
 * Поворот экрана поиск переживает сам: EditText сохраняет и возвращает свой текст, а мы по нему снова открываем поиск
 *
 * @param rootView корень layout_radio_station_list_base.xml
 * @param onOpenChanged поиск открыли или закрыли - экран прячет или возвращает надписи над списком
 * @param onClosed поиск закрыт, и на экране снова весь список (можно прокручивать его к нужной станции)
 */
class StationSearch(
    rootView: View,
    private val window: Window,
    private val adapter: ListRadioStationAdapter,
    viewLifecycleOwner: LifecycleOwner,
    backPressedDispatcher: OnBackPressedDispatcher,
    private val onOpenChanged: () -> Unit = {},
    private val onClosed: () -> Unit = {}
) {
    private val title: View = rootView.findViewById(R.id.text_myFavorites_title)
    private val editSearch: EditText = rootView.findViewById(R.id.edit_stationSearch)
    private val button: AppCompatImageView = rootView.findViewById(R.id.image_headerAction)
    private val recyclerView: RecyclerView =
        rootView.findViewById(R.id.recyclerView_radioStationList)
    private val textNothingFound: TextView = rootView.findViewById(R.id.text_stationSearchEmpty)

    // Все станции экрана. Из них каждый раз и отбираем: искать среди уже найденных нельзя -
    // если стереть букву, пропавшие станции не вернулись бы
    private var allStations: List<RadioStationPresentation> = emptyList()

    // Запрос, для которого показан список: прокручиваем к началу, только когда он изменился
    private var shownQuery = ""

    var isOpen = false
        private set

    // Включён, только пока поиск открыт. Когда выключен, "Назад" работает как обычно - закрывает экран
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = close()
    }

    init {
        backPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        editSearch.doAfterTextChanged { text ->
            // Текст появился, а поиск закрыт - его вернула система после поворота экрана. Клавиатуру тогда не показываем
            if (!isOpen && !text.isNullOrEmpty()) setOpen(true)
            if (isOpen) {
                updateButton()
                showStations()
            }
        }
        // Кнопка "Найти" на клавиатуре: список уже отобран, остаётся убрать клавиатуру, чтобы его было видно
        editSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) hideKeyboard()
            actionId == EditorInfo.IME_ACTION_SEARCH
        }

        // Начали листать список - клавиатура больше не нужна, а нижние станции она закрывает
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (isOpen && newState == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard()
            }
        })

        // Уходим с экрана - клавиатура не должна остаться поверх следующего
        viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (isOpen) hideKeyboard()
            }
        })
    }

    /** Показать станции экрана - с учётом запроса, если поиск уже открыт. [onShown] - когда список появился на экране */
    fun setStations(stations: List<RadioStationPresentation>, onShown: () -> Unit = {}) {
        allStations = stations
        updateButton()
        showStations(onShown)
    }

    private fun open() {
        setOpen(true)
        editSearch.requestFocus()
        WindowCompat.getInsetsController(window, editSearch).show(WindowInsetsCompat.Type.ime())
    }

    fun close() {
        hideKeyboard()
        setOpen(false) // До очистки текста: иначе doAfterTextChanged показал бы список ещё раз
        editSearch.text.clear()
        showStations(onClosed)
    }

    fun hideKeyboard() {
        editSearch.clearFocus()
        WindowCompat.getInsetsController(window, editSearch).hide(WindowInsetsCompat.Type.ime())
    }

    private fun setOpen(isOpen: Boolean) {
        this.isOpen = isOpen
        backCallback.isEnabled = isOpen
        // Заголовок невидим, но место занимает - так высота шапки не меняется, и список не прыгает
        title.isInvisible = isOpen
        editSearch.isVisible = isOpen
        updateButton()
        onOpenChanged()
    }

    // Кнопка справа в заголовке: лупа, а в открытом поиске - крестик. Первое нажатие на крестик стирает текст,
    // второе (когда стирать уже нечего) закрывает поиск
    private fun updateButton() {
        when {
            !isOpen && allStations.size < MIN_STATIONS_FOR_SEARCH -> {
                button.isInvisible =
                    true // Именно invisible: место справа держит заголовок по центру
                return
            }

            !isOpen -> setButton(
                R.drawable.ic_baseline_search_24_orange,
                R.string.stationSearch_open
            ) { open() }

            editSearch.text.isNotEmpty() ->
                setButton(
                    R.drawable.ic_baseline_close_24,
                    R.string.stationSearch_clear
                ) { editSearch.text.clear() }

            else -> setButton(
                R.drawable.ic_baseline_close_24,
                R.string.stationSearch_close
            ) { close() }
        }
        button.isInvisible = false
    }

    private fun setButton(iconRes: Int, @StringRes descriptionRes: Int, onClick: () -> Unit) {
        button.setImageResource(iconRes)
        button.contentDescription = button.context.getString(descriptionRes)
        TooltipCompat.setTooltipText(button, button.contentDescription)
        button.setOnClickListener { onClick() }
    }

    private fun showStations(onShown: () -> Unit = {}) {
        val query = if (isOpen) editSearch.text.toString() else ""
        val foundStations = allStations.filterByName(query)
        val isNewQuery = query != shownQuery
        shownQuery = query

        textNothingFound.isVisible = foundStations.isEmpty() && allStations.isNotEmpty()
        if (textNothingFound.isVisible) textNothingFound.text = nothingFoundText()

        // Список обновляется не сразу (AsyncListDiffer сравнивает списки в фоне), поэтому прокручиваем после обновления
        adapter.submitRadioStationList(foundStations) {
            if (isNewQuery) recyclerView.scrollToPosition(0)
            onShown()
        }
    }

    // В списке страны не все её станции, а только самые популярные. Говорим об этом, чтобы не подумали,
    // что станции нет вовсе. В избранном и в своих станциях список полный
    private fun nothingFoundText(): String {
        val countryCode = allStations.first().countryCode
        val isCountryList = countryCode != MY_STATIONS_COUNTRY_CODE && !countryCode.endsWith(
            "_FAV",
            ignoreCase = true
        )
        return button.context.run {
            if (isCountryList) getString(
                R.string.stationSearch_nothingFoundInCountry,
                MAX_STATIONS_COUNT
            )
            else getString(R.string.stationSearch_nothingFound)
        }
    }
}
