package com.homebudget.app.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.homebudget.app.domain.help.HelpCategory
import com.homebudget.app.domain.help.HelpSelection
import com.homebudget.app.domain.money.MoneyFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

enum class ThemeMode(val label: String) { SYSTEM("System default"), LIGHT("Light"), DARK("Dark") }
enum class AppMode(val label: String) { UNSET("Choose a mode"), PERSONAL("Individual"), SHARED("Family") }

data class AppSettings(
    val currencyCode: String = MoneyFormatter.DEFAULT_CURRENCY,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val privateMode: Boolean = false,
    val monthCloseReminderUntil: Long = 0,
    val appMode: AppMode = AppMode.UNSET,
    val currentMemberId: String? = null,
    val dismissedFamilyUpdateVersionCode: Int = 0,
    val askForDeviceLock: Boolean = true,
    /** Categories whose help icons show (Core Help); all five by default. Not part of the backup. */
    val enabledHelpCategories: Set<HelpCategory> = HelpSelection.ALL,
)

/**
 * User preferences live in Preferences DataStore (not Room): they are small, key-value, and must be
 * available before any database work. Nothing sensitive is stored here.
 *
 * Private mode is kept in memory only, so every app start begins with it off. A value stored by
 * 0.2.0 under the old key is ignored and removed on the next change.
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val store: DataStore<Preferences>,
) : DefaultAccountStore {
    private object Keys {
        val currency = stringPreferencesKey("currency_code")
        val theme = stringPreferencesKey("theme_mode")
        /** Written by 0.2.0 only; never read. */
        val legacyPrivateMode = booleanPreferencesKey("private_mode")
        val monthCloseReminderUntil = longPreferencesKey("month_close_reminder_until")
        val appMode = stringPreferencesKey("app_mode")
        val currentMemberId = stringPreferencesKey("current_member_id")
        val dismissedFamilyUpdateVersionCode = intPreferencesKey("dismissed_family_update_version_code")
        val askForDeviceLock = booleanPreferencesKey("ask_for_device_lock")
        val defaultAccountShared = stringPreferencesKey("default_account_uid_shared")
        val defaultAccountPrivate = stringPreferencesKey("default_account_uid_private")
        val lastVersionShown = intPreferencesKey("last_version_shown")
        /** Epoch day. */
        val repeatingDueShownOn = longPreferencesKey("repeating_due_shown_on")
        val pendingRestoreCurrency = stringPreferencesKey("pending_restore_currency")

        /** One on/off value per help category (an absent key = on), e.g. `help_cat_financial_concepts`. */
        fun helpCategory(category: HelpCategory) = booleanPreferencesKey("help_cat_" + category.name.lowercase())

        fun defaultAccount(space: Space) = if (space == Space.PRIVATE) defaultAccountPrivate else defaultAccountShared
    }

    override fun uid(space: Space): Flow<String?> = store.data.map { it[Keys.defaultAccount(space)] }

    override suspend fun setUid(space: Space, uid: String?) {
        store.edit {
            if (uid == null) it.remove(Keys.defaultAccount(space)) else it[Keys.defaultAccount(space)] = uid
        }
    }

    /** Forgets the default account of both spaces (used by "Clear all data"). */
    suspend fun clearDefaultAccounts() {
        store.edit {
            it.remove(Keys.defaultAccountShared)
            it.remove(Keys.defaultAccountPrivate)
        }
    }

    private val privateMode = MutableStateFlow(false)

    /** Private mode as set right now (updates at once, unlike [SpaceProvider.current], which follows it on another thread). */
    val isPrivateModeOn: Boolean get() = privateMode.value

    val settings: Flow<AppSettings> = combine(store.data, privateMode) { p, privateOn ->
        AppSettings(
            currencyCode = p[Keys.currency]?.takeIf { it in MoneyFormatter.SUPPORTED } ?: MoneyFormatter.DEFAULT_CURRENCY,
            themeMode = p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            privateMode = privateOn,
            monthCloseReminderUntil = p[Keys.monthCloseReminderUntil] ?: 0L,
            appMode = p[Keys.appMode]?.let { runCatching { AppMode.valueOf(it) }.getOrNull() } ?: AppMode.UNSET,
            currentMemberId = p[Keys.currentMemberId],
            dismissedFamilyUpdateVersionCode = p[Keys.dismissedFamilyUpdateVersionCode] ?: 0,
            askForDeviceLock = p[Keys.askForDeviceLock] ?: true,
            enabledHelpCategories = HelpCategory.entries.filter { p[Keys.helpCategory(it)] ?: true }.toSet(),
        )
    }

    suspend fun setCurrency(code: String) {
        require(code in MoneyFormatter.SUPPORTED)
        store.edit { it[Keys.currency] = code }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[Keys.theme] = mode.name }
    }

    suspend fun setPrivateMode(enabled: Boolean) {
        privateMode.value = enabled
        store.edit { it.remove(Keys.legacyPrivateMode) }
    }

    suspend fun setMonthCloseReminderUntil(epochMillis: Long) {
        store.edit { it[Keys.monthCloseReminderUntil] = epochMillis }
    }

    suspend fun setAppMode(mode: AppMode) {
        store.edit { it[Keys.appMode] = mode.name }
    }

    suspend fun initializeIndividualModeIfUnset() {
        store.edit { preferences ->
            val storedMode = preferences[Keys.appMode]
                ?.let { runCatching { AppMode.valueOf(it) }.getOrNull() }
                ?: AppMode.UNSET
            if (storedMode == AppMode.UNSET) {
                preferences[Keys.appMode] = AppMode.PERSONAL.name
            }
        }
    }

    suspend fun setCurrentMemberId(memberId: String?) {
        store.edit {
            if (memberId == null) it.remove(Keys.currentMemberId) else it[Keys.currentMemberId] = memberId
        }
    }

    suspend fun dismissFamilyUpdate(versionCode: Int) {
        store.edit { it[Keys.dismissedFamilyUpdateVersionCode] = versionCode }
    }

    suspend fun setAskForDeviceLock(enabled: Boolean) {
        store.edit { it[Keys.askForDeviceLock] = enabled }
    }

    suspend fun setHelpCategory(category: HelpCategory, enabled: Boolean) {
        store.edit { it[Keys.helpCategory(category)] = enabled }
    }

    /** Sets all five help categories in one write. */
    suspend fun setAllHelpCategories(enabled: Boolean) {
        store.edit { prefs -> HelpCategory.entries.forEach { prefs[Keys.helpCategory(it)] = enabled } }
    }

    /**
     * Version code of the app that last showed its upgrade notice (M050-22) or set this key on a fresh install;
     * null when never set (an install upgraded from 0.4.0 or older, or a first start). What's new reuses it later.
     */
    suspend fun lastVersionShown(): Int? = store.data.first()[Keys.lastVersionShown]

    suspend fun setLastVersionShown(versionCode: Int) {
        store.edit { it[Keys.lastVersionShown] = versionCode }
    }

    /** The day the "N repeating entries are due" message was last shown (once per day, Q4); null = never. */
    suspend fun repeatingDueShownOn(): LocalDate? = store.data.first()[Keys.repeatingDueShownOn]?.let(LocalDate::ofEpochDay)

    suspend fun setRepeatingDueShownOn(date: LocalDate) {
        store.edit { it[Keys.repeatingDueShownOn] = date.toEpochDay() }
    }

    /**
     * Currency of a backup restore that has replaced the data but may not have set the currency yet (D4.1): written
     * before the restore, cleared after [setCurrency]; still set at start-up = the restore was interrupted and the
     * currency is applied then. Null = no restore pending.
     */
    suspend fun pendingRestoreCurrency(): String? = store.data.first()[Keys.pendingRestoreCurrency]

    /** Sets the marker of [pendingRestoreCurrency] to [code], or clears it when [code] is null. */
    suspend fun setPendingRestoreCurrency(code: String?) {
        require(code == null || code in MoneyFormatter.SUPPORTED)
        store.edit {
            if (code == null) it.remove(Keys.pendingRestoreCurrency) else it[Keys.pendingRestoreCurrency] = code
        }
    }
}
