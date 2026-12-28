package be.elbejjati.camera.diagnostic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import be.elbejjati.camera.diagnostic.phone.LaunchWatch
import be.elbejjati.camera.diagnostic.ui.Paragraph
import be.elbejjati.camera.diagnostic.ui.Title
import be.elbejjati.camera.diagnostic.ui.theme.DiagnosticTheme
import be.elbejjati.camera.diagnostic.ui.theme.Tones
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * S'ouvre à la place de l'app photo pendant l'étape « Lancement », y compris téléphone verrouillé. Elle ne montre qu'un
 * message : rien du diagnostic n'est lisible sans déverrouiller.
 */
@AndroidEntryPoint
class CameraEntryActivity : ComponentActivity() {
    @Inject
    lateinit var launchWatch: LaunchWatch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        launchWatch.record(intent.action.orEmpty())
        setContent {
            DiagnosticTheme {
                Column(
                    Modifier.fillMaxSize().background(Tones.Ground).safeDrawingPadding().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Title(stringResource(R.string.entry_title))
                    Paragraph(stringResource(R.string.entry_body))
                }
            }
        }
    }
}
