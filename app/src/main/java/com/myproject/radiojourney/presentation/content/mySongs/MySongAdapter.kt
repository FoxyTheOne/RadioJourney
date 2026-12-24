package com.myproject.radiojourney.presentation.content.mySongs

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.myproject.radiojourney.R
import com.myproject.radiojourney.domain.model.MySong
import com.myproject.radiojourney.presentation.common.shortStationName
import java.text.DateFormat
import java.util.Date

/**
 * Список сохранённых песен: название, под ним дата и станция, справа корзина.
 * Устроен так же, как MyStationAdapter: AsyncListDiffer сам находит изменившиеся строки
 */
class MySongAdapter(
    private val onSongClicked: (MySong) -> Unit,
    private val onDeleteClicked: (MySong) -> Unit
) : RecyclerView.Adapter<MySongAdapter.MySongViewHolder>() {

    private val diffCallback = object : DiffUtil.ItemCallback<MySong>() {
        // Та же самая песня: название - её ключ в базе
        override fun areItemsTheSame(oldItem: MySong, newItem: MySong): Boolean =
            oldItem.title == newItem.title

        override fun areContentsTheSame(oldItem: MySong, newItem: MySong): Boolean =
            oldItem == newItem
    }

    private val differ = AsyncListDiffer(this, diffCallback)

    val mySongList: List<MySong>
        get() = differ.currentList

    init {
        // Список приходит из базы чуть позже, чем рисуется экран. Без этой строки RecyclerView восстановил бы прокрутку
        // (после смены темы или языка) ещё на пустом списке, то есть потерял бы её
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
    }

    // onShown выполнится, когда новый список уже применён: AsyncListDiffer сравнивает списки в фоновом потоке
    fun submitMySongList(songs: List<MySong>, onShown: () -> Unit) =
        differ.submitList(songs, onShown)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MySongViewHolder {
        val itemView =
            LayoutInflater.from(parent.context).inflate(R.layout.layout_my_song_item, parent, false)
        return MySongViewHolder(itemView)
    }

    override fun onBindViewHolder(holder: MySongViewHolder, position: Int) {
        holder.bind(mySongList[position])
    }

    override fun getItemCount(): Int = mySongList.size

    inner class MySongViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val textTitle: AppCompatTextView = itemView.findViewById(R.id.text_mySongTitle)
        private val textDetails: AppCompatTextView = itemView.findViewById(R.id.text_mySongDetails)
        private val imageDelete: AppCompatImageView = itemView.findViewById(R.id.image_deleteMySong)
        private val linearDescription: View = itemView.findViewById(R.id.linear_mySongDescription)

        fun bind(song: MySong) {
            textTitle.text = song.title
            // Дата стоит первой: если длинное название станции не поместится, обрежется оно, а не дата.
            // DateFormat пишет дату так, как принято в языке приложения
            textDetails.text = itemView.context.getString(
                R.string.mySongs_details,
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(song.savedAt)),
                shortStationName(song.stationName)
            )

            linearDescription.setOnClickListener { onSongClicked(song) }
            imageDelete.setOnClickListener { onDeleteClicked(song) }
        }
    }
}