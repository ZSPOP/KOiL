package com.llpop.koil

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression test of placeholder formatting across the whole string inventory.
 *
 * Background: the detail page's year switched to `stringResource(R.string.koil_detail_year, y)`,
 * but the resource declares `%1$d` while y is a String → String.format throws
 * IllegalFormatConversionException: d != java.lang.String,
 * so the user crashes on the **first frame** of tapping "fuel price database · view" to enter the detail page, and always (the year chip renders whenever the library has records).
 * Such errors cannot be caught at compile time (vararg Any) and only blow up at runtime, so every string resource is swept here in one go:
 * each resource is fed a fake value of the type its own placeholder declares, and any key that throws fails the test.
 *
 * Three languages are covered: values (English default), values-zh, values-zh-rTW.
 */
@RunWith(RobolectricTestRunner::class)
// SDK 34: Robolectric 4.17 on SDK 35+ goes through ApplicationSharedMemory, and JDK 21's FileDescriptor
// reflection is blocked by the module system (RuntimeException: Failed to interact with raw FileDescriptor internals),
// which is unrelated to this test; what is validated here is resource string formatting, so the SDK version does not change the conclusion
@Config(sdk = [34], application = Application::class)
class StringFormatTest {

    /** Positional placeholders such as `%1$s` / `%2$.2f` / `%3$d` */
    private val placeholder = Regex("""%(\d+)\$[-#+0-9.]*([a-zA-Z])""")

    private fun checkAllStrings(context: Context, tag: String): List<String> {
        val failures = mutableListOf<String>()
        val fields = R.string::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        fields.forEach { field ->
            val id = field.getInt(null)
            val raw = runCatching { context.getString(id) }.getOrNull() ?: return@forEach
            val matches = placeholder.findAll(raw).toList()
            if (matches.isEmpty()) return@forEach

            val argsCount = matches.maxOf { it.groupValues[1].toInt() }
            val args = arrayOfNulls<Any>(argsCount)
            for (m in matches) {
                val index = m.groupValues[1].toInt() - 1
                // %x / %c / %b are unused in this project; if one appears it is left blank and the common error report below catches it instead of skipping silently
                args[index] = when (m.groupValues[2].lowercase()) {
                    "s" -> "sample"
                    "d" -> 7
                    "f" -> 7.5
                    else -> null
                }
            }
            if (args.any { it == null }) {
                failures += "[$tag] ${field.name}: placeholder indices are not contiguous → $raw"
                return@forEach
            }
            try {
                context.getString(id, *args)
            } catch (e: Throwable) {
                failures += "[$tag] ${field.name}: ${e::class.java.simpleName} ${e.message} → $raw"
            }
        }

        // plurals are swept too: quantity=1 checks the one/other branches, quantity=2 checks the other branch
        val pluralFields = R.plurals::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        for (field in pluralFields) {
            val id = field.getInt(null)
            for (quantity in intArrayOf(1, 2)) {
                val raw = runCatching { context.resources.getQuantityString(id, quantity) }.getOrNull() ?: continue
                val matches = placeholder.findAll(raw).toList()
                if (matches.isEmpty()) continue

                val argsCount = matches.maxOf { it.groupValues[1].toInt() }
                val args = arrayOfNulls<Any>(argsCount)
                for (m in matches) {
                    val index = m.groupValues[1].toInt() - 1
                    args[index] = when (m.groupValues[2].lowercase()) {
                        "s" -> "sample"
                        "d" -> 7
                        "f" -> 7.5
                        else -> null
                    }
                }
                if (args.any { it == null }) {
                    failures += "[$tag] ${field.name}[q=$quantity]: placeholder indices are not contiguous → $raw"
                    continue
                }
                try {
                    context.resources.getQuantityString(id, quantity, *args)
                } catch (e: Throwable) {
                    failures += "[$tag] ${field.name}[q=$quantity]: ${e::class.java.simpleName} ${e.message} → $raw"
                }
            }
        }
        return failures
    }

    @Test
    fun `every simplified Chinese string formats by its placeholder types`() {
        val failures = checkAllStrings(ApplicationProvider.getApplicationContext(), "zh-CN")
        assertTrue("there is a string that crashes on formatting:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @Config(sdk = [34], qualifiers = "en", application = Application::class)
    fun `every English string formats by its placeholder types`() {
        val failures = checkAllStrings(ApplicationProvider.getApplicationContext(), "en")
        assertTrue("there is a string that crashes on formatting:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rTW", application = Application::class)
    fun `every traditional Chinese string formats by its placeholder types`() {
        val failures = checkAllStrings(ApplicationProvider.getApplicationContext(), "zh-TW")
        assertTrue("there is a string that crashes on formatting:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * Direct regression of the detail page's year chip: the argument is a year string (state.years: List<String>),
     * so the resource must use %s and the formatted result must keep the year digits.
     */
    @Test
    fun `the year chip formats with a string placeholder`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val text = context.getString(R.string.koil_detail_year, "2026")
        assertTrue("the year was not carried in: $text", text.contains("2026"))
    }
}
