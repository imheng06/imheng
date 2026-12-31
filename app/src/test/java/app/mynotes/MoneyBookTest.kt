package app.mynotes

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.mynotes.data.FolderTree
import app.mynotes.data.MoneyRepository
import app.mynotes.data.db.Balance
import app.mynotes.data.db.MoneyEntry
import app.mynotes.data.db.MoneyName
import app.mynotes.domain.Currency
import app.mynotes.domain.Every
import app.mynotes.domain.MoneyKind
import app.mynotes.domain.Period
import app.mynotes.domain.Span
import app.mynotes.domain.Sums
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

/** The money book: what is stored, what is added up and what comes back by itself. */
@RunWith(AndroidJUnit4::class)
class MoneyBookTest {
    private val c = app.container; private val m = c.money
    private val today = LocalDate.of(2026, 3, 15)
    private fun e(kind: MoneyKind, amount: Long, day: LocalDate = today, currency: String = "USD", account: String = MoneyRepository.CASH, to: String? = null, toAmount: Long? = null, toCurrency: String? = null, note: String = "") =
        MoneyEntry(UUID.randomUUID().toString(), kind.ordinal, amount, currency, if (kind == MoneyKind.EXPENSE) "e-food" else null, account, to, toAmount, toCurrency, day.toEpochDay().toInt(), 600, note, createdAt = 0, updatedAt = 0)
    private suspend fun balances(at: LocalDate = today) = m.observeBalances(at).first().filter { it.amount != 0L }.associate { (it.account + "/" + it.currency) to it.amount }

    @Test fun theUsualCategoriesComeOnce() = test {
        m.open(today); val n = m.observeNames().first(); assertEquals(MoneyRepository.usual.size, n.size)
        m.saveName("e-food", MoneyName.EXPENSE, "Eating out", "🍔"); m.removeName("e-fun"); m.open(today)
        val l = m.observeNames().first(); assertEquals("Eating out", l.first { it.id == "e-food" }.name); assertFalse(l.any { it.id == "e-fun" })
        // One that is in use is only hidden, so that old entries keep their name.
        m.save(e(MoneyKind.EXPENSE, 100), null, today); m.removeName("e-food"); assertTrue(m.observeNames().first().first { it.id == "e-food" }.hidden)
    }

    @Test fun balancesFollowEveryKindOfEntry() = test {
        m.save(e(MoneyKind.INCOME, 50_000, account = "a-bank"), null, today); m.save(e(MoneyKind.EXPENSE, 1_250), null, today)
        m.save(e(MoneyKind.TRANSFER, 10_000, account = "a-bank", to = MoneyRepository.CASH), null, today)
        // Ten dollars were exchanged into riel.
        m.save(e(MoneyKind.TRANSFER, 1_000, to = MoneyRepository.CASH, toAmount = 41_000, toCurrency = "KHR"), null, today)
        m.save(e(MoneyKind.EXPENSE, 7_000, today.plusDays(1)), null, today)
        assertEquals(mapOf("a-bank/USD" to 40_000L, "a-cash/USD" to 7_750L, "a-cash/KHR" to 41_000L), balances())
        assertEquals("tomorrow counts tomorrow", 750L, balances(today.plusDays(1))["a-cash/USD"])
        m.setBalance(MoneyRepository.CASH, Currency.USD, 7_000, 7_750, today); assertEquals(7_000L, balances()["a-cash/USD"])
        val month = m.observe(Period(Span.MONTH, today)).first(); val s = Sums.of(month, { it.type }, { it.currency }, { it.amount })
        assertEquals(mapOf("USD" to 50_000L), s.income); assertEquals(mapOf("USD" to 8_250L), s.expense)
        month.forEach { m.delete(it.id) }; assertEquals(emptyMap<String, Long>(), balances())
    }

    @Test fun daysMonthsAndYearsHoldTheRightEntries() = test {
        for (d in listOf(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1))) m.save(e(MoneyKind.EXPENSE, 100, d), null, today)
        suspend fun n(s: Span, d: LocalDate) = m.observe(Period(s, d)).first().size
        assertEquals(2, n(Span.MONTH, LocalDate.of(2026, 1, 15))); assertEquals(4, n(Span.YEAR, today)); assertEquals(1, n(Span.DAY, LocalDate.of(2025, 12, 31))); assertEquals(1, n(Span.YEAR, LocalDate.of(2025, 7, 1))); assertEquals(0, n(Span.DAY, today))
    }

    @Test fun repeatedEntriesAreWrittenWhenTheyAreDue() = test {
        // Rent on the 31st of January, first seen in the middle of March: February's is made up for.
        val rent = m.save(e(MoneyKind.EXPENSE, 20_000, LocalDate.of(2026, 1, 31), note = "Rent"), Every.MONTH, today)
        suspend fun days() = c.db.money().all().filter { it.note == "Rent" }.map { it.date.toString() }
        assertEquals(listOf("2026-01-31", "2026-02-28"), days()); assertEquals(0, m.open(today)); assertEquals(1, m.open(LocalDate.of(2026, 3, 31))); assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31"), days())
        // The next one copies the latest one, so a new price stays.
        val last = m.latest(rent.repeatId!!)!!; m.save(last.copy(amount = 22_000), Every.MONTH, LocalDate.of(2026, 4, 1)); m.open(LocalDate.of(2026, 4, 30)); assertEquals(22_000L, m.latest(rent.repeatId!!)!!.amount)
        // Deleting one entry does not end it; saying "never" does, and what is written stays.
        m.delete(m.latest(rent.repeatId!!)!!.id); m.open(LocalDate.of(2026, 5, 31)); assertEquals("2026-05-31", days().last())
        m.save(m.latest(rent.repeatId!!)!!, null, LocalDate.of(2026, 5, 31)); assertEquals(0, m.open(LocalDate.of(2027, 1, 1))); assertEquals(4, days().size); assertTrue(m.observeRepeats().first().isEmpty())
    }

    @Test fun moneyNeverReachesTheCloudOrTheAssistant() = test {
        val before = c.db.sync().dirty().size
        m.open(today); m.save(e(MoneyKind.INCOME, 123_456, note = "Secret salary"), null, today)
        assertEquals("nothing is waiting to be sent", before, c.db.sync().dirty().size)
        assertTrue(c.notes.search("salary", FolderTree(emptyList())).isEmpty())
    }
}
