package kotlinx.coroutines.flow
interface Flow<out T>
fun <T, R> Flow<T>.map(transform: (T) -> R): Flow<R> = TODO()
