package androidx.sqlite.db
interface SupportSQLiteDatabase
interface SupportSQLiteOpenHelper {
    val writableDatabase: SupportSQLiteDatabase
    interface Factory
}
