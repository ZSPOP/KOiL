package com.llpop.koil.di

import android.app.Application
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.ChinaHolidayCache
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.spend.MonthSpendNotifier
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.update.ApkUpdater
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.sync.WebDavClient
import com.llpop.koil.ui.MainViewModel
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.screen.records.RecordsViewModel
import com.llpop.koil.ui.screen.settings.PriceAdjustRecordViewModel
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import java.io.File
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

private const val HOLIDAY_CACHE_DIR = "holiday-calendar"

val appModule = module {
    // androidContext() registers the Context type; register Application explicitly as well so a
    // ViewModel "whose constructor wants Application" resolves through viewModelOf (the narrower type prevents a Context leak)
    // Application is derived from applicationContext: that cast always holds (applicationContext is always an Application),
    // whereas `androidContext() as Application` depends on the instance startKoin was given and is the more brittle spelling
    single<Application> { androidContext().applicationContext as Application }
    single { AppDatabase.getInstance(androidContext()) }
    singleOf(::AppSettings)
    single {
        OilPriceNetwork(
            holidayCache = ChinaHolidayCache(File(androidContext().filesDir, HOLIDAY_CACHE_DIR)),
        )
    }
    // The currency repository's engine parameter exists only so unit tests can inject a MockEngine; null means the default engine in production.
    // singleOf(::KOiLUsdCnyRateRepository) cannot be used: Koin would resolve HttpClientEngine? from the container,
    // the project does not register that type (and does not need to), and the failed resolution would break CrudeOilEstimator creation too.
    single { KOiLUsdCnyRateRepository(androidContext()) }
    singleOf(::CrudeOilEstimator)
    singleOf(::OilPriceDbSyncer)
    singleOf(::MonthSpendNotifier)
    // WebDavClient's engine parameter exists only so unit tests can inject a MockEngine; null means the default engine in production.
    // singleOf(::WebDavClient) cannot be used: Koin constructor injection would resolve HttpClientEngine? from the container,
    // the project does not register that type (and does not need to), and the failed resolution would break SyncViewModel creation and crash the settings page's first frame.
    single { WebDavClient() }
    // The only write entry point for users: tombstones and undo markers are only triggered by human actions, and sync writes go through the bare DAO
    singleOf(::RecordStore)
    singleOf(::CloudSyncManager)
    singleOf(::UpdateChecker)
    // UpdateNotifier needs a Context: singleOf would look for a Context type in the container, so it is constructed explicitly here
    single { UpdateNotifier(androidContext(), get()) }
    // The downloader holds an app-level scope: a download must not stop when a screen is destroyed, so it cannot hang off a ViewModel
    singleOf(::ApkUpdater)

    single<KOiLRecordDao> { get<AppDatabase>().KOiLRecordDao() }
    single<KOiLPriceDao> { get<AppDatabase>().koilPriceDao() }
    singleOf(::LocationHelper)

    viewModelOf(::MainViewModel)
    viewModelOf(::AddViewModel)
    viewModelOf(::RecordsViewModel)
    viewModelOf(::SettingsViewModel)
    viewModelOf(::PriceAdjustRecordViewModel)
    viewModelOf(::SyncViewModel)
}
