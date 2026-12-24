package com.myproject.radiojourney.presentation.firstScreen

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.drawable.Animatable
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.myproject.radiojourney.R
import com.myproject.radiojourney.databinding.LayoutFirstScreenLoadingBinding
import com.myproject.radiojourney.presentation.common.InfoDialog
import com.myproject.radiojourney.presentation.common.PermissionSessionState
import com.myproject.radiojourney.presentation.common.collectWhenStarted
import com.myproject.radiojourney.presentation.common.navigateSafely
import com.myproject.radiojourney.presentation.common.showPermissionDeniedDialog
import com.myproject.radiojourney.presentation.common.showPermissionRationale
import com.myproject.radiojourney.presentation.common.showRetryDialog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Приветственный экран: показывается только при первом запуске, пока скачивается список стран для карты.
 *
 * Что здесь происходит: полоса прогресса загрузки стран (WorkManager), кнопка "Start journey",
 * а после неё - объяснение и запрос разрешения на местоположение. Отказ не мешает войти: карта работает и без него.
 *
 * Если первый экран уже пройден, он больше не открывается: стартовый экран выбирает MainActivity
 * (раньше - BaseAuthFragmentAbstract, который переходил на карту прямо в onCreate этого фрагмента)
 */
@AndroidEntryPoint
class FirstScreenLoadingFragment : Fragment() {
    companion object {
        private const val TAG = "FirstScreenLoading"
    }

    private var countryListIsNotEmpty = false

    // VIEW BINDING -> 1. Объявляем переменную. This property is only valid between onCreateView and onDestroyView
    private var binding: LayoutFirstScreenLoadingBinding? = null
    private val viewModel by viewModels<FirstScreenLoadingViewModel>()
    private lateinit var infoDialog: InfoDialog

    // Окно "сервер не отвечает" с кнопкой "Повторить" (см. showServerErrorDialog). null - сейчас не показано
    private var serverErrorDialog: AlertDialog? = null

    // Какие разрешения уже запрашивали за этот запуск приложения (см. PermissionSessionState)
    @Inject
    lateinit var permissionSessionState: PermissionSessionState

    // Оформим запрос на PERMISSION, если он не был дан в предыдущий раз
    // !!! Т.к. запросов много, а не один, мы пишем .RequestMultiplePermissions() вместо .RequestPermission()
    // Т.обр., в лямбду к нам залетает не boolean, а map. ключом этого map будет string (наши permissions), а второе значение - это boolean
    // Следовательно, для обращения к определенному PERMISSION, мы обращаемся к нему по ключу типа permissionsMap[...] == true
    // Регистрируется полем класса: Activity Result API требует регистрации до создания фрагмента (раньше - в onViewCreated).
    // Разрешение на уведомления приложению не нужно (см. AndroidManifest.xml), а FOREGROUND_SERVICE выдаётся при установке
    private val requestLocationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissionsMap ->
            if (permissionsMap[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
                // Если дано одно из разрешений, открываем следующий фрагмент
                openHomeRadio()
            } else {
                // Объясняем, что изменится без разрешения (раньше был Toast с текстом прямо в коде, без перевода),
                // и всё равно пускаем пользователя дальше: карта и радио работают и без местоположения.
                // Раньше отказ оставлял его на первом экране, и войти в приложение было нельзя
                requireContext().showPermissionDeniedDialog(
                    R.string.permission_location_title,
                    R.string.permission_location_denied_text,
                    isPermanentlyDenied = !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION),
                    onDismiss = { openHomeRadio() }
                )
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        // VIEW BINDING -> 2. Инициализация
        binding = LayoutFirstScreenLoadingBinding.inflate(inflater, container, false)
        return binding?.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Переход на контент в случае успешной аутентификации
        viewLifecycleOwner.collectWhenStarted(viewModel.signedIn) {
            // Если одно из разрешений уже есть, открываем HomeRadioFragment
            if (isLocationPermissionGranted()) {
                openHomeRadio()
            } else {
                // Сначала объясняем, зачем приложению местоположение, и только потом показываем системное окно.
                // Объяснение показываем один раз за запуск приложения (см. PermissionSessionState)
                val launchSystemRequest = {
                    requestLocationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
                }

                if (permissionSessionState.isFirstRequestInSession(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                    // "Не сейчас" - сразу на карту без разрешения, как и обещает текст окна. Раньше пользователь оставался
                    // на первом экране, а повторное нажатие кнопки сразу показывало системный запрос, от которого он отказался
                    requireContext().showPermissionRationale(
                        R.string.permission_location_title,
                        R.string.permission_location_text,
                        onNotNow = { openHomeRadio() },
                        onContinue = launchSystemRequest
                    )
                } else {
                    launchSystemRequest()
                }
            }
        }

        infoDialog = InfoDialog(requireContext())

        binding?.buttonLogIn?.setOnClickListener { button ->
            if (!countryListIsNotEmpty) {
                Log.d(TAG, "При нажатии на кнопку обнаружилось, что список кодов стран пустой")
                // Показываем диалоговое окно о проблеме с сервером
                infoDialog.show(R.string.dialogPleaseWait_title2, R.string.dialogPleaseWait_text2)
            } else {
                // Кнопка срабатывает один раз. При быстром двойном нажатии второе открывало системный запрос поверх окна
                // с объяснением: после ответа открывалась карта, а окно оставалось висеть над ней, и нажатие в нём
                // роняло приложение. При новом открытии экрана onViewCreated назначит обработчик снова
                button.setOnClickListener(null)
                viewModel.onLoginClicked()
            }
        }

        // Подписываемся на локальную БД с помощью CountryListFlow (либо CountryListLiveData), аналогично подписке в HomeRadioFragment
        // Для того, чтобы знать, пустая ли база данных. По окончанию первого кеширования или же при последующих запусках покажем кнопку для входа, чтобы не ждать
        subscribeOnFlow()
    }

    // Мерцание "звука" у магнитолы (drawable/logo_radiojourney_animated.xml). Сама картинка анимацию не запускает -
    // её нужно включить. Animatable - общий интерфейс анимированных картинок: start() и stop().
    // Включаем, когда экран становится видимым, и выключаем, когда он скрыт: незачем крутить анимацию,
    // которую никто не видит (например, приложение свернули)
    override fun onStart() {
        super.onStart()
        (binding?.iconAppRadioImage?.drawable as? Animatable)?.start()
    }

    override fun onStop() {
        (binding?.iconAppRadioImage?.drawable as? Animatable)?.stop()
        super.onStop()
    }

    private fun isLocationPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    private fun openHomeRadio() {
        navigateSafely(R.id.action_firstScreenLoadingFragment_to_homeRadioFragment)
    }

    private fun subscribeOnFlow() {
        // Горизонтальная полоса прогресса загрузки списка стран (раньше - бродкаст из ProgressForegroundService)
        viewLifecycleOwner.collectWhenStarted(viewModel.countryCacheProgress) { progress ->
            binding?.progressBarHorizontal?.progress = progress
        }

        // viewLifecycleOwner, а не сам фрагмент: подписка живёт, пока существует экран (view), и не копится при возврате на фрагмент.
        // STARTED - когда экран не виден, данные не собираем (рекомендация developer.android.com для repeatOnLifecycle)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {

                viewModel.hasCountries.collect { hasCountries ->
                    if (hasCountries) {
                        Log.d(TAG, "Список стран в базе НЕ пустой - показываем кнопку входа")
                        countryListIsNotEmpty = true
                        binding?.buttonLogIn?.isVisible = true
                        binding?.progressBarHorizontal?.isVisible = false
                    }
                }
            }
        }

        // Сообщение о проблеме - только когда она действительно есть: загрузка не удалась или не может начаться без интернета.
        // Раньше его показывал таймер через 7 секунд после открытия экрана, если стран ещё нет. Первая загрузка часто
        // идёт дольше, и "сервер не работает" мелькало и тут же исчезало, хотя всё было в порядке
        viewLifecycleOwner.collectWhenStarted(viewModel.countryListProblem) { problem ->
            when (problem) {
                FirstScreenLoadingViewModel.CountryListProblem.SERVER_UNAVAILABLE -> {
                    infoDialog.hide()
                    showServerErrorDialog()
                }
                // "Нет интернета" закрывается само, когда сеть появится: загрузка в WorkManager ждёт сеть и начнётся сама
                FirstScreenLoadingViewModel.CountryListProblem.NO_NETWORK -> {
                    hideServerErrorDialog()
                    infoDialog.show(
                        R.string.serverError_noNetwork_title,
                        R.string.serverError_noNetwork_text
                    )
                }

                null -> {
                    infoDialog.hide()
                    hideServerErrorDialog()
                }
            }
        }
    }

    // Сервер не дал список стран. Без него войти на карту нельзя, поэтому в окне есть кнопка "Повторить"
    // (см. showRetryDialog в presentation/common/Dialogs.kt). Раньше было окно "попробуйте позже" без кнопки -
    // помогал только перезапуск приложения
    private fun showServerErrorDialog() {
        if (serverErrorDialog?.isShowing == true) return
        serverErrorDialog = requireContext().showRetryDialog(
            R.string.serverError_notResponding_title,
            R.string.serverError_notResponding_text
        ) { viewModel.retryCountryList() }
    }

    private fun hideServerErrorDialog() {
        serverErrorDialog?.dismiss()
        serverErrorDialog = null
    }

    // VIEW BINDING -> 3. onDestroyView()
    override fun onDestroyView() {
        // Открытые диалоги нужно закрыть вместе с экраном, иначе WindowLeaked
        infoDialog.dismiss()
        hideServerErrorDialog()
        super.onDestroyView()
        binding = null
    }
}