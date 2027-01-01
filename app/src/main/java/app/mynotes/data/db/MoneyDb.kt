package app.mynotes.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import app.mynotes.domain.Every
import app.mynotes.domain.MoneyKind
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * One income, expense or transfer. The day is a date of the calendar and not a moment, so that a purchase
 * stays on its day, in its month and in its year wherever the phone travels.
 */
@Serializable
@Entity(tableName = "money_entries", indices = [Index("day"), Index("repeatId")])
data class MoneyEntry(
    @PrimaryKey val id: String,
    /** Position in [MoneyKind]. */
    val kind: Int,
    /** In the smallest unit of [currency]. Only a corrected balance can be negative. */
    val amount: Long,
    val currency: String,
    val category: String? = null,
    val account: String,
    val toAccount: String? = null,
    /** What arrived, if that is not the same as what was sent: money was exchanged, or there was a fee. */
    val toAmount: Long? = null,
    val toCurrency: String? = null,
    val day: Int,
    val minute: Int,
    val note: String = "",
    val description: String = "",
    val tags: String = "",
    /** A file in the store of attachments. */
    val photo: String? = null,
    val favorite: Boolean = false,
    val repeatId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val type get() = MoneyKind.entries.getOrElse(kind) { MoneyKind.EXPENSE }
    val date: LocalDate get() = LocalDate.ofEpochDay(day.toLong())
}

/** A category or an account. The ones that come with the app have no name until the user gives them one, so they follow the language. */
@Serializable
@Entity(tableName = "money_names")
data class MoneyName(@PrimaryKey val id: String, val type: Int, val name: String = "", val icon: String, val position: Int, /** Removed from the choices, but old entries still use it. */ val hidden: Boolean = false) {
    companion object { const val INCOME = 0; const val EXPENSE = 1; const val ACCOUNT = 2 }
}

/** An entry that is made again by itself. It copies the latest entry that belongs to it. */
@Serializable
@Entity(tableName = "money_repeats")
data class MoneyRepeat(@PrimaryKey val id: String, val every: Int, val anchor: Int, val next: Int) { val rule get() = Every.entries.getOrElse(every) { Every.MONTH } }

data class Balance(val account: String, val currency: String, val amount: Long)
class MoneyPhoto(val id: String, val photo: String)

@Dao
interface MoneyDao {
    @Query("SELECT * FROM money_entries WHERE day >= :from AND day < :to ORDER BY day DESC, minute DESC, createdAt DESC") fun observe(from: Int, to: Int): Flow<List<MoneyEntry>>
    @Query("SELECT * FROM money_entries ORDER BY day DESC, minute DESC, createdAt DESC") fun observeAll(): Flow<List<MoneyEntry>>
    @Query("SELECT * FROM money_entries ORDER BY day, minute, createdAt") suspend fun all(): List<MoneyEntry>
    @Query("SELECT * FROM money_entries WHERE id = :id") suspend fun get(id: String): MoneyEntry?
    @Query("SELECT MIN(day) FROM money_entries") fun observeFirst(): Flow<Int?>
    @Query("SELECT COUNT(*) FROM money_entries") suspend fun count(): Int
    @Query("SELECT * FROM money_entries WHERE favorite = 1 ORDER BY updatedAt DESC LIMIT 30") fun observeFavorites(): Flow<List<MoneyEntry>>
    @Query("SELECT * FROM money_entries WHERE repeatId = :id ORDER BY day DESC, updatedAt DESC LIMIT 1") suspend fun latest(id: String): MoneyEntry?
    @Query("SELECT DISTINCT tags FROM money_entries WHERE tags != ''") suspend fun tags(): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(e: MoneyEntry)
    @Query("DELETE FROM money_entries WHERE id = :id") suspend fun delete(id: String)

    /** Money that is still to come does not count yet. */
    @Query("""SELECT account, currency, SUM(amount) AS amount FROM (
        SELECT account, currency, CASE WHEN kind IN (1, 2) THEN -amount ELSE amount END AS amount FROM money_entries WHERE day <= :today
        UNION ALL SELECT toAccount, COALESCE(toCurrency, currency), COALESCE(toAmount, amount) FROM money_entries WHERE kind = 2 AND day <= :today) GROUP BY account, currency""")
    fun observeBalances(today: Int): Flow<List<Balance>>

    @Query("SELECT * FROM money_names ORDER BY position, id") fun observeNames(): Flow<List<MoneyName>>
    @Query("SELECT * FROM money_names ORDER BY position, id") suspend fun names(): List<MoneyName>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addNames(l: List<MoneyName>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putName(n: MoneyName)
    @Query("DELETE FROM money_names WHERE id = :id") suspend fun deleteName(id: String)
    @Query("SELECT EXISTS(SELECT 1 FROM money_entries WHERE category = :id OR account = :id OR toAccount = :id)") suspend fun isUsed(id: String): Boolean

    @Query("SELECT * FROM money_repeats") fun observeRepeats(): Flow<List<MoneyRepeat>>
    @Query("SELECT * FROM money_repeats") suspend fun repeats(): List<MoneyRepeat>
    @Query("SELECT * FROM money_repeats WHERE id = :id") suspend fun repeat(id: String): MoneyRepeat?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRepeat(r: MoneyRepeat)
    @Query("DELETE FROM money_repeats WHERE id = :id") suspend fun deleteRepeat(id: String)

    @Query("SELECT id, photo FROM money_entries WHERE photo IS NOT NULL") suspend fun photos(): List<MoneyPhoto>
    @Query("SELECT EXISTS(SELECT 1 FROM money_entries WHERE photo = :name)") suspend fun usesPhoto(name: String): Boolean
}
