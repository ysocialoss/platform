package cc.ysocial.android.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import cc.ysocial.android.YsocialApp

class UpdateDownloadJob : JobService() {
    private val updater get() = (application as YsocialApp).updater

    override fun onStartJob(params: JobParameters): Boolean {
        val network = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) params.network else null
        updater.download(network, params.asked) { retry -> jobFinished(params, retry) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        updater.pauseDownload(params.asked)
        return true
    }

    private val JobParameters.asked get() = extras.getInt(EXTRA_ASKED) == 1

    companion object {
        private const val ID = 4201
        private const val EXTRA_ASKED = "asked"

        fun schedule(context: Context, asked: Boolean): Boolean {
            val job = JobInfo.Builder(ID, ComponentName(context, UpdateDownloadJob::class.java))
                .setRequiredNetworkType(if (asked) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED)
                .setExtras(PersistableBundle().apply { putInt(EXTRA_ASKED, if (asked) 1 else 0) })
                .build()
            return context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
