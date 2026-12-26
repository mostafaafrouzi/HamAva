/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.afrouzi.hamava.data.model.DubError
import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.DubTone
import com.afrouzi.hamava.domain.repository.SettingsRepositoryInterface
import com.afrouzi.hamava.domain.usecase.ValidateApiKeyUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ValidationStatus {
    IDLE,
    VALIDATING,
    SUCCESS,
    FAILED
}

data class SettingsUiState(
    val settings: DubSettings = DubSettings(),
    val apiKeyInput: String = "",
    val fallbackKeysInput: String = "",
    val proxyTypeInput: String = "NONE",
    val proxyHostInput: String = "",
    val proxyPortInput: String = "",
    val validationStatus: ValidationStatus = ValidationStatus.IDLE,
    val validationError: DubError? = null,
    val fallbackValidationStatus: ValidationStatus = ValidationStatus.IDLE,
    /** Null together with FAILED means no key was entered. */
    val fallbackValidationError: DubError? = null,
    val fallbackValidCount: Int = 0,
    val fallbackTestedCount: Int = 0
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepositoryInterface,
    private val validateApiKeyUseCase: ValidateApiKeyUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                _uiState.update { current ->
                    current.copy(
                        settings = settings,
                        apiKeyInput = if (current.apiKeyInput.isBlank()) settings.apiKey else current.apiKeyInput,
                        fallbackKeysInput = if (current.fallbackKeysInput.isBlank()) settings.fallbackApiKeys.joinToString("\n") else current.fallbackKeysInput,
                        proxyTypeInput = settings.proxyType,
                        proxyHostInput = if (current.proxyHostInput.isBlank()) settings.proxyHost else current.proxyHostInput,
                        proxyPortInput = if (current.proxyPortInput.isBlank() && settings.proxyPort > 0) settings.proxyPort.toString() else current.proxyPortInput
                    )
                }
            }
        }
    }

    fun onApiKeyChanged(newKey: String) {
        _uiState.update {
            it.copy(
                apiKeyInput = newKey,
                validationStatus = ValidationStatus.IDLE
            )
        }
    }

    fun onFallbackKeysChanged(text: String) {
        _uiState.update {
            it.copy(
                fallbackKeysInput = text,
                fallbackValidationStatus = ValidationStatus.IDLE
            )
        }
    }

    fun onProxyHostChanged(host: String) {
        _uiState.update { it.copy(proxyHostInput = host) }
    }

    fun onProxyPortChanged(port: String) {
        _uiState.update { it.copy(proxyPortInput = port) }
    }

    fun onProxyTypeChanged(type: String) {
        _uiState.update { it.copy(proxyTypeInput = type) }
    }

    fun saveApiKey() {
        val key = _uiState.value.apiKeyInput.trim()
        viewModelScope.launch {
            settingsRepository.updateApiKey(key)
        }
    }

    fun saveFallbackKeys() {
        val keys = typedFallbackKeys()
        viewModelScope.launch {
            settingsRepository.updateFallbackApiKeys(keys)
        }
    }

    fun saveProxySettings() {
        val type = _uiState.value.proxyTypeInput
        val host = _uiState.value.proxyHostInput.trim()
        val port = _uiState.value.proxyPortInput.toIntOrNull() ?: 0
        viewModelScope.launch {
            settingsRepository.updateProxySettings(type, host, port)
        }
    }

    fun toggleFloatingOverlay(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateEnableFloatingOverlay(enabled)
        }
    }

    fun toggleSubtitles(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateEnableSubtitles(enabled)
        }
    }

    fun selectDubTone(tone: DubTone) {
        viewModelScope.launch {
            settingsRepository.updateDubTone(tone)
        }
    }

    fun toggleAec(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateEnableAec(enabled)
        }
    }

    fun toggleSilenceSuppression(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateSilenceSuppression(enabled)
        }
    }

    fun toggleLowLatencyMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateLowLatencyMode(enabled)
        }
    }

    fun updateOriginalVolume(volume: Float) {
        viewModelScope.launch {
            settingsRepository.updateOriginalAudioVolume(volume)
        }
    }

    fun testConnection() {
        val key = _uiState.value.apiKeyInput.trim()
        _uiState.update { it.copy(validationStatus = ValidationStatus.VALIDATING) }
        viewModelScope.launch {
            val error = validateApiKeyUseCase(key, settingsWithTypedProxy())
            if (error == null) settingsRepository.updateApiKey(key)
            _uiState.update {
                it.copy(
                    validationStatus = if (error == null) ValidationStatus.SUCCESS else ValidationStatus.FAILED,
                    validationError = error
                )
            }
        }
    }

    fun testFallbackKeys() {
        val keys = typedFallbackKeys()
        if (keys.isEmpty()) {
            _uiState.update {
                it.copy(
                    fallbackValidationStatus = ValidationStatus.FAILED,
                    fallbackValidationError = null
                )
            }
            return
        }
        _uiState.update { it.copy(fallbackValidationStatus = ValidationStatus.VALIDATING) }
        viewModelScope.launch {
            val settings = settingsWithTypedProxy()
            // One at a time: the free tier refuses several sessions at once.
            val errors = keys.map { validateApiKeyUseCase(it, settings) }
            val validCount = errors.count { it == null }
            if (validCount > 0) settingsRepository.updateFallbackApiKeys(keys)
            _uiState.update {
                it.copy(
                    fallbackValidationStatus =
                        if (validCount > 0) ValidationStatus.SUCCESS else ValidationStatus.FAILED,
                    fallbackValidationError = errors.firstOrNull { error -> error != null },
                    fallbackValidCount = validCount,
                    fallbackTestedCount = keys.size
                )
            }
        }
    }

    private fun typedFallbackKeys(): List<String> = _uiState.value.fallbackKeysInput
        .split("\n", ",")
        .map { it.trim() }
        .filter { it.isNotBlank() }

    /** Tests use the proxy on screen, so it can be tried before it is saved. */
    private fun settingsWithTypedProxy(): DubSettings = _uiState.value.run {
        settings.copy(
            proxyType = proxyTypeInput,
            proxyHost = proxyHostInput.trim(),
            proxyPort = proxyPortInput.toIntOrNull() ?: 0
        )
    }

    fun selectModel(model: String) {
        viewModelScope.launch {
            settingsRepository.updateModel(model)
        }
    }

    fun selectAppTheme(theme: String) {
        viewModelScope.launch {
            settingsRepository.updateAppTheme(theme)
        }
    }

    fun selectAppLanguage(lang: String) {
        viewModelScope.launch {
            settingsRepository.updateAppLanguage(lang)
        }
    }
}
