package com.llpop.koil.di

import android.app.Application
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.location.LocationHelper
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
import com.llpop.koil.ui.screen.overview.OverviewViewModel
import com.llpop.koil.ui.screen.settings.OilPriceDetailViewModel
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

val appModule = module {
    // androidContext() 注册的是 Context 类型；显式再注册一次 Application，
    // 让"构造参数要 Application"的 ViewModel 能被 viewModelOf 解析（类型收紧以防 Context 泄漏）
    // 用 applicationContext 转 Application：这层转换恒成立（applicationContext 必为 Application），
    // 直接 `androidContext() as Application` 依赖 startKoin 传的实例类型，写法上更脆
    single<Application> { androidContext().applicationContext as Application }
    single { AppDatabase.getInstance(androidContext()) }
    singleOf(::AppSettings)
    singleOf(::OilPriceNetwork)
    // 汇率仓库的 engine 参数只给单测注入 MockEngine，默认 null 表示生产走默认引擎。
    // 不能用 singleOf(::KOiLUsdCnyRateRepository)：Koin 会去容器里解析 HttpClientEngine?，
    // 而工程没有（也不需要）注册该类型，解析失败会让 CrudeOilEstimator 连带创建失败。
    single { KOiLUsdCnyRateRepository(androidContext()) }
    singleOf(::CrudeOilEstimator)
    singleOf(::OilPriceDbSyncer)
    singleOf(::MonthSpendNotifier)
    // WebDavClient 的 engine 参数只给单测注入 MockEngine，默认 null 表示生产走默认引擎。
    // 不能用 singleOf(::WebDavClient)：Koin 构造注入会去容器里解析 HttpClientEngine?，
    // 而工程没有（也不需要）注册该类型，解析失败会让 SyncViewModel 创建失败、设置页首帧闪退。
    single { WebDavClient() }
    // 用户写入的唯一入口：墓碑/撤销标记只由人的动作触发，同步写库走裸 DAO
    singleOf(::RecordStore)
    singleOf(::CloudSyncManager)
    singleOf(::UpdateChecker)
    // UpdateNotifier 需要 Context：singleOf 会去容器里找 Context 类型，这里显式构造
    single { UpdateNotifier(androidContext(), get()) }
    // 下载器持有应用级 scope：页面被销毁时下载不应中断，所以不能挂在 ViewModel 上
    singleOf(::ApkUpdater)

    single<KOiLRecordDao> { get<AppDatabase>().KOiLRecordDao() }
    single<KOiLPriceDao> { get<AppDatabase>().koilPriceDao() }
    singleOf(::LocationHelper)

    viewModelOf(::MainViewModel)
    viewModelOf(::AddViewModel)
    viewModelOf(::OverviewViewModel)
    viewModelOf(::SettingsViewModel)
    viewModelOf(::OilPriceDetailViewModel)
    viewModelOf(::SyncViewModel)
}
