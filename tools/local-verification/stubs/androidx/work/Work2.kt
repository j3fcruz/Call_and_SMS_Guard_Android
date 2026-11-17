package androidx.work
import java.util.concurrent.TimeUnit
class Data { fun getLong(key: String, default: Long): Long = default }
fun workDataOf(vararg pairs: Pair<String, Any?>): Data = Data()
enum class NetworkType { CONNECTED }
class Constraints { class Builder { fun setRequiredNetworkType(t: NetworkType): Builder = this; fun build(): Constraints = Constraints() } }
enum class ExistingWorkPolicy { REPLACE }
class OneTimeWorkRequest
class OneTimeBuilderHolder {
    fun setInitialDelay(d: Long, u: TimeUnit): OneTimeBuilderHolder = this
    fun setInputData(d: Data): OneTimeBuilderHolder = this
    fun setConstraints(c: Constraints): OneTimeBuilderHolder = this
    fun build(): OneTimeWorkRequest = OneTimeWorkRequest()
}
inline fun <reified W : ListenableWorker> OneTimeWorkRequestBuilder(): OneTimeBuilderHolder = OneTimeBuilderHolder()
