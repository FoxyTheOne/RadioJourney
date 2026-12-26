package com.myproject.radiojourney.data.dataSource.network.service

import android.content.Context
import android.os.Build
import android.text.TextUtils
import com.myproject.radiojourney.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Interceptor OkHttp, который добавляет заголовок User-Agent ко всем запросам ("RadioJourney/1.0").
 *
 * Автор API radio-browser просит представляться: по User-Agent он видит, какие приложения пользуются сервером.
 * Переиспользование: готовый пример Interceptor'а - так же добавляют токен авторизации или язык
 */
class UserAgentInterceptor(context: Context) : Interceptor {

    companion object {
        private const val USER_AGENT = "User-Agent"
    }

    // filter: в заголовке запроса допустимы только латинские буквы, цифры и знаки. У некоторых телефонов в названии модели
    // есть, например, иероглифы - OkHttp на таком заголовке бросает исключение, и приложение падало бы при первом же запросе
    private val userAgent: String = ("${getApplicationName(context)}/" +
            "${BuildConfig.VERSION_NAME} " +
            "(${context.packageName}; " +
            "build:${BuildConfig.VERSION_CODE} " +
            "Android SDK ${Build.VERSION.SDK_INT}) " +
            getDeviceName()).filter { it in ' '..'~' }

    private fun getApplicationName(context: Context): String? {
        val applicationInfo = context.applicationInfo
        val stringId = applicationInfo.labelRes
        return if (stringId == 0) applicationInfo.nonLocalizedLabel.toString() else context.getString(
            stringId
        )
    }

    private fun getDeviceName(): String? {
        val manufacturer = Build.MANUFACTURER
        val model = Build.MODEL
        return if (model.startsWith(manufacturer)) {
            capitalize(model)
        } else capitalize(manufacturer) + " " + model
    }

    private fun capitalize(str: String): String {
        if (TextUtils.isEmpty(str)) {
            return str
        }
        val arr = str.toCharArray()
        var capitalizeNext = true
        val phrase = StringBuilder()
        for (c in arr) {
            if (capitalizeNext && Character.isLetter(c)) {
                phrase.append(Character.toUpperCase(c))
                capitalizeNext = false
                continue
            } else if (Character.isWhitespace(c)) {
                capitalizeNext = true
            }
            phrase.append(c)
        }
        return phrase.toString()
    }

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val requestWithUserAgent = request.newBuilder()
            .header(USER_AGENT, userAgent)
            .build()

        return chain.proceed(requestWithUserAgent)
    }
}