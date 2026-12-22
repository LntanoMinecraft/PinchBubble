package com.lntano.pinchbubble.data

import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.LocaleList
import android.os.UserManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.lntano.pinchbubble.model.GestureConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ZH_CN("zh-CN"),
    EN("en"),
    ;

    companion object {
        fun fromLocaleList(locales: LocaleList?): AppLanguage {
            if (locales == null || locales.isEmpty) return SYSTEM
            val first = locales.get(0)?.language?.lowercase().orEmpty()
            return when {
                first.startsWith("zh") -> ZH_CN
                first.startsWith("en") -> EN
                else -> SYSTEM
            }
        }
    }
}

data class UiAppearance(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val paletteIndex: Int = 0,
)

data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
    val installed: Boolean = true,
)

object UiPreferences {
    private const val PREFS_NAME = "ui_appearance_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_PALETTE_INDEX = "palette_index"

    fun readAppearance(context: Context): UiAppearance {
        if (!isUserUnlocked(context)) return UiAppearance()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return UiAppearance(
            themeMode = ThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.key)),
            dynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, true),
            paletteIndex = prefs.getInt(KEY_PALETTE_INDEX, 0).coerceIn(0, 6),
        )
    }

    fun writeAppearance(context: Context, appearance: UiAppearance) {
        if (!isUserUnlocked(context)) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, appearance.themeMode.key)
            .putBoolean(KEY_DYNAMIC_COLOR, appearance.dynamicColor)
            .putInt(KEY_PALETTE_INDEX, appearance.paletteIndex.coerceIn(0, 6))
            .apply()
    }

    fun readLanguage(context: Context): AppLanguage {
        return runCatching {
            val lm = context.getSystemService(LocaleManager::class.java)
            AppLanguage.fromLocaleList(lm?.applicationLocales)
        }.getOrDefault(AppLanguage.SYSTEM)
    }

    fun applyLanguage(context: Context, language: AppLanguage) {
        runCatching {
            val lm = context.getSystemService(LocaleManager::class.java) ?: return
            lm.applicationLocales = if (language.tag.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(language.tag)
            }
        }
    }

    fun resolveDefaultLauncherPackage(context: Context): String? {
        return runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager
                .resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo
                ?.packageName
        }.getOrNull()
    }

    /**
     * 仅通过 ACTION_MAIN / CATEGORY_LAUNCHER 加载桌面可启动应用列表（免 QUERY_ALL_PACKAGES）。
     */
    suspend fun loadLaunchableApps(context: Context): List<InstalledAppEntry> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching {
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())

            val homePackage = resolveDefaultLauncherPackage(context)
            val seen = HashSet<String>(resolved.size)
            val list = ArrayList<InstalledAppEntry>(resolved.size)

            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == GestureConfig.MODULE_PACKAGE ||
                    pkg == GestureConfig.SYSTEMUI_PACKAGE ||
                    pkg == homePackage
                ) {
                    continue
                }
                if (!seen.add(pkg)) continue
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching { drawableToBitmap(info.loadIcon(pm)) }.getOrNull()
                list.add(InstalledAppEntry(packageName = pkg, label = label, icon = icon))
            }
            list.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            list
        }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int = 96): ImageBitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }

    private fun isUserUnlocked(context: Context): Boolean {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        return um?.isUserUnlocked != false
    }
}
