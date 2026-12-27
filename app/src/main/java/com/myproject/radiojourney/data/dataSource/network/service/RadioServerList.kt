package com.myproject.radiojourney.data.dataSource.network.service

import android.util.Log
import com.myproject.radiojourney.other.Constants.DNS_ATTEMPTS
import com.myproject.radiojourney.other.Constants.DNS_RETRY_DELAY
import com.myproject.radiojourney.other.Constants.DNS_SERVER_LIST_NAME
import com.myproject.radiojourney.other.Constants.DNS_TIMEOUT
import com.myproject.radiojourney.other.Constants.FALLBACK_SERVERS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Адреса серверов каталога radio-browser: к кому обращаться и в каком порядке.
 *
 * Автор API просит узнавать серверы через DNS: имя all.api.radio-browser.info даёт IP-адреса, а обратный DNS-запрос
 * по каждому из них - имя сервера (по IP-адресу https-запрос не пройдёт, сертификат выдан на имя).
 *
 * В некоторых сетях обратный запрос остаётся без ответа, и телефон ждёт его до 30 секунд. Раньше столько же ждал
 * и пользователь: серверы работали, а "Загрузка плейлиста" висела минуту. Теперь ждём не дольше DNS_TIMEOUT
 * и идём на запасные серверы (FALLBACK_SERVERS), а поиск продолжается в фоне: найденное пригодится следующим запросам.
 *
 * @Singleton - чтобы найденные серверы помнились, пока приложение работает, и не искались перед каждым запросом
 */
@Singleton
class RadioServerList @Inject constructor() {
    companion object {
        private const val TAG = "RadioServerList"
    }

    // Свой scope, а не scope вызывающего: DNS-запрос занимает поток, и прервать его нельзя.
    // Зато можно перестать его ждать - для этого он и запускается отдельно
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Set - потому что у одного сервера несколько IP-адресов (IPv4 и IPv6), и его имя приходит несколько раз.
    // CopyOnWrite - потому что записывают в него из одного потока, а читают из другого
    private val serversFromDns = CopyOnWriteArraySet<String>()

    private var searchJob: Job? = null

    /**
     * Серверы из DNS вперемешку (чтобы все приложения не нагружали один и тот же), за ними - запасные: при сбое одного
     * ответит другой. Список никогда не пустой.
     *
     * @param hasNetworkConnection подключён ли телефон к сети: без неё повторять DNS-запрос незачем
     */
    suspend fun getServers(hasNetworkConnection: () -> Boolean): List<String> {
        if (serversFromDns.isEmpty()) {
            // null - поиск уже идёт: его дождались или не дождались в прошлый раз, второй раз не ждём
            startSearch(hasNetworkConnection)?.let { search ->
                withTimeoutOrNull(DNS_TIMEOUT) { search.join() }
            }
        }
        Log.d(TAG, "Серверы из DNS: $serversFromDns")
        return (serversFromDns.shuffled() + FALLBACK_SERVERS).distinct()
    }

    // @Synchronized: список стран и плейлист запрашиваются одновременно, а искать серверы нужно один раз
    @Synchronized
    private fun startSearch(hasNetworkConnection: () -> Boolean): Job? {
        if (searchJob?.isActive == true) return null
        return scope.launch { searchServers(hasNetworkConnection) }.also { searchJob = it }
    }

    private suspend fun searchServers(hasNetworkConnection: () -> Boolean) {
        repeat(DNS_ATTEMPTS) { attempt ->
            try {
                for (address in InetAddress.getAllByName(DNS_SERVER_LIST_NAME)) {
                    // canonicalHostName делает обратный DNS-запрос. Если он не удался, вместо имени сервера
                    // возвращается IP-адрес - такие результаты пропускаем
                    val hostName = address.canonicalHostName
                    if (hostName != address.hostAddress) serversFromDns.add(hostName)
                }
            } catch (e: Exception) {
                // UnknownHostException - нет сети или DNS не ответил. Остальные - на всякий случай: в своём scope
                // непойманное исключение уронило бы приложение, а без DNS можно обойтись
                Log.d(TAG, "DNS: ${e.message}")
            }
            if (serversFromDns.isNotEmpty() || !hasNetworkConnection()) return
            if (attempt < DNS_ATTEMPTS - 1) delay(DNS_RETRY_DELAY)
        }
    }
}