package pl.winyl

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import pl.winyl.ui.Navigation
import pl.winyl.ui.WinylTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        // Po odtworzeniu aktywności system podaje ten sam intent jeszcze raz.
        if (savedInstanceState == null) finishLogin(intent)
        setContent { WinylTheme { Navigation(graph) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        finishLogin(intent)
    }

    private fun finishLogin(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(graph.login::finish)
    }
}
