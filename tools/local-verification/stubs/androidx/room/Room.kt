package androidx.room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import kotlin.reflect.KClass
annotation class Entity(val tableName: String = "", val indices: Array<Index> = [])
annotation class Index(vararg val value: String, val unique: Boolean = false)
annotation class PrimaryKey(val autoGenerate: Boolean = false)
annotation class Dao
annotation class Query(val value: String)
annotation class Insert(val onConflict: Int = 1)
annotation class Database(val entities: Array<KClass<*>>, val version: Int, val exportSchema: Boolean = true)
object OnConflictStrategy { const val REPLACE = 1; const val IGNORE = 5 }
abstract class RoomDatabase {
    val openHelper: SupportSQLiteOpenHelper get() = TODO()
    fun runInTransaction(body: Runnable) {}
    fun close() {}
    class Builder<T : RoomDatabase> { fun openHelperFactory(f: SupportSQLiteOpenHelper.Factory): Builder<T> = this; fun build(): T = TODO() }
}
object Room { fun <T : RoomDatabase> databaseBuilder(c: android.content.Context, k: Class<T>, name: String): RoomDatabase.Builder<T> = TODO() }
annotation class Update
