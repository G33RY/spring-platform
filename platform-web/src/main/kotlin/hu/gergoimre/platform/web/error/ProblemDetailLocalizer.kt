package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.ErrorType
import java.util.Locale

/**
 * Translates a problem's `detail` into the caller's language. [Problems] consults it for
 * every problem built from an [ErrorType]: a thrown
 * [hu.gergoimre.platform.core.error.PlatformException], each [FrameworkError] that
 * [FrameworkExceptionHandler] renders, and the problems a filter or Spring Security
 * handler writes. `code` stays the stable, language-independent key; only `detail`
 * changes.
 *
 * [localize] returns `null` when it has no translation, and the English detail is used.
 * The default bean ([DEFAULT]) always returns `null`.
 */
fun interface ProblemDetailLocalizer {
    /**
     * The `detail` for [type] in [locale], or `null` to keep the English one. [properties]
     * are the problem's own properties (a `PlatformException`'s `properties`, or e.g.
     * `field` for `request.malformed`), for message parameters.
     */
    fun localize(
        type: ErrorType,
        properties: Map<String, Any?>,
        locale: Locale,
    ): String?

    companion object {
        /** Keeps every English `detail`. */
        val DEFAULT = ProblemDetailLocalizer { _, _, _ -> null }
    }
}
