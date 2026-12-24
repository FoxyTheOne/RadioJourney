package com.myproject.radiojourney.presentation.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import com.myproject.radiojourney.R

private const val TAG = "Clipboard"

/**
 * Скопировать текст в буфер обмена. true - получилось.
 *
 * Если не получилось, сами говорим об этом пользователю и возвращаем false. Буфер обмена живёт в другом процессе,
 * и текст передаётся туда целиком. Слишком большой текст (примерно от мегабайта) система не принимает и бросает
 * RuntimeException - без перехвата очень длинный список песен уронил бы приложение.
 *
 * @param labelId что это за текст (например, "Название песни") - подпись для системы, пользователь её обычно не видит
 */
fun Context.copyToClipboard(@StringRes labelId: Int, text: String): Boolean {
    val clipboard = getSystemService(ClipboardManager::class.java)
    try {
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(labelId), text))
            return true
        }
    } catch (e: RuntimeException) {
        Log.e(TAG, "Не удалось скопировать текст, символов: ${text.length}", e)
    }
    Toast.makeText(this, R.string.clipboard_error, Toast.LENGTH_LONG).show()
    return false
}