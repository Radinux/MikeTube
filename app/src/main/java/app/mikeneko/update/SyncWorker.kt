package app.mikeneko.update

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mikeneko.data.AccountSync
import java.util.concurrent.TimeUnit

/**
 * Envoie au compte ce qui n'est pas encore parti (4.7.0) : l'appli fermée juste après un changement, ou pas de
 * réseau à ce moment-là. Android le lance dès qu'il y a du réseau, même appli fermée, et réessaie s'il le faut.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when {
        AccountSync.flush(applicationContext) -> Result.success()
        runAttemptCount < 8 -> Result.retry()
        else -> Result.failure() // la prochaine ouverture de l'appli s'en charge
    }

    companion object {
        /** [delaySeconds] : le temps que l'appli l'envoie elle-même (ouverte, elle le fait après 2 s). */
        fun enqueue(context: Context, delaySeconds: Long = 0) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("compte_envoi", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
