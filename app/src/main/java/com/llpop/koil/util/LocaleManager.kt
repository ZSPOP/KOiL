package com.llpop.koil.util

import com.llpop.koil.data.settings.AppSettings
import java.util.Locale

/**
 * Language resolution: maps the Language setting to a JVM/Android Locale.
 * SYSTEM follows the system default; simplified / traditional Chinese and English are explicit, used for a runtime Configuration override.
 */
object LocaleManager {

    fun resolve(lang: AppSettings.Language): Locale = when (lang) {
        AppSettings.Language.ZH_CN -> Locale.SIMPLIFIED_CHINESE
        AppSettings.Language.ZH_TW -> Locale.forLanguageTag("zh-TW")
        AppSettings.Language.EN -> Locale.ENGLISH
        AppSettings.Language.SYSTEM -> Locale.getDefault()
    }
}
