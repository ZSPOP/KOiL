package com.llpop.koil.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.llpop.koil.R
import com.llpop.koil.data.oil.PriceDbOutcome

internal fun List<Any>.intAt(index: Int): Int = (getOrNull(index) as? Int) ?: (getOrNull(index) as? Number)?.toInt() ?: 0

/** 把 ViewModel 给出的结果通知 key 翻译为当前语言文案 */
@Composable
internal fun formatNotice(key: String, args: List<Any>): String = when (key) {
    "pdb_update_failed" -> stringResource(R.string.koil_msg_pdb_update_failed, args.getOrElse(0) { "" })
    "pdb_busy" -> stringResource(R.string.koil_msg_pdb_busy)
    "pdb_update_ok" -> pluralStringResource(
        R.plurals.koil_msg_pdb_update_ok, args.intAt(0), args.getOrElse(0) { 0 },
    )
    "pdb_update_none" -> stringResource(R.string.koil_msg_pdb_update_none)
    "price_db_empty" -> stringResource(R.string.koil_msg_price_db_empty)
    "price_exported" -> pluralStringResource(
        R.plurals.koil_msg_price_exported, args.intAt(0), args.getOrElse(0) { 0 }, args.getOrElse(1) { "" },
    )
    "export_failed" -> stringResource(R.string.koil_msg_export_failed, args.getOrElse(0) { "" })
    "no_records" -> stringResource(R.string.koil_msg_no_records)
    "records_exported" -> pluralStringResource(
        R.plurals.koil_msg_records_exported, args.intAt(0), args.getOrElse(0) { 0 }, args.getOrElse(1) { "" },
    )
    "cannot_read" -> stringResource(R.string.koil_msg_cannot_read)
    "file_empty" -> stringResource(R.string.koil_msg_file_empty)
    "missing_columns" -> stringResource(R.string.koil_msg_missing_columns)
    // 带乱码的"缺列"其实是编码问题，别让用户去核对列名
    "missing_columns_encoding" -> stringResource(R.string.koil_msg_missing_columns_encoding)
    "parse_failed" -> stringResource(R.string.koil_msg_parse_failed, args.getOrElse(0) { "" })
    "import_done" -> stringResource(R.string.koil_msg_import_done, args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 })
    "import_failed" -> stringResource(R.string.koil_msg_import_failed, args.getOrElse(0) { "" })
    "backup_no_records" -> stringResource(R.string.koil_msg_backup_no_records)
    "restore_done" -> pluralStringResource(
        R.plurals.koil_msg_restore_done, args.intAt(0), args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 },
    )
    // 带油价库的备份单独报一句，否则用户无法确认「油价历史是否也回来了」
    "restore_done_prices" -> pluralStringResource(
        R.plurals.koil_msg_restore_done_prices, args.intAt(0), args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 },
    )
    "restore_failed" -> stringResource(R.string.koil_msg_restore_failed, args.getOrElse(0) { "" })
    "no_records_backup" -> stringResource(R.string.koil_msg_no_records_backup)
    "backup_done" -> pluralStringResource(
        R.plurals.koil_msg_backup_done, args.intAt(0),
        args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 }, args.getOrElse(2) { "" },
    )
    "backup_failed" -> stringResource(R.string.koil_msg_backup_failed, args.getOrElse(0) { "" })
    else -> key
}



/**
 * 「上次核对结论」行的展示级别与文案。
 *
 * 这一行的价值是「价格可能不是最新的」这类需要用户留意的状态；正常入库的结论由行 1
 * （最近一次调价的生效日/价格）和行 2（倒计时/检查时间）已经表达，再念一遍只是噪音。
 * 分级：失败类用警示色 + ⚠，跳过/存疑类用中性灰 + ⓘ，正常类整行不显示。
 */
internal enum class OutcomeTier { HIDDEN, NOTICE, WARNING }

/** 一次 when 同时决定「显示什么文案」与「用什么级别显示」，避免两份 15 分支 when 各自维护。 */
internal data class OutcomePresentation(val text: String?, val tier: OutcomeTier)

/**
 * 上次核对结论 → 文案 + 展示级别，一个 when 同时产出两者。
 *

 * `Busy` / `AutoUpdateOff` / `Throttled` 是 Syncer 里「还没走到写缓存就 return」的早退路径，
 * 永远进不了「上次核对结论」，给 null text + HIDDEN，不配谁也读不到的字符串。
 * 其余结论即使 tier 为 HIDDEN 也照样生成文案：这些 string 只在本函数被引用，
 * 若 HIDDEN 分支返回 null 会触发 lint 的 UnusedResources，反而破坏 0 告警。
 * 分支语义（尤其「搁浅」与「非窗口日维持」的区别）由 Syncer 决定，界面只负责措辞与是否显示。
 */
@Composable
internal fun presentOutcome(outcome: PriceDbOutcome): OutcomePresentation = when (outcome) {
    // 早退路径：不落盘、不显示，不引用任何文案资源
    PriceDbOutcome.Busy, PriceDbOutcome.AutoUpdateOff, is PriceDbOutcome.Throttled ->
        OutcomePresentation(null, OutcomeTier.HIDDEN)
    // 失败类：源挂了/省份空/检测异常——价格可能不是最新，必须醒目
    PriceDbOutcome.NoProvince ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_no_province), OutcomeTier.WARNING)
    is PriceDbOutcome.FetchFailed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_fetch_failed, outcome.detail), OutcomeTier.WARNING)
    is PriceDbOutcome.Failed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_failed, outcome.detail), OutcomeTier.WARNING)
    // 跳过/存疑类：数据源滞后、无法确认搁浅、窗口日 24h 后生效——中性提示
    is PriceDbOutcome.SourceLagging -> OutcomePresentation(
        if (outcome.repaired > 0) {
            pluralStringResource(R.plurals.koil_pdb_outcome_source_lagging_fixed, outcome.repaired, outcome.repaired)
        } else {
            stringResource(R.string.koil_pdb_outcome_source_lagging)
        },
        OutcomeTier.NOTICE,
    )
    is PriceDbOutcome.UnchangedUnconfirmed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_unchanged_unconfirmed), OutcomeTier.NOTICE)
    is PriceDbOutcome.WindowDay ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_window_day, outcome.date), OutcomeTier.NOTICE)
    // 正常类：已入库/无变化/搁浅/维持等，行 1 + 行 2 已覆盖，不占行；文案仍生成以保留资源引用
    is PriceDbOutcome.Stranded ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_stranded, outcome.date), OutcomeTier.HIDDEN)
    is PriceDbOutcome.Unchanged ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_unchanged, outcome.date), OutcomeTier.HIDDEN)
    is PriceDbOutcome.RepairedOnly ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_repaired_only, outcome.repaired), OutcomeTier.HIDDEN)
    PriceDbOutcome.AlreadyAdjusted ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_already_adjusted), OutcomeTier.HIDDEN)
    is PriceDbOutcome.Updated -> OutcomePresentation(
        if (outcome.failedProvinces > 0) {
            stringResource(R.string.koil_pdb_outcome_updated_partial, outcome.records, outcome.failedProvinces)
        } else {
            stringResource(R.string.koil_pdb_outcome_updated, outcome.records)
        },
        OutcomeTier.HIDDEN,
    )
    PriceDbOutcome.NoNewRecords ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_no_new_records), OutcomeTier.HIDDEN)
}

