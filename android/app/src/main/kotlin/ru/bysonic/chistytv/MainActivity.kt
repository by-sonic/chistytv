package ru.bysonic.chistytv

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import ru.bysonic.chistytv.ui.ChistyApp
import ru.bysonic.chistytv.ui.theme.ChistyTVTheme

class MainActivity : ComponentActivity() {
  private val vm: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Системные панели прозрачные, значки светлые или тёмные — по теме телефона.
    // Под кнопками навигации — фон приложения, а не белая подложка системы.
    val clear = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = clear, navigationBarStyle = clear)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    setContent { ChistyTVTheme { ChistyApp(vm, ::finish) } }
  }
}
