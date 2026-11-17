package androidx.work
import android.content.Context
import java.util.concurrent.TimeUnit
class WorkerParameters
abstract class ListenableWorker(val applicationContext: Context, p: WorkerParameters) {
    val inputData: Data = Data()
    sealed class Result { companion object { fun success(): Result = TODO(); fun retry(): Result = TODO(); fun failure(): Result = TODO() } }
}
abstract class Worker(context: Context, p: WorkerParameters) : ListenableWorker(context, p) { abstract fun doWork(): Result }
enum class ExistingPeriodicWorkPolicy { KEEP }
class PeriodicWorkRequest
class PeriodicWorkRequestBuilderHolder { fun build(): PeriodicWorkRequest = TODO() }
inline fun <reified W : ListenableWorker> PeriodicWorkRequestBuilder(interval: Long, unit: TimeUnit): PeriodicWorkRequestBuilderHolder = TODO()
class WorkManager { fun enqueueUniquePeriodicWork(n: String, p: ExistingPeriodicWorkPolicy, r: PeriodicWorkRequest) {}
    fun enqueueUniqueWork(n: String, p: ExistingWorkPolicy, r: OneTimeWorkRequest) {}
    companion object { fun getInstance(c: Context): WorkManager = TODO() } }
