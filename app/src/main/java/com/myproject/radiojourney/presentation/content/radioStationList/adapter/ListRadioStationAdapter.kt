package com.myproject.radiojourney.presentation.content.radioStationList.adapter

import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.RecyclerView
import com.myproject.radiojourney.R
import com.myproject.radiojourney.other.Constants.MY_STATIONS_COUNTRY_CODE

/**
 * Вертикальный список радиостанций (станции страны и текущий плейлист).
 * Раньше для текущего плейлиста был отдельный adapter/old/RadioListAdapter - почти такой же, но с подсветкой играющей станции
 */
class ListRadioStationAdapter :
    BaseRadioStationAdapter(R.layout.layout_radio_station_list_item) {

    // Можно ли выбрать станцию (нельзя, пока этот плейлист не скачан в плейер)
    var isClickableRecyclerView = true

    // Определяем абстрактную переменную
    override val differ = AsyncListDiffer(this, diffCallback)

    // Сейчас играющая станция - выделяется цветом
    private var currentStationUuid: String? = null

    fun setCurrentStation(stationUuid: String?) {
        if (stationUuid == currentStationUuid) return
        val oldPosition = indexOf(currentStationUuid)
        currentStationUuid = stationUuid
        if (oldPosition != -1) notifyItemChanged(oldPosition)
        val newPosition = indexOf(stationUuid)
        if (newPosition != -1) notifyItemChanged(newPosition)
    }

    fun indexOf(stationUuid: String?): Int =
        if (stationUuid == null) -1 else radioStationList.indexOfFirst { it.stationuuid == stationUuid }

    /**
     * У строки сверху 8dp, а от заголовка до первой станции нужно 16dp - остальные 8dp добавляем самому списку.
     * Делаем это здесь, а не в layout_radio_station_list_base: та разметка общая с избранным, а у него свои отступы.
     * clipToPadding = false - при прокрутке отступ уезжает вместе со станциями, а не остаётся пустой полоской
     */
    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        recyclerView.updatePadding(top = recyclerView.resources.getDimensionPixelSize(R.dimen.space_small))
        recyclerView.clipToPadding = false
    }

    // Описываем метод, который индивидуален для каждого списка - как выглядит элемент списка
    override fun onBindViewHolder(holder: RadioStationViewHolder, position: Int) {
        val radioStation = radioStationList[position]

        holder.itemView.apply {
            findViewById<AppCompatTextView>(R.id.text_radioStationName).text =
                radioStation.stationName
            findViewById<AppCompatTextView>(R.id.text_radioStationClickCount2).text =
                radioStation.clickCount.toString()
            // У своих станций числа прослушиваний нет (его считает каталог radio-browser) - вместо него ссылка на поток
            val isMyStation = radioStation.countryCode == MY_STATIONS_COUNTRY_CODE
            findViewById<View>(R.id.linear_radioStationClickCount).isVisible = !isMyStation
            findViewById<AppCompatTextView>(R.id.text_radioStationUrl).apply {
                isVisible = isMyStation
                text = if (isMyStation) radioStation.urlResolved else null
            }

            setBackgroundResource(
                if (radioStation.stationuuid == currentStationUuid) R.color.white_transparent_20 else R.color.background
            )

            setOnClickListener {
                if (isClickableRecyclerView) {
                    onItemClickListener?.invoke(radioStation)
                }
            }
        }
    }
}