package cc.ysocial.android.update

enum class UpdateOffer { Ask, Download, Wait }

fun updateOffer(downloaded: Boolean, metered: Boolean, snoozed: Boolean, required: Boolean): UpdateOffer = when {
    snoozed && !required -> UpdateOffer.Wait
    downloaded || metered -> UpdateOffer.Ask
    else -> UpdateOffer.Download
}

fun canOffer(step: UpdateStep, asking: Boolean): Boolean =
    !asking && (step == UpdateStep.Ready || step == UpdateStep.Downloaded || step is UpdateStep.Failed)
