package xyz.mulegraph.shield

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import xyz.mulegraph.shield.ui.AppRoot
import xyz.mulegraph.shield.ui.ShieldTheme

class MainActivity : ComponentActivity() {
    private val openIndicator = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openIndicator.value = intent?.getStringExtra(EXTRA_INDICATOR)
        addOnNewIntentListener { it.getStringExtra(EXTRA_INDICATOR)?.let { id -> openIndicator.value = id } }
        setContent { ShieldTheme { AppRoot(repo, openIndicator) } }
    }

    companion object { const val EXTRA_INDICATOR = "indicator" }
}
