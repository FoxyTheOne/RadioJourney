package com.myproject.radiojourney.utils.ageSignals

import android.app.Activity
import android.util.Log
import com.google.android.play.agesignals.AgeSignalsAccessRequest
import com.google.android.play.agesignals.AgeSignalsManager
import com.google.android.play.agesignals.AgeSignalsManagerFactory
import com.google.android.play.agesignals.AgeSignalsRequest
import com.google.android.play.agesignals.ApplicableAgeFeaturesRequest
import com.google.android.play.agesignals.model.AgeSignalsStatus
import com.google.android.play.agesignals.model.ApplicableAgeFeature

/**
 * Запрос возрастного диапазона пользователя у Google Play (Play Age Signals API) - только там, где этого требует закон.
 *
 * Зачем это радио: с 2027 года законы некоторых штатов США (например, калифорнийский AB 1043) обязывают разработчика
 * при запуске приложения запросить у магазина приложений "возрастной сигнал" - диапазон вроде 13-15 или 18+.
 * Подробно: https://developer.android.com/google/play/age-signals/overview
 *
 * Как сделано, чтобы не собирать лишнего и никого не настораживать:
 * 1. Сначала спрашиваем Google Play, действует ли для этого пользователя обязательная передача возраста
 *    (getApplicableAgeFeatures -> MANDATORY_SHARING). Google решает это сам - по стране и штату пользователя;
 *    нам регион не сообщается. Если не действует (весь остальной мир) - больше ничего не делаем.
 *    Поэтому окно "Поделиться возрастом с RadioJourney?", которое Google Play показывает в странах,
 *    где передача возраста - выбор пользователя, у нас не появится никогда.
 * 2. Если действует - запрашиваем доступ (requestAgeSignalsAccess). В таких штатах Google окно в приложении
 *    не показывает: возраст пользователь подтверждает в самом Play Маркете.
 * 3. Если возраст передан (SHARED) - получаем диапазон (checkAgeSignals).
 *
 * Что с диапазоном делаем: ничего. Радио одинаковое для всех возрастов, ограничивать нечего. Диапазон
 * не сохраняется, не пишется в журнал (Log) и никуда не отправляется - он живёт только в памяти, пока работает
 * обработчик ответа. Условия Google и так запрещают использовать его для рекламы, аналитики и профилей.
 *
 * Ошибки (нет Play Маркета, приложение установлено не из Google Play - например, из Android Studio) не мешают
 * работе: радио работает и без ответа.
 */
object AgeSignalsChecker {
    private const val TAG = "AgeSignalsChecker"

    /**
     * Запросить возрастной сигнал, если закон этого требует. Вызывать при запуске приложения
     * (MainActivity.onCreate, первый раз - не при повороте экрана).
     *
     * Ответы Google Play приходят через Task - это "обещание результата" из библиотек Google: метод сразу
     * возвращает Task, а addOnSuccessListener / addOnFailureListener вызываются позже, когда ответ придёт.
     * Первым параметром передаём activity: тогда обработчики снимутся сами, если экран закроют раньше ответа,
     * и Activity не "утечёт" (не останется в памяти из-за ссылки в обработчике)
     */
    fun checkOnLaunch(activity: Activity) {
        val manager = AgeSignalsManagerFactory.create(activity.applicationContext)

        manager.getApplicableAgeFeatures(ApplicableAgeFeaturesRequest.builder().build())
            .addOnSuccessListener(activity) { result ->
                // features() - набор чисел-констант. Пустой набор - для пользователя никакие правила не действуют
                if (ApplicableAgeFeature.MANDATORY_SHARING in result.features()) {
                    requestAccess(activity, manager)
                } else {
                    Log.d(
                        TAG,
                        "Обязательная передача возраста не действует - ничего не запрашиваем"
                    )
                }
            }
            .addOnFailureListener(activity) { e ->
                Log.d(
                    TAG,
                    "Play Age Signals недоступен: ${e.message}"
                )
            }
    }

    private fun requestAccess(activity: Activity, manager: AgeSignalsManager) {
        // setActivity нужен библиотеке, чтобы при необходимости показать своё окно. В штатах с обязательной передачей
        // возраста Google его не показывает (см. описание класса)
        val request = AgeSignalsAccessRequest.builder().setActivity(activity).build()
        manager.requestAgeSignalsAccess(request)
            .addOnSuccessListener(activity) { access ->
                when (access.ageSignalsStatus()) {
                    AgeSignalsStatus.SHARED -> checkAgeSignals(activity, manager)
                    // Возраст ещё не подтверждён в Play Маркете. Google советует отправить пользователя туда,
                    // но нам возраст ни для чего не нужен - не беспокоим
                    AgeSignalsStatus.VERIFICATION_REQUIRED -> Log.d(
                        TAG,
                        "Возраст не подтверждён в Google Play"
                    )

                    else -> Log.d(TAG, "Возраст не передан")
                }
            }
            .addOnFailureListener(activity) { e ->
                Log.d(
                    TAG,
                    "Запрос доступа не удался: ${e.message}"
                )
            }
    }

    private fun checkAgeSignals(activity: Activity, manager: AgeSignalsManager) {
        manager.checkAgeSignals(AgeSignalsRequest.builder().build())
            .addOnSuccessListener(activity) {
                // Сам диапазон (it.ageLower(), it.ageUpper()) не используем и не пишем в журнал: см. описание класса.
                // Если когда-нибудь в приложении появится что-то не для всех возрастов, ограничивать его нужно здесь
                Log.d(TAG, "Возрастной сигнал получен")
            }
            .addOnFailureListener(activity) { e ->
                Log.d(
                    TAG,
                    "Возрастной сигнал не получен: ${e.message}"
                )
            }
    }
}