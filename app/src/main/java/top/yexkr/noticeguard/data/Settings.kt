package top.yexkr.noticeguard.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import top.yexkr.noticeguard.engine.Options
import top.yexkr.noticeguard.engine.Step

private val Context.store by preferencesDataStore("guard")

class Settings(private val context: Context) {
    companion object {
        val interval = intPreferencesKey("minutes")
        val backoff = booleanPreferencesKey("backoff")
        val quiet = booleanPreferencesKey("quiet")
        val start = intPreferencesKey("start")
        val end = intPreferencesKey("end")
        val pass = booleanPreferencesKey("pass")
        val mode = stringPreferencesKey("mode")
        val maximum = intPreferencesKey("maximum")
        val timeout = booleanPreferencesKey("timeout")
        val retention = intPreferencesKey("retention")
        val swipe = booleanPreferencesKey("swipe")
        val policy = stringPreferencesKey("policy")
        val hint = booleanPreferencesKey("hint")
        val entered = booleanPreferencesKey("entered")
        val onboarding = stringPreferencesKey("onboarding_state")
        fun background(index: Int) = booleanPreferencesKey("background$index")
        fun options(p: Preferences) = Options(
            minutes = p[interval] ?: 5, backoff = p[backoff] == true, quiet = p[quiet] != false,
            start = p[start] ?: 1380, end = p[end] ?: 420, passImportant = p[pass] == true,
            mode = Mode.valueOf(p[mode] ?: Mode.SOUND.name), maximum = p[maximum] ?: 12,
            timeout = p[timeout] != false, retention = p[retention] ?: 30, swipe = p[swipe] == true,
            policy = Policy.valueOf(p[policy] ?: Policy.TITLE.name),
        )
        fun steps(p: Preferences) = p[onboarding]?.split(',')?.map { Step.valueOf(it) } ?: List(7) { Step.TODO }
    }
    val data = context.store.data
    val options = data.map(::options)
    suspend fun <T> put(key: Preferences.Key<T>, value: T) { context.store.edit { it[key] = value } }
    suspend fun step(index: Int, state: Step) {
        context.store.edit { p ->
            p[onboarding] = steps(p).toMutableList().apply { set(index, state) }.joinToString(",")
        }
    }
}
