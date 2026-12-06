package com.llpop.koil.widget

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.llpop.koil.MainActivity
import com.llpop.koil.R

/**
 * 长按桌面图标的「记一笔」快捷方式。
 *
 * 为什么是动态注册而不是 res/xml/shortcuts.xml 静态声明：
 * 静态声明的 `<intent>` 必须写死 `targetPackage`，而测试包（applicationId 后缀 `.test`）
 * 与正式版包名不同，写死了就有一边解析不到、快捷方式静默不出现。
 * 动态注册的 intent 由 `MainActivity::class.java` 现构，包名天然跟着当前变体走。
 *
 * 放在进程启动时发布一次：系统会持久化，卸载前一直在。
 */
internal object ShortcutPublisher {

    private const val ID_ADD_RECORD = "add_record"

    fun publish(context: Context) {
        val shortcut = ShortcutInfoCompat.Builder(context, ID_ADD_RECORD)
            .setShortLabel(context.getString(R.string.koil_shortcut_add_short))
            .setLongLabel(context.getString(R.string.koil_shortcut_add_long))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_add))
            .setIntent(
                Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_ADD_RECORD
                },
            )
            .setRank(0)
            .build()
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, listOf(shortcut)) }
    }
}
