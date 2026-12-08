package com.bitmo

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private val BT_PERMS = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)

class MainActivity : ComponentActivity() {
    private val vm: WheelViewModel by viewModels()
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.btPermissionOk.value = hasBluetooth(); vm.retryLink()
    }

    private fun hasBluetooth(): Boolean = Build.VERSION.SDK_INT < 31 || BT_PERMS.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    /** Everything the app needs, asked once at startup (and again from the Connect page if the user declined). */
    private fun requestAll() {
        if (Build.VERSION.SDK_INT >= 31) {
            val need = BT_PERMS.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
            if (need.isNotEmpty()) permLauncher.launch(need.toTypedArray())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        vm.requestPermissions = { requestAll() }
        vm.btPermissionOk.value = hasBluetooth()
        requestAll()
        setContent { MaterialTheme(colorScheme = psColorScheme(), typography = appTypography()) {
                // plain Text() does not read the theme's font: set Inter explicitly for the whole app
                ProvideTextStyle(TextStyle(fontFamily = AppFont)) { App(vm) }
            } }
    }

    override fun onResume() { super.onResume(); hideBars(); vm.btPermissionOk.value = hasBluetooth(); vm.onResume() }
    override fun onPause() { vm.onPause(); super.onPause() }      // neutral inputs + sensors off whenever the app is not visible
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }

    private fun hideBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
fun App(vm: WheelViewModel) {
    var testOn by remember { mutableStateOf(false) }
    val mode = vm.mode.collectAsState().value
    val menu = vm.menuOpen.collectAsState().value
    val editing = vm.editing.collectAsState().value
    BackHandler(enabled = mode != AppMode.HOME) {
        when {
            vm.editing.value -> vm.setEditing(false)
            vm.menuOpen.value -> vm.menuOpen.value = false
            else -> vm.setMode(AppMode.HOME)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (mode == AppMode.HOME) HomeScreen(vm)
        else {
            if (mode == AppMode.GAMEPAD) GamepadScreen(vm) { vm.menuOpen.value = true }
            else WheelScreen(vm, plain = mode == AppMode.WHEEL_PLAIN) { vm.menuOpen.value = true }
            if (editing) EditBar(vm)
            else {
                if (testOn) TestPanel(vm) { testOn = false }
                if (menu) MenuOverlay(vm, testOn, { testOn = !testOn; vm.menuOpen.value = false }, { vm.homeCategory.value = Cat.SETTINGS; vm.setMode(AppMode.HOME) }, { vm.setEditing(true) })
            }
        }
    }
}
