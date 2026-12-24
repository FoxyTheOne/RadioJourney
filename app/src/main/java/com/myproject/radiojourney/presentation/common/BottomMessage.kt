package com.myproject.radiojourney.presentation.common

import android.view.View
import androidx.core.view.isVisible
import com.google.android.material.snackbar.Snackbar
import com.myproject.radiojourney.R

/**
 * Сообщение внизу экрана (Snackbar), которое встаёт НАД плеером. Показать его - .show().
 *
 * Почему над плеером, а не у самого края: там сообщение оказывалось вплотную к системным кнопкам
 * ("назад", "домой", "приложения"), и вместо "Открыть" или "Отменить" легко было нажать "назад".
 * Заодно плеер остаётся виден, и его можно поставить на паузу.
 *
 * [View], на которой вызываем, - любая view экрана: Snackbar сам найдёт от неё область приложения (android.R.id.content).
 * Нельзя брать view.rootView: это окно целиком, вместе с местом под системными кнопками, - сообщение ложилось прямо на них
 */
fun View.bottomMessage(text: CharSequence, duration: Int): Snackbar =
    Snackbar.make(this, text, duration)
        // Обычно Snackbar обрезает текст до двух строк, а с крупным шрифтом телефона наши сообщения длиннее
        .setTextMaxLines(4)
        .apply {
            // anchorView - view, над которой встаёт сообщение. На первом экране плеер скрыт,
            // держаться не за что - тогда сообщение встанет внизу, как обычно
            val player = rootView.findViewById<View>(R.id.vpSong)
            if (player?.isVisible == true) anchorView = player
        }