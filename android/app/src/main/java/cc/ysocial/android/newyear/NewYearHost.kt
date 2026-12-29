package cc.ysocial.android.newyear

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import cc.ysocial.android.ui.errorMessage

@Composable
fun NewYearHost(newYear: NewYearController) {
    val context = LocalContext.current
    val season = newYear.season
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
