/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.data.model

import com.afrouzi.hamava.core.gemini.LiveFailure

enum class DubStatus {
    IDLE,
    CONNECTING,
    ACTIVE_LISTENING,
    ACTIVE_SPEAKING,
    ERROR,
    PAUSED
}

sealed class DubError {
    object ApiKeyMissing : DubError()
    object ApiKeyInvalid : DubError()
    object QuotaExceeded : DubError()
    object RegionUnsupported : DubError()
    object ServiceUnavailable : DubError()
    object ConnectionFailed : DubError()
    data class AudioRecordError(val message: String) : DubError()
    data class AudioTrackError(val message: String) : DubError()
    data class MediaProjectionError(val message: String) : DubError()
    data class UnknownError(val message: String) : DubError()

    /** True when the fix is in Settings rather than simply trying again. */
    val isFixedInSettings: Boolean
        get() = this is ApiKeyMissing || this is ApiKeyInvalid || this is QuotaExceeded ||
            this is RegionUnsupported || this is ServiceUnavailable

    companion object {
        fun from(failure: LiveFailure): DubError = when (failure) {
            LiveFailure.KEY_INVALID -> ApiKeyInvalid
            LiveFailure.QUOTA_EXCEEDED -> QuotaExceeded
            LiveFailure.REGION_UNSUPPORTED -> RegionUnsupported
            LiveFailure.MODEL_UNAVAILABLE, LiveFailure.BAD_REQUEST -> ServiceUnavailable
            LiveFailure.INACTIVITY, LiveFailure.SERVER, LiveFailure.NETWORK -> ConnectionFailed
        }
    }

    fun getUserMessage(isPersian: Boolean = true): String {
        return when (this) {
            is ApiKeyMissing -> if (isPersian) "کلید Gemini API وارد نشده است" else "Gemini API key is missing"
            is ApiKeyInvalid -> if (isPersian) {
                "کلید Gemini API نامعتبر است. در تنظیمات کلید درست را وارد کنید یا کلید تازه بگیرید."
            } else {
                "The Gemini API key is not valid. Enter a correct key or create a new one in Settings."
            }
            is QuotaExceeded -> if (isPersian) {
                "سهمیه کلید Gemini تمام شده است. کمی بعد دوباره امتحان کنید یا کلید پشتیبان اضافه کنید."
            } else {
                "The Gemini key has run out of quota. Try again later or add a backup key."
            }
            is RegionUnsupported -> if (isPersian) {
                "گوگل این سرویس را در منطقه اینترنت شما ارائه نمی‌دهد. VPN را روشن کنید یا پروکسی را در تنظیمات وارد کنید."
            } else {
                "Google does not offer this service in your network's region. Turn on a VPN or set a proxy in Settings."
            }
            is ServiceUnavailable -> if (isPersian) {
                "سرویس ترجمه گوگل درخواست را نپذیرفت. مدل دیگری را در تنظیمات انتخاب کنید یا برنامه را به‌روز کنید."
            } else {
                "Google's translation service refused the request. Choose another model in Settings or update the app."
            }
            is ConnectionFailed -> if (isPersian) {
                "اتصال به گوگل برقرار نشد. اینترنت یا VPN خود را بررسی کنید و دوباره امتحان کنید."
            } else {
                "Could not connect to Google. Check your internet or VPN and try again."
            }
            is AudioRecordError -> if (isPersian) "ضبط صدا شروع نشد. مجوز میکروفون را بررسی کنید و دوباره از داخل برنامه شروع کنید." else "Audio capture could not start. Check the microphone permission and start again from the app."
            is AudioTrackError -> if (isPersian) "خطا در پخش صدا: $message" else "Audio playback error: $message"
            is MediaProjectionError -> if (isPersian) "ضبط صدای سیستم شروع نشد. دوباره شروع کنید و در پنجره اندروید اجازه دهید." else "System audio capture did not start. Start again and allow it in the Android dialog."
            is UnknownError -> if (isPersian) "خطای ناشناخته: $message" else "Unknown error: $message"
        }
    }
}

/** Something the user should know while dubbing goes on. */
sealed class DubNotice {
    /** An app is playing but no sound arrives. [appName] is known only with media access. */
    data class NoSourceSound(val appName: String?) : DubNotice()

    /** Fits the two lines Android gives a toast. */
    fun getShortMessage(isPersian: Boolean = true): String = when (this) {
        is NoSourceSound -> if (isPersian) {
            "${appName ?: "این برنامه"} احتمالاً اجازه ضبط صدا نمی‌دهد. برنامه دیگری را امتحان کنید."
        } else {
            "${appName ?: "This app"} probably does not allow sound capture. Try another app."
        }
    }

    fun getUserMessage(isPersian: Boolean = true): String = when (this) {
        is NoSourceSound -> if (isPersian) {
            "صدایی از ${appName ?: "برنامه در حال پخش"} به هم‌آوا نمی‌رسد. بعضی برنامه‌ها مثل کروم اجازه ضبط صدا نمی‌دهند. " +
                "ویدیو را در برنامه دیگری باز کنید یا منبع صدا را روی میکروفون بگذارید."
        } else {
            "No sound from ${appName ?: "the playing app"} reaches HamAva. Some apps, such as Chrome, do not allow capture. " +
                "Open the video in another app or switch the audio source to the microphone."
        }
    }
}

data class DubUiState(
    val status: DubStatus = DubStatus.IDLE,
    val latencyMs: Long = 0L,
    val error: DubError? = null,
    val notice: DubNotice? = null,
    val inputRms: Float = 0f,
    val outputRms: Float = 0f,
    val currentSettings: DubSettings = DubSettings(),
    val sessionDurationSeconds: Long = 0L,
    val subtitle: String = ""
)
