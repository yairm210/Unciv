package com.unciv.models.metadata

import com.unciv.UncivGame
import java.util.Locale
import yairm210.purity.annotations.Readonly

/** Map Unciv language key to Java locale, for the purpose of getting a Collator for sorting.
 *  It is also used to list all available languages ([getSupportedLanguages]).
 *  Can translate Java [Locale] to/from an Unciv language as stored in [GameSettings] using [find] followed by [locale] or [languageName] calls.
 *
 *  - Effect depends on the Java libraries and may not always conform to expectations.
 *    If in doubt, debug and see what Locale instance you get and compare its properties with `Locale.getDefault()`.
 *    (`Collator.getInstance(LocaleCode.*.run { Locale(language, country) }) to Collator.getInstance()`, drill to both `rules`, compare hashes - if equal and other properties equal, then Java doesn't know your Language)
 *  - For languages without an easy predefined Locale, collation or numeric formats can be forced using [Unicode Extensions for BCP 47](https://www.unicode.org/reports/tr35/#Locale_Extension_Key_and_Type_Data).
 *
 *  @property name **Should** be the same as the translation file name with ' ', '_', '-', '(', ')' removed
 *  @property endonym The language's name in that language itself, for display in the language picker.
 *                    Fixed property of the language, not a translation: hardcoded, spelling per CLDR, first letter capitalized (except isiZulu).
 *                    If we ever want to display exonyms as well (e.g. "Allemand"/"Französisch" would be the french exonym for german and vice versa),
 *                    those would belong in the translation files.
 *  @property languageTag IETF BCP 47 language tag - see [forLanguageTag][Locale.forLanguageTag] or [Android reference][https://developer.android.com/reference/java/util/Locale#forLanguageTag(java.lang.String)]
 *                        Usually the ISO 639-1 code for the language, a dash, and the ISO 3166 code for the nation this is predominantly spoken in
 *  @property fastlaneFolder If set, it's used instead of the language part of [languageTag] as fastlane folder name. Query via [fastlaneFolder] method.
 *  @property languageName The Unciv language setting and file name, if different from [name]. Query via [languageName] method.
 */
enum class LocaleCode(
    val languageTag: String,
    val endonym: String,
    private val fastlaneFolder: String? = null,
    private val languageName: String? = null,
    val unused: Boolean = false
) {
    Afrikaans("af-ZA", "Afrikaans"),
    Arabic("ar-IQ", "العربية", unused = true),
    Bangla("bn-BD", "বাংলা"),
    Belarusian("be-BY", "Беларуская"),
    Bosnian("bs-BA", "Bosanski"),
    BrazilianPortuguese("pt-BR", "Português (Brasil)", languageName = "Brazilian_Portuguese"),
    Bulgarian("bg-BG", "Български"),
    Catalan("ca-ES", "Català"),
    Croatian("hr-HR", "Hrvatski"),
    Czech("cs-CZ", "Čeština"),
    Danish("da-DK", "Dansk", unused = true),
    Dutch("nl-NL", "Nederlands"),
    English("en-US", "English"),
    Esperanto("eo", "Esperanto"),
    Estonian("et-EE", "Eesti", unused = true),
    Filipino("fil-PH-u-co-search", "Filipino"),
    Finnish("fi-FI", "Suomi"),
    French("fr-FR", "Français"),
    Galician("gl-ES", "Galego"),
    German("de-DE", "Deutsch"),
    Greek("el-GR", "Ελληνικά"),
    Hindi("hi-IN", "हिन्दी"),
    Hungarian("hu-HU", "Magyar"),
    Indonesian("in-ID", "Bahasa Indonesia"),
    Italian("it-IT", "Italiano"),
    Japanese("ja-JP", "日本語"),
    Kazakh("kk-KZ", "Қазақ тілі", unused = true),
    Korean("ko-KR", "한국어"),
    Latin("la-IT", "Latina"),
    Latvian("lv-LV", "Latviešu", unused = true),
    Lithuanian("lt-LT", "Lietuvių"),
    Macedonian("mk-MK", "Македонски", unused = true),
    Malay("ms-MY", "Bahasa Melayu"),
    Maltese("mt-MT", "Malti"),
    Navajo("nv-US", "Diné bizaad"),
    Norwegian("no-NO", "Norsk"),
    NorwegianNynorsk("nn-NO", "Norsk nynorsk", unused = true),
    PersianPinglishDIN("fa-IR", "Fārsi (Pinglish-DIN)", languageName = "Persian_(Pinglish-DIN)"), // These might just fall back to default
    PersianPinglishUN("fa-IR", "Fārsi (Pinglish-UN)", languageName = "Persian_(Pinglish-UN)"),
    Polish("pl-PL", "Polski"),
    Portuguese("pt-PT", "Português (Portugal)"),
    Romanian("ro-RO", "Română"),
    Russian("ru-RU", "Русский"),
    Rusyn("rue-SK-u-kr-cyrl-latn-digit", "Русиньскый", fastlaneFolder = "rue"), // No specific locale exists, so use explicit cyrillic collation. Chose country with most speakers.
    Serbian("sr-RS", "Српски", unused = true),
    SimplifiedChinese("zh-CN", "简体中文", languageName = "Simplified_Chinese"),
    Slovak("sk-SK", "Slovenčina", unused = true),
    Spanish("es-ES", "Español"),
    Swedish("sv-SE", "Svenska"),
    Thai("th-TH", "ไทย"),
    TokiPona("tok", "Toki Pona", languageName = "Toki_Pona"),
    TraditionalChinese("zh-TW", "繁體中文", languageName = "Traditional_Chinese"),
    Turkish("tr-TR", "Türkçe"),
    Ukrainian("uk-UA", "Українська"),
    Vietnamese("vi-VN", "Tiếng Việt"),
    Zulu("zu-ZA", "isiZulu")
    ;

    @Readonly fun locale(): Locale = Locale.forLanguageTag(languageTag)
    @Readonly fun fastlaneFolder(): String = this.fastlaneFolder ?: locale().language
    @Readonly fun languageName(): String = this.languageName ?: name

    companion object {
        /** Find a LocaleCode for a [language] as stored in GameSettings */
        @Readonly
        fun find(language: String) =
            LocaleCode.entries.firstOrNull { it.languageName() == language }

        @Readonly
        private fun Locale.softEquals(other: Locale) = language == other.language && country == other.country

        /** Find a LocaleCode with translation file for a java [locale] */
        @Readonly
        // Don't use Locale.equals directly - ignore script, variant and extensions
        fun find(locale: Locale) =
            LocaleCode.entries.firstOrNull { !it.unused && it.locale().softEquals(locale) }

        /** Return the system default language as setting name = file name,
         *  but only if we support a translation, otherwise an empty string
         */
        fun getSystemLanguage(): String =
            find(UncivGame.Current.getDefaultLocale())?.takeUnless { it.unused }?.languageName().orEmpty()

        /** Get a Java Locale for a [language] as stored in GameSettings
         *
         *  Used by [TranslationCache.locale][com.unciv.models.translations.TranslationCache.locale], and in most cases using that cached instance is preferable.
         */
        @Readonly
        fun getLocale(language: String): Locale =
            find(language)?.locale() ?: Locale.getDefault()

        @Readonly
        fun getSupportedLanguages() =
            entries.asSequence().filterNot { it.unused }.map { it.languageName() }

        /** Get the fastlane folder name for a [language] as stored in GameSettings */
        fun fastlaneFolder(language: String) =
            find(language)?.fastlaneFolder() ?: "en"
    }
}
