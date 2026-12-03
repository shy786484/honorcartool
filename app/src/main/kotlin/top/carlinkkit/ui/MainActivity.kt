package top.carlinkkit.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import top.carlinkkit.ui.screen.CarlinkScreen

/**
 * 主界面。
 *
 * 主题三态：跟随系统 / 日间 / 夜间，由右上角按钮循环切换（见 [ThemeStore]）。
 * Android 12+ 用系统动态取色；低版本用手写的浅/深两套。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ThemeStore.init(this)
        setContent { AppTheme { CarlinkScreen() } }
    }
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    // 主题模式是可变状态：切换后立即重组
    var mode by remember { mutableIntStateOf(ThemeStore.mode()) }
    ThemeModeHolder.mode = mode
    ThemeModeHolder.onChange = { next ->
        mode = next
        ThemeStore.setMode(next)
    }

    val dark = when (mode) {
        ThemeStore.LIGHT -> false
        ThemeStore.DARK -> true
        else -> systemDark
    }

    val scheme = when {
        android.os.Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        android.os.Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> darkColorScheme(
            primary = Color(0xFF9EC6FF),
            secondary = Color(0xFF7FD08A),
            background = Color(0xFF121316),
            surface = Color(0xFF1A1C20),
            surfaceVariant = Color(0xFF24272C),
            onSurface = Color(0xFFE4E6EA),
            onSurfaceVariant = Color(0xFFA9AEB8),
            outline = Color(0xFF4A4F57),
        )
        else -> lightColorScheme(
            primary = Color(0xFF1A6FE8),
            secondary = Color(0xFF2E7D32),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/**
 * 把主题模式暴露给界面层。
 *
 * 为什么不通过参数一路传：CarlinkScreen 的签名已经很长，
 * 而主题切换只影响右上角那一个按钮，用一个小持有器最省改动。
 */
object ThemeModeHolder {
    @Volatile
    var mode: Int = ThemeStore.FOLLOW_SYSTEM

    @Volatile
    var onChange: ((Int) -> Unit)? = null
}
