package com.myproject.radiojourney.domain.model

/**
 * Сохранённая песня ("Мои песни") - модель domain слоя.
 *
 * @param title название так, как его прислала станция, обычно "Исполнитель - Песня"
 * @param stationName станция, на которой песня играла
 * @param savedAt когда сохранили (миллисекунды, System.currentTimeMillis)
 */
data class MySong(
    val title: String,
    val stationName: String,
    val savedAt: Long
)