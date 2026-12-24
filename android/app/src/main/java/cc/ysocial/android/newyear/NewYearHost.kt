package cc.ysocial.android.newyear

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import cc.ysocial.android.ui.errorMessage

/** What New Year's Eve lays over the app: the rocket builder, the show and the confetti. */
@Composable
fun NewYearHost(newYear: NewYearController) {
    val context = LocalContext.current
    val season = newYear.season
    // The season may have been read only after the session was, and the builder closes before midnight.
    LaunchedEffect(newYear.viewerId, season?.midnight, season?.builder) { newYear.load() }
    newYear.error?.let {
        LaunchedEffect(it) {
            Toast.makeText(context, errorMessage(context, it), Toast.LENGTH_LONG).show()
            newYear.errorShown()
        }
    }
    RocketSheet(newYear)
    LocalNewYearConfetti.current?.Layer()
    NewYearShowOverlay(newYear)
}
