package org.melodee.android.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.melodee.android.model.ShuffleMix
import org.melodee.android.model.ShuffleSource

private val Context.preferences by preferencesDataStore(name = "melodee_preferences")
data class UserSettings(
    val rememberPosition: Boolean = true,
    val pauseOnDisconnect: Boolean = true,
    val shuffleMix: ShuffleMix = ShuffleMix(),
    val favorites: Set<String> = emptySet(),
)
class UserPreferences(private val context: Context) {
    private val remember = booleanPreferencesKey("remember_position")
    private val pause = booleanPreferencesKey("pause_on_disconnect")
    private val shuffleSource = stringPreferencesKey("shuffle_source")
    private val shuffleMinRating = intPreferencesKey("shuffle_min_rating")
    private val favorites = stringSetPreferencesKey("favorites")
    val settings = context.preferences.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { values ->
        val source = values[shuffleSource]
            ?.let { runCatching { ShuffleSource.valueOf(it) }.getOrNull() }
            ?: ShuffleSource.EVERYTHING
        UserSettings(
            rememberPosition = values[remember] ?: true,
            pauseOnDisconnect = values[pause] ?: true,
            shuffleMix = ShuffleMix(
                source = source,
                minRating = (values[shuffleMinRating] ?: 4).coerceIn(1, 5),
            ),
            favorites = values[favorites].orEmpty(),
        )
    }
    suspend fun rememberPosition(value: Boolean) { context.preferences.edit { it[remember] = value } }
    suspend fun pauseOnDisconnect(value: Boolean) { context.preferences.edit { it[pause] = value } }
    suspend fun shuffleMix(value: ShuffleMix) {
        context.preferences.edit {
            it[shuffleSource] = value.source.name
            it[shuffleMinRating] = value.minRating
        }
    }
    suspend fun toggleFavorite(id: String) {
        context.preferences.edit { values ->
            val current = values[favorites].orEmpty()
            values[favorites] = if (id in current) current - id else current + id
        }
    }
}
