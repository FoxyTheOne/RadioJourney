package com.myproject.radiojourney.presentation.content.mySongs

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.google.android.material.snackbar.Snackbar
import com.myproject.radiojourney.R
import com.myproject.radiojourney.databinding.LayoutMySongsBinding
import com.myproject.radiojourney.domain.model.MySong
import com.myproject.radiojourney.other.Constants.MESSAGE_WITH_BUTTON_MS
import com.myproject.radiojourney.presentation.common.bottomMessage
import com.myproject.radiojourney.presentation.common.collectWhenStarted
import com.myproject.radiojourney.presentation.common.copyToClipboard
import com.myproject.radiojourney.presentation.common.popBackStackSafely
import dagger.hilt.android.AndroidEntryPoint

/**
 * Экран "Мои песни": названия песен, которые пользователь сохранил долгим нажатием на плеер.
 *
 * Открывается нотой в шапке "Избранного" или кнопкой "Открыть" в сообщении "Песня сохранена" (MainActivity).
 * Нажатие на песню копирует её название, иконка в шапке копирует весь список, корзина удаляет песню.
 * Перед удалением не переспрашиваем: вместо окна внизу появляется кнопка "Отменить", которая вернёт песню на место
 */
@AndroidEntryPoint
class MySongsFragment : Fragment() {

    private val viewModel by viewModels<MySongsViewModel>()

    // VIEW BINDING -> 1. Объявляем переменную. This property is only valid between onCreateView and onDestroyView
    private var binding: LayoutMySongsBinding? = null

    private val mySongAdapter = MySongAdapter(
        onSongClicked = { song ->
            copy(
                R.string.player_songTitle,
                song.title,
                R.string.player_songCopied
            )
        },
        onDeleteClicked = { song -> deleteSong(song) }
    )

    // Сообщение внизу экрана. Храним, чтобы закрыть его вместе с экраном (см. onDestroyView)
    private var snackbar: Snackbar? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        // VIEW BINDING -> 2. Инициализация
        binding = LayoutMySongsBinding.inflate(inflater, container, false)
        return binding!!.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding?.apply {
            recyclerViewMySongs.adapter = mySongAdapter
            // Назад на предыдущий экран - так же, как системная кнопка "Назад"
            imageArrowBack.setOnClickListener { popBackStackSafely() }
            imageCopyAllSongs.setOnClickListener {
                viewModel.allSongsAsText()
                    ?.let { copy(R.string.mySongs_title, it, R.string.mySongs_allCopied) }
            }
            // Подсказка, что делает иконка, - по долгому нажатию на неё
            TooltipCompat.setTooltipText(imageCopyAllSongs, getString(R.string.mySongs_copyAll))
        }

        subscribeOnFlow()
    }

    private fun subscribeOnFlow() {
        viewLifecycleOwner.collectWhenStarted(viewModel.mySongs) { songs ->
            if (songs != null) showSongs(songs) // null - список ещё читается из базы
        }

        viewLifecycleOwner.collectWhenStarted(viewModel.events) { event ->
            when (event) {
                is MySongsViewModel.Event.SongDeleted ->
                    showSnackbar(R.string.mySongs_deleted) { viewModel.restoreSong(event.song) }

                MySongsViewModel.Event.ChangeNotSaved -> showSnackbar(R.string.mySongs_error)
            }
        }
    }

    private fun showSongs(songs: List<MySong>) {
        binding?.apply {
            textMySongsHint.isVisible = songs.isNotEmpty()
            textMySongsEmpty.isVisible = songs.isEmpty()
            // INVISIBLE, а не GONE: место под иконку остаётся, и заголовок стоит ровно по центру
            imageCopyAllSongs.visibility = if (songs.isEmpty()) View.INVISIBLE else View.VISIBLE
        }

        // Песню можно сохранить из плеера, не уходя с этого экрана: она добавится сверху. RecyclerView при этом
        // держится за строку, которая была первой, и новая оказалась бы за верхним краем. Поэтому, если список
        // стоял в начале, возвращаем его в начало. Первую загрузку не трогаем: там восстанавливается старая прокрутка
        val shouldStayAtTop = mySongAdapter.mySongList.isNotEmpty() &&
                binding?.recyclerViewMySongs?.canScrollVertically(-1) == false
        mySongAdapter.submitMySongList(songs) {
            if (shouldStayAtTop) binding?.recyclerViewMySongs?.scrollToPosition(0)
        }
    }

    private fun deleteSong(song: MySong) {
        // Строки ещё сдвигаются после прошлого удаления: под пальцем могла оказаться уже другая песня.
        // Так случайное двойное нажатие на корзину не удалит две песни
        if (binding?.recyclerViewMySongs?.isAnimating == true) return
        viewModel.deleteSong(song)
    }

    private fun copy(@StringRes labelId: Int, text: String, @StringRes doneMessageId: Int) {
        val isCopied = requireContext().copyToClipboard(labelId, text)
        // С Android 13 система сама показывает внизу экрана, что скопировано - наша подсказка была бы второй такой же
        if (isCopied && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(requireContext(), doneMessageId, Toast.LENGTH_SHORT).show()
        }
    }

    // onUndo - что сделать по кнопке "Отменить". null - сообщение без кнопки
    private fun showSnackbar(@StringRes messageId: Int, onUndo: (() -> Unit)? = null) {
        val root = binding?.root ?: return
        snackbar = root.bottomMessage(getString(messageId), MESSAGE_WITH_BUTTON_MS).apply {
            if (onUndo != null) setAction(R.string.mySongs_undo) { onUndo() }
            show()
        }
    }

    // VIEW BINDING -> 3. onDestroyView()
    override fun onDestroyView() {
        // Snackbar живёт в окне Activity, а не во фрагменте, и остался бы на следующем экране. Но кнопка "Отменить"
        // там уже не сработала бы: ViewModel этого экрана закрыта. Поэтому убираем сообщение вместе с экраном
        snackbar?.dismiss()
        snackbar = null
        // Адаптер держит ссылку на view элементов списка - отвязываем его вместе с экраном
        binding?.recyclerViewMySongs?.adapter = null
        super.onDestroyView()
        binding = null
    }
}