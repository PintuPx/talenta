package com.homebudget.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.homebudget.app.data.backup.SafBackupStorage
import com.homebudget.app.data.bill.MlKitBillTextRecognizer
import com.homebudget.app.domain.bill.BillTextRecognizer
import com.homebudget.app.data.db.AppDatabase
import com.homebudget.app.data.db.SeedDefaultsCallback
import com.homebudget.app.data.settings.CurrencyProvider
import com.homebudget.app.data.settings.SettingsCurrencyProvider
import com.homebudget.app.data.settings.SettingsSpaceProvider
import com.homebudget.app.data.repository.RoomHistoryRepository
import com.homebudget.app.data.repository.RoomAdminReviewRepository
import com.homebudget.app.data.repository.RoomFamilyRepository
import com.homebudget.app.data.repository.RoomExpenseFamilyRepository
import com.homebudget.app.data.repository.RoomMonthLockRepository
import com.homebudget.app.data.repository.RoomInvestmentRepository
import com.homebudget.app.data.repository.RoomIdentityProvider
import com.homebudget.app.data.repository.IdentityProvider
import com.homebudget.app.data.sync.AndroidKeyVault
import com.homebudget.app.data.sync.KeyVault
import com.homebudget.app.domain.history.HistoryRepository
import com.homebudget.app.domain.review.AdminReviewRepository
import com.homebudget.app.domain.family.FamilyRepository
import com.homebudget.app.domain.family.ExpenseFamilyRepository
import com.homebudget.app.domain.monthclose.MonthLockRepository
import com.homebudget.app.domain.investment.InvestmentRepository
import com.homebudget.app.domain.backup.BackupStorage
import com.homebudget.app.reminder.AlarmReminderScheduler
import com.homebudget.app.reminder.ReminderChanges
import com.homebudget.app.reminder.ReminderNotifier
import com.homebudget.app.reminder.ReminderRunner
import com.homebudget.app.reminder.ReminderScheduler
import com.homebudget.app.reminder.ReminderSource
import com.homebudget.app.reminder.RepositoryReminderSource
import com.homebudget.app.reminder.SystemReminderNotifier
import com.homebudget.app.data.settings.SpaceProvider
import com.homebudget.app.data.time.ClockTodayProvider
import com.homebudget.app.data.time.TodayProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Clock
import javax.inject.Singleton
import com.homebudget.app.data.repository.RoomShoppingRepository
import com.homebudget.app.data.repository.RoomStockRepository
import com.homebudget.app.domain.inventory.StockRepository
import com.homebudget.app.domain.shopping.ShoppingRepository

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .addCallback(SeedDefaultsCallback())
            .build()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }

    @Provides
    @Singleton
    fun provideClock(): Clock = DeviceZoneClock

    /** Reads the device zone on every call, so a time-zone change moves "today" (row 233). */
    private object DeviceZoneClock : Clock() {
        override fun getZone(): java.time.ZoneId = java.time.ZoneId.systemDefault()
        override fun withZone(zone: java.time.ZoneId): Clock = system(zone)
        override fun instant(): java.time.Instant = java.time.Instant.now()
    }

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds
    abstract fun bindExpenseFamilyRepository(impl: RoomExpenseFamilyRepository): ExpenseFamilyRepository

    @Binds
    abstract fun bindInvestmentRepository(impl: RoomInvestmentRepository): InvestmentRepository

    @Binds
    abstract fun bindStockRepository(impl: RoomStockRepository): StockRepository

    @Binds
    abstract fun bindShoppingRepository(impl: RoomShoppingRepository): ShoppingRepository

    @Binds
    abstract fun bindFamilyRepository(impl: RoomFamilyRepository): FamilyRepository

    @Binds
    abstract fun bindAdminReviewRepository(impl: RoomAdminReviewRepository): AdminReviewRepository

    @Binds
    abstract fun bindHistoryRepository(impl: RoomHistoryRepository): HistoryRepository

    @Binds
    abstract fun bindMonthLockRepository(impl: RoomMonthLockRepository): MonthLockRepository

    @Binds
    abstract fun bindIdentityProvider(impl: RoomIdentityProvider): IdentityProvider

    @Binds
    abstract fun bindKeyVault(impl: AndroidKeyVault): KeyVault

    @Binds
    abstract fun bindSpaceProvider(impl: SettingsSpaceProvider): SpaceProvider

    @Binds
    abstract fun bindDefaultAccountStore(impl: com.homebudget.app.data.settings.SettingsRepository): com.homebudget.app.data.settings.DefaultAccountStore

    @Binds
    abstract fun bindCurrencyProvider(impl: SettingsCurrencyProvider): CurrencyProvider

    /** Today's date as a flow that moves at midnight (row 233). */
    @Binds
    abstract fun bindTodayProvider(impl: ClockTodayProvider): TodayProvider

    /** Swap this binding to plug in a different backup destination (e.g. a cloud provider). */
    @Binds
    abstract fun bindBackupStorage(impl: SafBackupStorage): BackupStorage

    /** On-device OCR for bill photos. */
    @Binds
    abstract fun bindBillTextRecognizer(impl: MlKitBillTextRecognizer): BillTextRecognizer

    @Binds
    abstract fun bindReminderChanges(impl: ReminderRunner): ReminderChanges

    @Binds
    abstract fun bindReminderSource(impl: RepositoryReminderSource): ReminderSource

    @Binds
    abstract fun bindReminderScheduler(impl: AlarmReminderScheduler): ReminderScheduler

    @Binds
    abstract fun bindReminderNotifier(impl: SystemReminderNotifier): ReminderNotifier
}
