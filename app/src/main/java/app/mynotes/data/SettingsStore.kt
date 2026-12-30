package app.mynotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.mynotes.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val fontScale: Float = 1f,
    val sort: SortOrder = SortOrder.EDITED,
    val view: ViewMode = ViewMode.LIST,
    val appLock: Boolean = false,
    /** How long the app may be in the background before it locks. */
    val lockAfterMs: Long = 30_000,
    val recentSearches: List<String> = emptyList(),
    val lastBackupAt: Long = 0,
)

/** One Claude account that was allowed to connect. */
@Serializable
data class AiGrant(val id: String, val client: String, val createdAt: Long)

data class AiSettings(
    val enabled: Boolean = false,
    val canRead: Boolean = true,
    val canWrite: Boolean = false,
    val relayUrl: String = "",
    val relayKey: String = "",
    val grants: List<AiGrant> = emptyList(),
) {
    val configured get() = relayUrl.isNotEmpty() && relayKey.isNotEmpty()
}

class SettingsStore(private val store: DataStore<Preferences>, private val box: SecretBox) {
    private object K {
        val theme = stringPreferencesKey("theme"); val font = floatPreferencesKey("font_scale")
        val sort = stringPreferencesKey("sort"); val view = stringPreferencesKey("view")
        val lock = booleanPreferencesKey("app_lock"); val lockAfter = longPreferencesKey("lock_after")
        val recent = stringPreferencesKey("recent"); val lastBackup = longPreferencesKey("last_backup")
        val ai = booleanPreferencesKey("ai_on"); val aiRead = booleanPreferencesKey("ai_read"); val aiWrite = booleanPreferencesKey("ai_write")
        val aiUrl = stringPreferencesKey("ai_url"); val aiKey = stringPreferencesKey("ai_key"); val aiGrants = stringPreferencesKey("ai_grants")
    }

    private inline fun <reified T : Enum<T>> pick(v: String?, d: T) = enumValues<T>().firstOrNull { it.name == v } ?: d

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            pick(p[K.theme], ThemeMode.SYSTEM), (p[K.font] ?: 1f).coerceIn(MIN_FONT, MAX_FONT), pick(p[K.sort], SortOrder.EDITED), pick(p[K.view], ViewMode.LIST),
            p[K.lock] ?: false, p[K.lockAfter] ?: 30_000, strings(p[K.recent]), p[K.lastBackup] ?: 0,
        )
    }.distinctUntilChanged()

    val ai: Flow<AiSettings> = store.data.map { p ->
        AiSettings(p[K.ai] ?: false, p[K.aiRead] ?: true, p[K.aiWrite] ?: false, p[K.aiUrl].orEmpty(), p[K.aiKey]?.let(box::open).orEmpty(), grants(p[K.aiGrants]))
    }.distinctUntilChanged()

    suspend fun now() = settings.first()
    suspend fun aiNow() = ai.first()

    private fun strings(s: String?) = s?.let { runCatching { Json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
    private fun grants(s: String?) = s?.let { runCatching { Json.decodeFromString(ListSerializer(AiGrant.serializer()), it) }.getOrNull() }.orEmpty()

    suspend fun setTheme(v: ThemeMode) { store.edit { it[K.theme] = v.name } }
    suspend fun setFontScale(v: Float) { store.edit { it[K.font] = v } }
    suspend fun setSort(v: SortOrder) { store.edit { it[K.sort] = v.name } }
    suspend fun setView(v: ViewMode) { store.edit { it[K.view] = v.name } }
    suspend fun setAppLock(v: Boolean) { store.edit { it[K.lock] = v } }
    suspend fun setLockAfter(ms: Long) { store.edit { it[K.lockAfter] = ms } }
    suspend fun setLastBackup(at: Long) { store.edit { it[K.lastBackup] = at } }

    suspend fun addRecentSearch(q: String) {
        val t = q.trim()
        if (t.length >= 2) store.edit { p -> p[K.recent] = enc((listOf(t) + strings(p[K.recent]).filter { !it.equals(t, true) }).take(10)) }
    }
    suspend fun clearRecentSearches() { store.edit { it.remove(K.recent) } }
    private fun enc(l: List<String>) = Json.encodeToString(ListSerializer(String.serializer()), l)

    suspend fun setAi(on: Boolean) { store.edit { it[K.ai] = on } }
    suspend fun setAiRead(v: Boolean) { store.edit { it[K.aiRead] = v } }
    suspend fun setAiWrite(v: Boolean) { store.edit { it[K.aiWrite] = v } }
    suspend fun setRelay(url: String, key: String) { store.edit { it[K.aiUrl] = url; it[K.aiKey] = box.seal(key); it.remove(K.aiGrants) } }
    suspend fun clearRelay() { store.edit { it.remove(K.aiUrl); it.remove(K.aiKey); it.remove(K.aiGrants); it[K.ai] = false } }
    suspend fun addGrant(g: AiGrant) { store.edit { it[K.aiGrants] = Json.encodeToString(ListSerializer(AiGrant.serializer()), grants(it[K.aiGrants]).filter { o -> o.id != g.id } + g) } }
    suspend fun removeGrant(id: String) { store.edit { it[K.aiGrants] = Json.encodeToString(ListSerializer(AiGrant.serializer()), grants(it[K.aiGrants]).filter { o -> o.id != id }) } }
    suspend fun clearGrants() { store.edit { it.remove(K.aiGrants) } }

    companion object { const val MIN_FONT = 0.8f; const val MAX_FONT = 1.6f }
}
