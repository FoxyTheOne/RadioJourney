package com.myproject.radiojourney.other

/**
 * Константы приложения: коды, имена команд сервису плеера и тайминги сетевых запросов.
 *
 * Тайминги собраны в одном месте не для красоты: PROGRESS_TIMEOUT (сколько висит полоса загрузки)
 * должен быть больше, чем максимальное время перебора серверов, иначе полоса пропадёт раньше, чем придёт ответ.
 * Когда такие значения разбросаны по классам, это соотношение легко сломать
 */
object Constants {
    // Сколько самых популярных станций страны загружать. Длиннее списки тяжело грузить при плохой связи (ответ ~1,2 КБ на станцию),
    // и с ними приложение раньше зависало. Текст "О программе" и подпись маркера ("300+") берут число отсюда сами,
    // а в README и описании в Google Play оно написано текстом - при изменении поправить и там
    const val MAX_STATIONS_COUNT = 300

    // Запасной путь для сетей, где ответ сервера обрывается на середине (ServerError.CONNECTION_CUT).
    // В некоторых сетях (так бывает в России с зарубежными серверами) по одному соединению проходят только первые ~16 КБ,
    // и в эти 16 КБ входит и начало соединения - "рукопожатие" TLS с сертификатом сервера, это ещё 4,5-6 КБ.
    // Одна станция в ответе - 1,1-1,5 КБ, поэтому запасной список просим частями по FALLBACK_PAGE_SIZE станций,
    // каждую по новому соединению: 5 станций - 6-7,5 КБ, вместе с рукопожатием - около 12 КБ, с запасом до 16.
    // (Раньше просили 10 станций одним ответом: осенью 2026 это было 11 КБ, к декабрю стало до 13,3 КБ - уже на грани)
    const val POPULAR_STATIONS_FALLBACK_COUNT =
        20 // сколько самых популярных станций собрать частями
    const val FALLBACK_PAGE_SIZE = 5

    // Список стран (первый экран) целиком - 13,8 КБ, с рукопожатием - больше 16. Если он обрывается, просим его частями:
    // 100 стран - около 6 КБ (на декабрь 2026 стран 234, то есть три части)
    const val COUNTRIES_PAGE_SIZE = 100
    const val DEFAULT_COUNTRY_CODE = "AQ"

    // Служебные "коды страны" плейлистов, которых нет на карте:
    // FAV - избранное (к коду страны станции добавляется суффикс _FAV), MY - свои станции пользователя
    const val FAVOURITES_COUNTRY_CODE = "FAV"
    const val FAVOURITES_COUNTRY_CODE_SUFFIX = "_FAV"
    const val MY_STATIONS_COUNTRY_CODE = "MY"
    const val MEDIA_ROOT_ID = "root_id"
    const val NETWORK_ERROR = "NETWORK_ERROR"

    // Команды сервису плеера (MusicLibrarySessionCallback.onCustomCommand)
    const val ADD_SONGS = "Add Songs"
    const val CANCEL_PLAYLIST_DOWNLOAD =
        "Cancel playlist download" // отменить загрузку плейлиста (по таймауту полосы загрузки)
    const val COUNTRY_CODE_ID = "Country code"

    // Notification from exoplayer
    const val NOTIFICATION_CHANNEL_ID = "music"
    const val NOTIFICATION_ID = 1

    // Запросы к серверу radio-browser (RadioServiceWrapper, NetworkRadioDataSource).
    // Все константы, которые влияют друг на друга по времени, собраны здесь, чтобы их можно было сравнить глазами
    const val NETWORK_CONNECT_TIMEOUT = 5_000L // подключение к одному адресу сервера
    const val NETWORK_READ_TIMEOUT = 10_000L // пауза в получении данных
    const val NETWORK_CALL_TIMEOUT = 25_000L // один запрос целиком
    const val SERVER_SEARCH_TIME = 35_000L // сколько времени перебираем серверы, прежде чем сдаться
    const val SERVER_RETRY_DELAY = 1_000L // пауза перед попыткой на следующем сервере
    const val DNS_RETRY_DELAY = 1_000L // пауза перед повторным DNS-запросом списка серверов
    const val DNS_ATTEMPTS =
        3 // сколько раз спрашиваем у DNS список серверов, прежде чем взять запасной
    const val DNS_SERVER_LIST_NAME =
        "all.api.radio-browser.info" // имя, по которому DNS отдаёт все серверы radio-browser

    // Запасные серверы: их пробуем после серверов из DNS (или вместо них, если DNS не ответил). de1 - из документации API.
    // fi1 (Финляндия) в DNS и в /json/servers не значится, но отвечает, и каталог на нём свежий (проверено в декабре 2026):
    // со вторым сервером один сбой de1 не превращается в "сервер недоступен". Раньше здесь был de2, но с осени 2026
    // это просто второе имя de1 (тот же адрес 91.98.4.78) - от его сбоя не спасает.
    // Если серверы каталога поменяются, обновить список: https://api.radio-browser.info/
    val FALLBACK_SERVERS = listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info")

    // Сколько максимум может висеть полоса загрузки плейлиста/станции. Потом прячем её и показываем ошибку.
    // Должно быть больше, чем может занять перебор серверов, иначе полоса пропадёт раньше, чем придёт плейлист:
    // DNS (DNS_ATTEMPTS попыток с паузой DNS_RETRY_DELAY) + перебор серверов (SERVER_SEARCH_TIME)
    // + последний начатый запрос, который успел стартовать до конца перебора (NETWORK_CALL_TIMEOUT) + запас
    const val PROGRESS_TIMEOUT =
        DNS_ATTEMPTS * DNS_RETRY_DELAY + SERVER_SEARCH_TIME + NETWORK_CALL_TIMEOUT + 10_000L

    // Через сколько убрать уведомление, если радио стоит на паузе (или остановлено ошибкой)
    const val PAUSED_NOTIFICATION_TIMEOUT = 5 * 60_000L

    // Сколько показывать сообщение внизу экрана (Snackbar), если в нём есть кнопка ("Открыть", "Отменить").
    // Snackbar.LENGTH_LONG - меньше 3 секунд: прочитать успеваешь, а нажать - не всегда
    const val MESSAGE_WITH_BUTTON_MS = 5000
}