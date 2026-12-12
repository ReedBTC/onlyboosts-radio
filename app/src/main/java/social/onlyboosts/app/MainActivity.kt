package social.onlyboosts.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import social.onlyboosts.app.ui.AppRoot
import social.onlyboosts.app.ui.OnlyBoostsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OnlyBoostsTheme {
                AppRoot()
            }
        }
    }
}
