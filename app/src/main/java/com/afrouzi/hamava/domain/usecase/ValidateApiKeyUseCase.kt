/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.domain.usecase

import com.afrouzi.hamava.core.gemini.LiveConnectionTester
import com.afrouzi.hamava.data.model.DubError
import com.afrouzi.hamava.data.model.DubSettings
import javax.inject.Inject

class ValidateApiKeyUseCase @Inject constructor() {

    /** Returns null when dubbing works with this key and the network settings in [settings]. */
    suspend operator fun invoke(apiKey: String, settings: DubSettings): DubError? {
        if (apiKey.isBlank()) return DubError.ApiKeyMissing
        return LiveConnectionTester().test(apiKey, settings)?.let(DubError::from)
    }
}
