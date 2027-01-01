package app.mynotes.data

import kotlinx.coroutines.flow.map
import androidx.room.withTransaction
import app.mynotes.data.db.AppDatabase
import app.mynotes.data.db.Balance
import app.mynotes.data.db.MoneyEntry
import app.mynotes.data.db.MoneyName
import app.mynotes.data.db.MoneyRepeat
import app.mynotes.data.files.AttachmentStore
import app.mynotes.domain.Currency
import app.mynotes.domain.Every
import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Period
import app.mynotes.domain.SearchText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The money book. It stays on this phone: the cloud, ChatGPT, Claude and the assistant work with notes and
 * never see these tables. Backups contain it.
 */
class MoneyRepository(private val db: AppDatabase, val files: AttachmentStore, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.money()
    private val one = Mutex()
    /** A photo that the camera screen has just taken for the entry behind it. */
    val shot = MutableStateFlow<File?>(null)

    fun observe(p: Period): Flow<List<MoneyEntry>> = dao.observe(p.start.toEpochDay().toInt(), p.end.toEpochDay().toInt())
    fun observeAll() = dao.observeAll()
    fun observeNames() = dao.observeNames()
    fun observeRepeats() = dao.observeRepeats()
    fun observeFavorites() = dao.observeFavorites()
    fun observeBalances(today: LocalDate): Flow<List<Balance>> = dao.observeBalances(today.toEpochDay().toInt())
    fun observeFirst(): Flow<LocalDate?> = dao.observeFirst().map { d -> d?.let { LocalDate.ofEpochDay(it.toLong()) } }
    suspend fun get(id: String) = dao.get(id)
    suspend fun repeat(id: String) = dao.repeat(id)
    suspend fun latest(repeat: String) = dao.latest(repeat)
    suspend fun tags(): List<String> = dao.tags().flatMap { it.split(' ') }.distinctBy { SearchText.normalize(it) }.sorted()

    /** Puts in the usual categories and accounts the first time, and writes repeated entries that have become due. */
    suspend fun open(today: LocalDate = LocalDate.now()): Int = one.withLock { withContext(Dispatchers.IO) { db.withTransaction {
        if (dao.names().isEmpty()) dao.addNames(usual)
        var made = 0
        for (r in dao.repeats()) {
            // Nothing is left to copy: the user deleted every entry of it.
            val like = dao.latest(r.id) ?: run { dao.deleteRepeat(r.id); null } ?: continue
            val first = LocalDate.ofEpochDay(r.anchor.toLong()); var next = LocalDate.ofEpochDay(r.next.toLong())
            while (next <= today) {
                // The same id on every phone, so that a restored backup cannot bring the same day twice.
                val id = UUID.nameUUIDFromBytes("${r.id}:$next".toByteArray()).toString()
                if (dao.get(id) == null) { dao.put(like.copy(id = id, day = next.toEpochDay().toInt(), photo = null, favorite = false, createdAt = now(), updatedAt = now())); made++ }
                next = after(r.rule, first, next)
            }
            if (next.toEpochDay().toInt() != r.next) dao.putRepeat(r.copy(next = next.toEpochDay().toInt()))
        }
        made
    } } }

    private fun after(e: Every, first: LocalDate, day: LocalDate): LocalDate = generateSequence(1L) { it + 1 }.map { e.after(first, it) }.first { it > day }

    /** Stores an entry. [every] says how often it comes back; null means never, which also ends an earlier repetition. */
    suspend fun save(e: MoneyEntry, every: Every?, today: LocalDate = LocalDate.now()): MoneyEntry = withContext(Dispatchers.IO) {
        require(e.amount in 1..app.mynotes.domain.Amount.MAX || e.type == MoneyKind.BALANCE)
        val old = dao.get(e.id)
        val out = db.withTransaction {
            val rule = e.repeatId?.let { dao.repeat(it) }
            var id = e.repeatId
            if (every == null) { if (rule != null) dao.deleteRepeat(rule.id); id = null }
            else if (rule == null || rule.rule != every) {
                id = rule?.id ?: UUID.randomUUID().toString()
                dao.putRepeat(MoneyRepeat(id, every.ordinal, e.day, after(every, e.date, maxOf(e.date, if (rule == null) e.date else today)).toEpochDay().toInt()))
            }
            e.copy(repeatId = id, createdAt = old?.createdAt ?: now(), updatedAt = now()).also { dao.put(it) }
        }
        old?.photo?.takeIf { it != out.photo }?.let { dropPhoto(it) }
        if (every != null) open(today)
        out
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) { val e = dao.get(id) ?: return@withContext; dao.delete(id); e.photo?.let { dropPhoto(it) } }
    /** Deletes the picture unless an entry still shows it. */
    suspend fun dropPhoto(name: String) { if (!dao.usesPhoto(name)) files.delete(listOf(name)) }
    suspend fun stop(repeat: String) = dao.deleteRepeat(repeat)
    suspend fun setFavorite(id: String, on: Boolean) { dao.get(id)?.let { dao.put(it.copy(favorite = on, updatedAt = now())) } }

    /** Makes the balance of an account what the user counted. The difference is written down and not hidden. */
    suspend fun setBalance(account: String, c: Currency, is_: Long, was: Long, today: LocalDate = LocalDate.now()) {
        if (is_ != was) save(MoneyEntry(UUID.randomUUID().toString(), MoneyKind.BALANCE.ordinal, is_ - was, c.name, null, account, day = today.toEpochDay().toInt(), minute = java.time.LocalTime.now().let { it.hour * 60 + it.minute }, createdAt = 0, updatedAt = 0), null)
    }

    suspend fun saveName(id: String?, type: Int, name: String, icon: String): String = db.withTransaction {
        val l = dao.names(); val old = l.firstOrNull { it.id == id }
        val n = old?.copy(name = name.trim(), icon = icon) ?: MoneyName(UUID.randomUUID().toString(), type, name.trim(), icon, (l.maxOfOrNull { it.position } ?: 0) + 1)
        dao.putName(n); n.id
    }
    /** Old entries keep the name of what they were filed under. */
    suspend fun removeName(id: String) = db.withTransaction { if (dao.isUsed(id)) dao.names().firstOrNull { it.id == id }?.let { dao.putName(it.copy(hidden = true)) } else dao.deleteName(id); Unit }

    companion object {
        const val CASH = "a-cash"
        private fun list(type: Int, vararg l: Pair<String, String>) = l.mapIndexed { i, (id, icon) -> MoneyName(id, type, "", icon, i) }
        /** What the app starts with. The names are in the resources, in both languages. */
        val usual = list(MoneyName.EXPENSE, "e-food" to "🍜", "e-coffee" to "☕", "e-market" to "🛒", "e-transport" to "🛵", "e-home" to "🏠", "e-bills" to "💡", "e-phone" to "📱", "e-study" to "📚", "e-health" to "💊",
            "e-clothes" to "👕", "e-fun" to "🎬", "e-family" to "👪", "e-gift" to "🎁", "e-other" to "📦") +
            list(MoneyName.INCOME, "i-salary" to "💼", "i-business" to "🏪", "i-side" to "💻", "i-family" to "👪", "i-gift" to "🎁", "i-interest" to "🏦", "i-other" to "📦") +
            list(MoneyName.ACCOUNT, CASH to "💵", "a-bank" to "🏦", "a-wallet" to "👛")
    }
}
