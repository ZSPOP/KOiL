package com.llpop.koil.data.sync

import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.inChronologicalOrder
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.TimeFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 云同步编排（docs/KOiL云同步设计.md）：
 * - 推送：本地 ∪ 云端 → 云端镜像。每次推送前先下云端快照、把云端独有记录合进本地再写回全量；
 *   PUT 带 If-Match / If-None-Match，412 冲突时重拉合并重试 —— 两台设备先后推送不会互相整包覆盖。
 * - 同步范围：仅加油记录（设置不备份/恢复，云端文件里的 settings 块恢复时忽略）。
 * - 恢复：只有两条受控路径 —— ①本地空库首次自动恢复；②手动「从云端恢复」（预览合并，不删本地）。
 * - 明确不做：油价库上传、设置同步、删除自动同步（删除不自动扩散，靠受控恢复人工确认）。
 * - 失败重试：指数退避（15s → 60s，共 3 次）后记状态，下次启动/变更自动重试。
 *
 * 时间格式化统一走 `java.time`（与 `ui/`、`data/oil/` 同一套），不再引 `SimpleDateFormat` ——
 * 两个 API 并存时同一屏两处时间会各按自己的时区/locale 规则算，出过分歧。
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class CloudSyncManager(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    private val client: WebDavClient,
    private val db: AppDatabase,
    /** 「以本机/云端为准」覆盖前另存的快照副本落在应用私有目录，需要它 */
    private val context: android.content.Context,
) {

    /**
     * 云端快照读不懂（结构不是备份 / 版本超出本版能力）。
     * 单独一个类型，是为了让上层区分「网络失败可以重试」与「别人的文件不能覆盖」。
     */
    internal class CorruptCloudSnapshotException : Exception("cloud snapshot is not round-trippable")

    /**
     * 失败重试间隔。默认就是生产行为；测试把它置空/置 0，避免 412 那条用例真睡 75 秒。
     * 不做构造参数是因为 Koin `singleOf(::CloudSyncManager)` 要求每个参数都能从容器解析。
     */
    @VisibleForTesting
    internal var retryDelaysMs: LongArray = DEFAULT_RETRY_DELAYS_MS

    companion object {
        /** 变更推送最小间隔（30s）：连续录入抖动合并为一次推送的兜底频率闸 */
        private const val MIN_PUSH_INTERVAL_MS = 30_000L
        private const val RECORD_DEBOUNCE_MS = 5_000L
        /** 覆盖前副本的文件名前缀（`koil_backup.before-<UTC 毫秒>.json`） */
        internal const val LOCAL_BACKUP_PREFIX = "koil_backup.before-"
        /**
         * 进程内补推间隔（避免一次失败后只能等下次启动）。
         * 递增而不是固定：断网时每 60s 醒一次、试一次、失败，一小时就是 60 次无用请求；
         * 连续失败到第三次后降到 5 分钟一次，恢复联网后仍在 30s 节流内正常推。
         */
        private val FAILURE_RETRY_DELAYS_MS = longArrayOf(60_000L, 120_000L, 300_000L)
        private val DEFAULT_RETRY_DELAYS_MS = longArrayOf(15_000L, 60_000L)

        /**
         * 「云端快照读不懂」的状态键：写 1 处、读 3 处（补推循环、立即备份、关开开关）。
         * 注意设置页读的是 `fail:` **之后**那一段（`substringAfter("fail:") == "corrupt"`），
         * 改常量时那半段也不能动，否则设置页掉进 else 分支、直接给用户看原始 key。
         */
        const val STATUS_FAIL_CORRUPT = "fail:corrupt"

        /**
         * 距离允许下一次推送还需等待的毫秒数。
         * 节流期内收到变更时，不能直接丢事件，要等到窗口结束再推。
         */
        internal fun pushWaitMs(lastPushAt: Long, now: Long): Long =
            (MIN_PUSH_INTERVAL_MS - (now - lastPushAt)).coerceAtLeast(0L)
    }

    private val initialized = AtomicBoolean(false)
    private val pushMutex = Mutex()

    /** 连续失败次数：只用于选补推间隔，成功一次归零 */
    private var failureStreak = 0

    /** 变更触发推送请求：CONFLATED 只保留最新一次，消费者串行处理，避免事件堆积 */
    private val pushRequests = Channel<Unit>(Channel.CONFLATED)

    /** 恢复预览结果（UI 确认后再 commit） */
    data class RestoreResult(
        val valid: List<KOiLRecordEntity>,
        val duplicates: Int,
        val errors: Int,
        val cloudRecordCount: Int,
        val skippedByTombstone: Int = 0,
        /**
         * 云端快照读不懂（不是本版能无损往返的格式）。
         * 此时**一条都不恢复**：v3 若只增字段，records 读得出、deleted 读不出，
         * 用户点「从云端恢复」就会把已删记录当可恢复记录重新插回本地。
         */
        val broken: Boolean = false,
    )

    // ===== 启动接入（KOiLApplication）=====

    fun init(scope: CoroutineScope) {
        if (!initialized.compareAndSet(false, true)) return
        scope.launch { startupCheck() }
        scope.launch { pushRequestLoop() }
        scope.launch { recordChangeCollector() }
    }

    // ===== 配置状态 =====

    /** 是否已配置（URL/账号/密码齐备；密码按密文或明文回退取值） */
    /**
     * 记下「这套配置已验证」：真正连通过一次（推送 / 还原 / 对账覆盖）就算数，
     * 不再要求用户额外点「測試連線」。地址、账号、密码任一变化后指纹对不上，
     * 徽章自动退回未验证。
     */
    private suspend fun markVerifiedAgainstConfig() {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val pwd = getAppPassword()
        if (!SyncConfig.isComplete(url, username, pwd)) return
        settings.setSyncVerifiedFingerprint(SyncConfig.fingerprint(url, username, pwd))
    }

    suspend fun isConfigured(): Boolean {
        if (!settings.syncEnabled.first()) return false
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        if (url.isBlank() || username.isBlank()) return false
        return getAppPassword().isNotBlank()
    }

    /**
     * 有效应用密码（Keystore 密文优先）。
     *
     * - 存储为空：从没设置过 → 回落内置默认密码；设置过又清空 → 返回空（用户主动停用，不得再偷偷连）；
     * - 存储非空但解不开（换机/重装后 Keystore 主密钥丢失）：返回空，按未配置处理，**不走默认兜底**，
     *   否则「解不开的密文」会被当成「没设置」，静默换成默认账号去连。
     */
    suspend fun getAppPassword(): String {
        val stored = settings.syncAppPassword.first()
        if (stored.isBlank()) {
            return SyncConfig.effectivePassword("", settings.syncPasswordEverSet.first())
        }
        return if (settings.syncPasswordEncrypted.first()) {
            CryptoHelper.decrypt(stored) ?: ""
        } else stored
    }

    /**
     * 连接测试（设置页「保存并测试连接」）：PROPFIND 验证认证与可达性。
     *
     * 三个 override 是「用刚输入的值直接测」的入口：落盘是异步的，写完再回头读存储等于拿
     * 「我以为是新的、其实是旧的」快照去认证（症状：重填密码保存报「账号密码不对」，再点一次
     * 账号框反而通了）。测试就该拿手里的草稿值测。
     *
     * 空值分工：调用方（SyncViewModel）已将三个草稿的空白统一转成 null，「没填」的语义权威在界面层；
     * 本函数只在 password 上再兜一层 isNotBlank —— `passwordOverride ?: getAppPassword()` 的含义是
     * 「null 才回落已有密码」，传空串会让请求带空密码出去、被误报成凭据错误。url/username 不需要
     * 同样兜底，空白会由 effectiveUrl / effectiveUsername 回落到默认值。
     */
    suspend fun testConnection(
        urlOverride: String? = null,
        usernameOverride: String? = null,
        passwordOverride: String? = null,
    ): Boolean {
        val url = SyncConfig.effectiveUrl(urlOverride ?: settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(usernameOverride ?: settings.syncUsername.first())
        val password = passwordOverride?.takeIf { it.isNotBlank() } ?: getAppPassword()
        if (url.isBlank() || username.isBlank() || password.isBlank()) return false
        return client.checkConnection(url, username, password)
    }

    // ===== 推送 =====

    /**
     * 推送（变更触发 / 定时 / 手动立即备份都走这里）。
     *
     * @param force true＝无视 30s 频率闸立即推；false＝与变更触发同口径，距上次成功推送不足
     *        [MIN_PUSH_INTERVAL_MS] 时跳过并返回 false。force 必须真的被读取，否则「绕过频率闸」
     *        只是碰巧成立。
     * @param allowOverwriteCorrupt 用户已在面板上明确授权覆盖读不懂的云端文件。只有
     *        `forceOverwriteCorrupt()` 传 true —— 自动推送与定时器永远不传，否则「读不懂就不许写」
     *        这条防线会被定时器绕过去。
     * @return 是否推送成功；force=false 被节流跳过时返回 false
     */
    /**
     * 真实连通的成功路径都记一次「这套配置已验证」：推送成功、从云端恢复成功。
     * 设置页「已連接」按这条判定——只要真的连通过一次，就不该继续显示未验证。
     */
    private suspend fun markVerifiedAgainstCurrentConfig() {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()
        if (SyncConfig.isComplete(url, username, password)) {
            settings.setSyncVerifiedFingerprint(SyncConfig.fingerprint(url, username, password))
        }
    }

    suspend fun pushNow(force: Boolean = true, allowOverwriteCorrupt: Boolean = false): Boolean {
        if (!isConfigured()) return false
        if (!force) {
            val last = settings.syncLastPushAt.first()
            if (AppClock.millis() - last < MIN_PUSH_INTERVAL_MS) return false
        }
        return pushWithRetry(allowOverwriteCorrupt)
    }

    /**
     * 变更推送的串行消费者：节流期内不丢事件，等到窗口结束再推；
     * 失败后延迟一段时间把请求重新放回 CONFLATED 队列，进程内补推，不依赖下次启动。
     */
    private suspend fun pushRequestLoop() {
        for (ignored in pushRequests) {
            // 首次配对还没对账完：自动推送会让对账面板形同虚设——
            // 用户还在「合并 / 以本机为准 / 以云端为准」之间犹豫，云端已被合并写回。
            // 显式入口（面板确认、立即备份、云端无快照时的首次上传）不走队列，各自直接 pushNow。
            if (!autoPushAllowed(isConfigured(), settings.syncFirstPairDone.first())) continue
            val last = settings.syncLastPushAt.first()
            val wait = pushWaitMs(last, AppClock.millis())
            if (wait > 0) kotlinx.coroutines.delay(wait)
            val ok = try {
                pushWithRetry()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                // 云端读不懂：重推不会让它变得可读，用户还没在对账面板上决定之前不要空转
                if (settings.syncLastStatus.first() != STATUS_FAIL_CORRUPT) {
                    val idx = failureStreak.coerceAtMost(FAILURE_RETRY_DELAYS_MS.lastIndex)
                    failureStreak++
                    kotlinx.coroutines.delay(FAILURE_RETRY_DELAYS_MS[idx])
                    pushRequests.trySend(Unit)
                }
            } else {
                // 成功一次就回到第一档，别让历史失败把后续间隔一直顶在最长
                failureStreak = 0
            }
        }
    }

    private suspend fun pushWithRetry(allowOverwriteCorrupt: Boolean = false): Boolean {
        pushMutex.withLock {
            var attempt = 0
            while (true) {
                try {
                    pushOnce(allowOverwriteCorrupt)
                    return true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: CorruptCloudSnapshotException) {
                    // 重试不会让别人的文件变得可读；状态行已写好，直接失败退出
                    return false
                } catch (e: Exception) {
                    attempt++
                    if (attempt <= retryDelaysMs.size) {
                        kotlinx.coroutines.delay(retryDelaysMs[attempt - 1])
                    } else {
                        settings.setSyncLastStatus("fail:${e.message?.take(60) ?: "网络错误"}")
                        return false
                    }
                }
            }
        }
    }

    private suspend fun pushOnce(allowOverwriteCorrupt: Boolean = false) {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        // 记录本次推送开始前的墓碑与撤销：推送期间用户新删除/新重录的键不能被本次 clear 掉
        val tombstonesAtStart = settings.syncDeletedKeys.first()
        val revivedAtStart = settings.syncRevivedKeys.first()
        val cacheAtStart = settings.syncDeletedCache.first()

        // 推送前先读云端快照：把其它设备已推、本机还没有的记录合进本地，
        // 再以「本地 ∪ 云端」的全量写回，避免后写者把先写者的记录整包覆盖。
        val snapshot = client.downloadWithMeta(url, BackupCodec.CLOUD_FILE_NAME, username, password)
        // 文件“存在”应以 404/非 404 为准，不能以内容是否为空判断：
        // 空文件若被当作不存在，上传会带 If-None-Match: *，服务端因文件已存在永久返回 412。
        val cloudExists = snapshot.content != null
        val cloudBody = snapshot.content?.takeIf { it.isNotBlank() }
        // 自动推送同样不能覆盖读不懂的云端文件：定时器不知道面板上发生过什么，
        // 它一旦把 v3/v4 快照当「0 条」推上去，别人的删除和归档就没了。
        // 这里置 fail:corrupt 让设置页给出人工入口（「仍然覆盖（会先留副本）」）。
        if (cloudBody != null && !allowOverwriteCorrupt && !isRoundTrippable(cloudBody)) {
            settings.setSyncLastStatus(STATUS_FAIL_CORRUPT)
            // 必须抛：正常 return 会让 pushWithRetry 认为「推成功了」，
            // 「立即备份」就会弹一句「备份完成」——实际一个字节都没上传。
            throw CorruptCloudSnapshotException()
        }
        val cloudParsed = cloudBody?.let { BackupCodec.parse(it) }
        val cloudDeleted = cloudParsed?.deleted ?: emptyList()
        if (cloudBody != null) mergeCloudIntoLocal(cloudBody)

        val records = recordDao.getRange("1970-01-01", "2999-12-31").inChronologicalOrder()
        // v4 口径：缓存是**修复用**的，不是常驻第四源。只有云端可能被旧版抹掉时它才参与，
        // 否则每次正常同步都要多写几百个历史上的删除（见 prepareSnapshot 注释）。
        val cache = cacheForRepair(cloudParsed?.version, cacheAtStart)
        val plan = prepareSnapshot(
            records, cloudDeleted, tombstonesAtStart, revivedAtStart, cache,
            history = cacheAtStart,
        )

        // 云端已经是这份内容：不再 PUT 一遍。
        // 最常见的来源是上一轮推送把云端独有记录合进了本地，表失效流 5s 后又会来一次请求——
        // 那次算出来的 JSON 与云端业务内容一致，传上去是把同一份数据原样覆盖，纯流量。
        // 比的是内容不是字节：exportTime 每次生成都取当前秒，逐字节比永远不相等。
        // 这不算"没同步"：内容相同即云端已镜像，收尾照常执行（清墓碑、写状态）。
        if (cloudBody == null || !BackupCodec.sameContent(cloudBody, plan.json)) {
            client.upload(
                url, BackupCodec.CLOUD_FILE_NAME, plan.json, username, password,
                expectedEtag = snapshot.etag, cloudExists = cloudExists,
            )
        }

        // 只清“推送开始前已存在”的墓碑；推送期间新增的删除必须保留到下一轮，
        // 否则本轮快照仍含被删记录，云端会把刚删掉的记录重新拉回来。
        settings.clearSyncDeletedKeys(tombstonesAtStart)
        // 缓存 = 本轮真正写出去的删除历史。v1 客户端读到 deleted 会整块抹掉（它重建 JSON），
        // 下次推送靠这份缓存把它补回去——不能靠「缓存为空」判首次，因为从没删过东西的设备也是空。
        settings.setSyncDeletedCache(plan.cache)
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        // 只清本轮真的从云端摘掉的那批撤销；推送期间新打的标记留到下一轮
        settings.setSyncRevivedKeys(settings.syncRevivedKeys.first() - plan.clearedRevived)
        settings.setSyncLastPushAt(AppClock.millis())
        // 首次真正推送成功 = "配置过同步"：墓碑判定据此生效
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        markVerifiedAgainstConfig()
        settings.setSyncLastStatus(
            "ok@${TimeFormats.minute()}"
        )
    }

    /**
     * 删除历史缓存什么时候参与合并 —— 它只承担**修复**职责，不是常驻第四源。
     *
     * 触发条件（v4 冻结方案）：云端可能被旧版客户端抹掉（version 为 1 或没有 version），
     * 或本机从没写出过 v2（`lastPushedBackupVersion < BACKUP_VERSION`）。
     * 其余情况缓存原样存着但不参与 —— 为一次偶发故障让每次正常同步都多写几百个
     * 历史上的删除，代价和收益不成比例。
     *
     * 判据用标记而不是「缓存非空」：从没删过东西的设备缓存也是空的，用它判首次等于永远不修复。
     */
    private suspend fun cacheForRepair(
        cloudVersion: Int?,
        cache: Map<String, Long>,
    ): Map<String, Long> {
        if (cache.isEmpty()) return emptyMap()
        val lastPushed = settings.lastPushedBackupVersion.first()
        val cloudMightBeWiped = cloudVersion == null || cloudVersion < BackupCodec.BACKUP_VERSION
        return if (cloudMightBeWiped || lastPushed < BackupCodec.BACKUP_VERSION) cache else emptyMap()
    }

    /**
     * 一次推送要写出去的东西：JSON、**本次真的写进 JSON** 的删除集、
     * 该存回本地的删除历史、本轮真摘掉的撤销键。
     *
     * `deleted` 与 `cache` 是两个集合不能合并：写出去只有墓碑 ∪ 云端（修复时才多一份缓存），
     * 而缓存要留住历史——拿「写出去的集合」覆盖缓存，正常推送一次就把修复能力清零了。
     */
    private data class SnapshotPlan(
        val json: String,
        val deleted: Map<String, Long>,
        val cache: Map<String, Long>,
        val clearedRevived: Set<String>,
    )

    /**
     * 组装要写回云端的快照。
     *
     * `deleted` = (本地墓碑 ∪ 云端 deleted ∪ 缓存) − 撤销 − 「本地还有记录的键」。
     * 最后一项是「数据赢过删除」：云端说删了、本机这条还在，保留记录并摘掉云端删除
     * （复活能再删，丢记录找不回）。
     *
     * 三处来源缺一不可：少了缓存，v1 客户端抹掉 deleted 后就永远补不回来；
     * 少了云端，两台设备交替推送会互相摘掉对方的删除。
     */
    private fun prepareSnapshot(
        records: List<KOiLRecordEntity>,
        cloudDeleted: List<BackupCodec.DeletedEntry>,
        tombstones: Set<String>,
        revived: Set<String>,
        /** 本次**参与**合并的缓存（不参与时传空） */
        cache: Map<String, Long>,
        now: Long = AppClock.millis(),
        /** 本地留存的全部删除历史：只用来算「该记住什么」，不参与写出 */
        history: Map<String, Long> = emptyMap(),
    ): SnapshotPlan {
        val localKeys = records.map { RecordMerger.keyOf(it.reoilDate, it.mileage) }.toHashSet()
        // 先按窗口/上限裁一遍：写出去的 JSON 与本地缓存必须同一口径，否则超窗口的键
        // 每次被裁掉、下次又原样进来，永远循环、永远写不出去、永远占着
        val mergedForWrite = BackupCodec.pruneTombstones(
            RecordMerger.mergeTombstones(tombstones, cloudDeleted, cache, now),
            now,
        )
        // 缓存要「全部历史」：缓存参与与否只决定写不写出去，不决定记不记得住
        val mergedAll = if (history.isEmpty()) mergedForWrite else BackupCodec.pruneTombstones(
            RecordMerger.mergeTombstones(tombstones, cloudDeleted, history, now),
            now,
        )
        val dataWins = RecordMerger.dataWinsOverDeletion(mergedAll, localKeys, revived)
        val target = mergedForWrite.filterKeys { it !in revived && it !in dataWins }
        val cacheOut = mergedAll.filterKeys { it !in revived && it !in dataWins }
        val json = BackupCodec.buildBackup(
            records.toList(),
            BuildConfig.VERSION_NAME,
            target.map { BackupCodec.DeletedEntry(it.key, it.value) },
        )
        return SnapshotPlan(json, target, cacheOut, revived + dataWins)
    }

    /**
     * 把云端快照中本机缺少的记录插入本地（同日同里程复合键去重，跳过删除墓碑）。
     * 云端文件损坏/格式不认识时跳过合并，仍允许本地快照覆盖坏文件，避免同步被永久卡死。
     */
    private suspend fun mergeCloudIntoLocal(cloudJson: String): Int {
        val parsed = try {
            BackupCodec.parse(cloudJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 解析失败会直接跳过合并、随后可能被本地快照覆盖：留一条日志，别让云端坏文件静默消失
            android.util.Log.w("KOiL", "cloud snapshot unparsable, merge skipped: ${e.javaClass.simpleName} ${e.message}")
            return 0
        }
        if (parsed.records.isEmpty() && parsed.deleted.isEmpty()) return 0
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val localKeys = local.map { RecordMerger.keyOf(it.reoilDate, it.mileage) }.toHashSet()
        val tombstones = settings.syncDeletedKeys.first()
        val cache = cacheForRepair(parsed.version, settings.syncDeletedCache.first())
        val revived = settings.syncRevivedKeys.first()
        // 有效墓碑不只本地那一份：云端 deleted 与缓存里的删除同样要挡，
        // 否则「只拉不推」的设备（B 打开应用、不写云端）看到 v1 快照就会把已删记录复活
        val merged = RecordMerger.mergeTombstones(
            tombstones, parsed.deleted, cache, AppClock.millis(),
        )
        // 数据赢过删除：本地还有这条 → 登记撤销，下次推送把云端那条删除摘掉
        RecordMerger.dataWinsOverDeletion(merged, localKeys, revived)
            .forEach { settings.markRecordRevived(it) }
        val effective = RecordMerger.effectiveTombstones(merged, revived)
        val missing = RecordMerger.missing(parsed.records, local, effective)
        if (missing.isEmpty()) return 0
        return recordDao.insertAllIgnore(missing).count { it != -1L }
    }

    // ===== 恢复 =====

    /**
     * 下载云端快照并生成合并预览（不写库）。
     *
     * 返回 null：未配置，或云端没有备份。
     * 返回 `broken = true`：文件在、但本版读不懂（不是能无损往返的格式）——一条都不许恢复，
     * 否则 v3 的 `deleted` 读不出来，已删记录会被当成可恢复记录插回本地。
     */
    suspend fun restorePreview(): RestoreResult? {
        if (!isConfigured()) return null
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        val json = client.download(url, BackupCodec.CLOUD_FILE_NAME, username, password)
            ?.takeIf { it.isNotBlank() } ?: return null
        // 恢复也是「读别人的文件」：读不懂就不许动本地库，否则 v3 的 deleted 读不出来，
        // 已删记录会被当成可恢复记录重新插回来——推送那条路堵住了，这条没有
        if (!isRoundTrippable(json)) {
            return RestoreResult(emptyList(), 0, 0, 0, 0, broken = true)
        }
        // 一次解析同时拿到总条数与有效记录（避免 countRecords + parseRecords 把大 JSON 解析两遍）
        val parsed = BackupCodec.parse(json)
        val total = parsed.total

        // 与本地比对：同日同里程视为重复（沿用 CSV 导入的复合键口径，Double 精确比较）
        val existing = recordDao.getRange("1970-01-01", "2999-12-31")
        val keys = existing.map { it.reoilDate to it.mileage }.toSet()
        // 删除墓碑优先于重复判定：本机刚删掉的键，云端旧快照还在时必须跳过，
        // 不能让“恢复预览”把它重新算成可恢复记录，否则 startupCheck 会复活已删数据。
        val tombstones = settings.syncDeletedKeys.first()
        val candidates = RecordMerger.withoutTombstones(parsed.records, tombstones)
        val skippedByTombstone = parsed.records.size - candidates.size
        val valid = mutableListOf<KOiLRecordEntity>()
        var duplicates = 0
        for (r in candidates) {
            if (r.reoilDate to r.mileage in keys) duplicates++
            else valid.add(r.toEntity())
        }
        return RestoreResult(
            valid = valid,
            duplicates = duplicates,
            errors = (total - parsed.records.size).coerceAtLeast(0),
            cloudRecordCount = total,
            skippedByTombstone = skippedByTombstone,
        )
    }

    /**
     * 提交恢复：批量插入 valid（IGNORE 幂等防重）。返回实际插入数。
     *
     * 必须与推送互斥：恢复是「改本机」，若期间后台推送（记录变更订阅 / 启动补推）先读到
     * 恢复**之前**的记录集合再 PUT，云端就会被旧快照盖掉。本机会在下一次推送补回，
     * 但两机交替推送时会把不一致窗口放大，若期间还合入墓碑还会扩散删除。
     */
    suspend fun restoreCommit(result: RestoreResult): Int =
        pushMutex.withLock { restoreCommitLocked(result) }

    private suspend fun restoreCommitLocked(result: RestoreResult): Int {
        // 预览与确认之间用户可能又删了记录：提交前必须再读一次墓碑，否则预览里的
        // 那条已删记录会被用户点“恢复”重新插回来。
        val tombstones = settings.syncDeletedKeys.first()
        val pending = result.valid.filterNot {
            RecordMerger.isTombstoned(it.reoilDate, it.mileage, tombstones)
        }
        val inserted = if (pending.isEmpty()) 0
        else recordDao.insertAllIgnore(pending).count { it != -1L }
        // 恢复不是推送：不能写 syncLastPushAt（否则设置页显示「已同步」、且 30s 推送节流闸会吞掉
        // 恢复后的首次真实推送）。状态单独标 restore@，与 ok@ 区分。
        // inserted=0（云端与本机一致 / 全被墓碑覆盖）不再写 restore@——否则看起来像"刚恢复过
        // 一批数据"，用户会以为丢了又找回来了；改写 restore-none@ 明确"无需恢复"，
        // 设置页按前缀区分显示。两者都以 restore 开头：曾执行过恢复 = 曾配置过同步。
        markVerifiedAgainstCurrentConfig()
        markVerifiedAgainstConfig()
        settings.setSyncLastStatus(
            (if (inserted > 0) "restore@" else "restore-none@") +
                TimeFormats.minute()
        )
        return inserted
    }


    // ===== 首次配对对账（PR ②） =====

    /** 对账预览：两边差集 + 云端原始快照 + 那张快照的 ETag（后续 PUT 直接复用它，不再多发一次 GET） */
    data class ReconcilePreview(
        val stats: SyncReconcile.Stats,
        val cloudJson: String,
        val etag: String?,
    )

    /**
     * 对账探测的三种结局。**必须分开**：
     * - [NoCloud] 云端没有文件 → 正常首传
     * - [Ready] 读得懂 → 弹面板
     * - [Corrupt] **文件在、但读不懂** → 一个字都不许写
     *
     * 三态合并成「null」是丢数据的经典写法：一个看不懂的 v2 快照会被当成「云端没备份」，
     * 然后被本地快照整体覆盖，另一台设备再也看不到原内容。所以这里宁可用一个类型，
     * 也不让调用方靠 `null` 去猜。
     */
    sealed interface ReconcileProbe {
        data object NoCloud : ReconcileProbe
        data class Ready(val preview: ReconcilePreview) : ReconcileProbe
        data class Corrupt(val raw: String, val reason: String) : ReconcileProbe
    }

    /** 读不懂的具体原因。措辞只留这一处，两条路径才不会一处改了另一处没改 */
    private fun rejectReason(raw: String): String {
        if (!BackupCodec.looksLikeBackup(raw)) return "云端文件不是备份格式"
        // 走到这里 version 一定非空：isRoundTrippable 对「没有 version」是放行的
        val version = BackupCodec.parse(raw).version
        return "备份版本 $version 超出本版能力"
    }

    /**
     * 这份云端文件能不能被本版**无损往返**：结构是备份 + 版本在本版能力范围内
     * （没有 version 的旧格式按可往返处理）。自动推送与对账面板共用这一条判据，
     * 否则两条路径会一个拦住、一个照样覆盖。
     */
    private fun isRoundTrippable(raw: String): Boolean {
        if (!BackupCodec.looksLikeBackup(raw)) return false
        val version = BackupCodec.parse(raw).version ?: return true
        // v1 读作「deleted 空集」，写回时升成 v2——这是升级，不丢任何语义；
        // v2 是本版格式；v3 及以后读不懂它多了什么，必须拦住。
        return version in 1..BackupCodec.BACKUP_VERSION
    }

    /**
     * 拉云端快照并算差集。**不写库、不写云端。**
     * 未配置时返回 [ReconcileProbe.NoCloud]（调用方已有 isConfigured 前置判断，这里不重复区分）。
     */
    suspend fun probeReconcile(): ReconcileProbe {
        if (!isConfigured()) return ReconcileProbe.NoCloud
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()

        val snapshot = client.downloadWithMeta(url, BackupCodec.CLOUD_FILE_NAME, username, password)
        val body = snapshot.content?.takeIf { it.isNotBlank() } ?: return ReconcileProbe.NoCloud
        // 文件在、但结构不是备份（错误页 / 截断 / 别的格式）→ 一个字都不许写。
        // 不能用「parse 出 0 条」来判断：合法空备份也是 0 条，两者混同就是拿别人的数据去覆盖。
        // 判据与自动推送**共用** isRoundTrippable，两条路径不能各算各的
        if (!isRoundTrippable(body)) {
            return ReconcileProbe.Corrupt(body, rejectReason(body))
        }
        val parsed = BackupCodec.parse(body)
        // 云同步要的不是「这个数字我认识」，而是「我能无损往返」：读进来再原样写回去，语义不能少。
        // 只接受本版写出的版本（以及无 version 的旧格式）。用 isKnownBackupVersion 判会放过 v2：
        // parse 只读 records、buildBackup 不写 deleted，结果是把别人的 v2 降级成 v1 写回云端，
        // 那些 deleted 静默消失、删除扩散失效——不报错、不提示，比"读不懂"更难发现。
        // PR ③ 把 BACKUP_VERSION 升到 2 并真的读写 deleted 之后，这条判定自动跟随。
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val tombstones = settings.syncDeletedKeys.first()
        return ReconcileProbe.Ready(
            ReconcilePreview(
                stats = SyncReconcile.compute(local, parsed.records, tombstones),
                cloudJson = body,
                etag = snapshot.etag,
            )
        )
    }

    /**
     * 已配对设备遇到「云端读不懂」时的唯一出路：重新探一次，**读不懂才返回**，
     * 由调用方把面板挂出来；云端已被别的设备改回可读（Ready）或文件没了（NoCloud）就返回 null，
     * 调用方继续常规推送，不用挂一个没有内容的 corrupt 面板。
     *
     * 只在上次状态确实是 corrupt 时才发这次 GET——决策独立于 ViewModel，
     * 所以它能在 manager 层被钉住（UI 层没有 coroutines-test，测不到）。
     *
     * **网络/服务端失败会抛**（`downloadWithMeta` 非 2xx 直接 `error(...)`）：调用方必须兜底，
     * 别在手势回调里裸调，否则崩在主线程。
     */
    suspend fun reprobeCorruptIfNeeded(): ReconcileProbe.Corrupt? {
        if (settings.syncLastStatus.first() != STATUS_FAIL_CORRUPT) return null
        return probeReconcile() as? ReconcileProbe.Corrupt
    }

    /**
     * 用户坚持覆盖一个读不懂的云端快照：先另存副本，再推。
     * 不先留副本就是在赌「用户不需要那份看不懂的数据」——这个赌不该由我们下。
     */
    suspend fun forceOverwriteCorrupt(raw: String): Boolean {
        backupBeforeOverwrite(raw)
        // 用户在面板上明确选了「仍然覆盖」：这是唯一允许越过「读不懂就不许写」的入口
        return pushNow(force = true, allowOverwriteCorrupt = true)
    }


    /**
     * 执行用户的选择。
     *
     * - 合并：只把云端独有（且不是本机已删）的记录插进本地，再以本地全量写回云端——**不删任何东西**
     * - 以本机为准：先把旧云端快照另存本地副本，再用本地全量覆盖云端
     * - 以云端为准：先把旧云端快照另存本地副本，再按云端重建本地（删本机独有、用云端覆盖冲突）
     */
    suspend fun applyReconcile(preview: ReconcilePreview, mode: SyncReconcile.Mode): Boolean {
        if (!isConfigured()) return false
        return pushMutex.withLock {
            try {
                when (mode) {
                    SyncReconcile.Mode.MERGE -> {
                        mergeCloudIntoLocal(preview.cloudJson)
                        uploadLocalSnapshot(preview.etag, preview.cloudJson)
                    }
                    SyncReconcile.Mode.LOCAL_WINS -> {
                        backupBeforeOverwrite(preview.cloudJson)
                        uploadLocalSnapshot(preview.etag, preview.cloudJson)
                    }
                    SyncReconcile.Mode.CLOUD_WINS -> {
                        backupBeforeOverwrite(preview.cloudJson)
                        applyCloudAsTruth(preview.cloudJson)
                    }
                }
                // 用户在面板上定过了：此后自动推送才允许跑
                settings.setSyncFirstPairDone()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebDavConflictException) {
                // 面板可能停留很久，期间别的设备推过：这不是网络问题，调用方要重跑一次对账。
                // 状态串只存 key：数据层不该产出人类语言（英/繁中用户会看到一句中文）
                settings.setSyncLastStatus("fail:conflict")
                throw e
            } catch (e: Exception) {
                settings.setSyncLastStatus("fail:${e.message?.take(60) ?: "对账失败"}")
                false
            }
        }
    }

    /** 用本地全量覆盖云端；ETag 来自对账那次 GET，不额外请求 */
    private suspend fun uploadLocalSnapshot(expectedEtag: String?, cloudJson: String? = null) {
        val url = SyncConfig.effectiveUrl(settings.syncUrl.first())
        val username = SyncConfig.effectiveUsername(settings.syncUsername.first())
        val password = getAppPassword()
        val tombstonesAtStart = settings.syncDeletedKeys.first()
        val revivedAtStart = settings.syncRevivedKeys.first()
        val cacheAtStart = settings.syncDeletedCache.first()
        val records = recordDao.getRange("1970-01-01", "2999-12-31").inChronologicalOrder()
        val cloudParsed = cloudJson?.let { BackupCodec.parse(it) }
        val cloudDeleted = cloudParsed?.deleted ?: emptyList()
        val cache = cacheForRepair(cloudParsed?.version, cacheAtStart)
        val plan = prepareSnapshot(
            records, cloudDeleted, tombstonesAtStart, revivedAtStart, cache,
            history = cacheAtStart,
        )
        client.upload(
            url, BackupCodec.CLOUD_FILE_NAME,
            plan.json,
            username, password, expectedEtag = expectedEtag, cloudExists = true,
        )
        settings.clearSyncDeletedKeys(tombstonesAtStart)
        settings.setSyncDeletedCache(plan.cache)
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        settings.setSyncRevivedKeys(settings.syncRevivedKeys.first() - plan.clearedRevived)
        settings.setSyncLastPushAt(AppClock.millis())
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        markVerifiedAgainstConfig()
        settings.setSyncLastStatus(
            "ok@" + TimeFormats.minute()
        )
    }

    /**
     * 以云端为准重建本地：删本机独有、冲突项用云端内容覆盖、补上云端独有。
     *
     * 同步侧的删除**不写墓碑**（v4 口径：因云端命中而删的本地记录不进墓碑、不进缓存、不进删除历史），
     * 否则用户下次推送又会把它推回云端，等于「服从云端」只生效一次。
     */
    private suspend fun applyCloudAsTruth(cloudJson: String) {
        val parsed = BackupCodec.parse(cloudJson)
        val cloudDeleted = parsed.deleted.associate { it.key to it.at }
        val cloudByKey = LinkedHashMap<String, BackupCodec.RecordData>()
        parsed.records.forEach {
            cloudByKey.putIfAbsent(RecordMerger.keyOf(it.reoilDate, it.mileage), it)
        }
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val localKeys = HashSet<String>(local.size)
        val toDelete = mutableListOf<Long>()
        val toInsert = mutableListOf<KOiLRecordEntity>()
        local.forEach { r ->
            val key = RecordMerger.keyOf(r.reoilDate, r.mileage)
            localKeys.add(key)
            val c = cloudByKey[key]
            when {
                // 本机独有，或云端把它标成 deleted：跟随云端 → 丢弃。
                // 同步侧删除不写墓碑、不进缓存（否则下次推送又把它推回云端，
                // 等于「服从云端」只生效一次）
                c == null -> toDelete.add(r.id)
                !SyncReconcile.sameContent(r, c) -> {            // 同键不同内容：以云端为准
                    toDelete.add(r.id)
                    toInsert.add(c.toEntity())
                }
            }
        }
        cloudByKey.forEach { (key, c) -> if (key !in localKeys) toInsert.add(c.toEntity()) }
        // 事务：删一半被杀进程会留下「既没旧行也没新行」的洞，用户下次打开只看到少了几条
        db.withTransaction {
            toDelete.forEach { recordDao.deleteById(it) }
            if (toInsert.isNotEmpty()) recordDao.insertAllIgnore(toInsert)
        }

        // 用户刚同意服从云端：撤销标记必须清掉，否则下次推送会把云端的删除又摘回来
        settings.clearRevivedKeys()
        // 缓存按云端重建：否则下次推送缓存的「自愈」又把刚服从过的删除撤掉一遍。
        // 云端 records 里还有的同键以记录为准（数据赢过删除）
        settings.setSyncDeletedCache(cloudDeleted.filterKeys { it !in cloudByKey })
        // 这批本地墓碑已经作废：缓存按云端重建、记录以云端为准，
        // 留着只是「永远不再生效」的一批键，白占 180 天窗口
        settings.clearSyncDeletedKeys(settings.syncDeletedKeys.first())
        settings.setLastPushedBackupVersion(BackupCodec.BACKUP_VERSION)
        // 显式声明「配置过」：不能靠 lastStatus 的 "restore@" 前缀间接让墓碑判定生效——
        // 将来改状态文案，墓碑会静默失效，已删记录下次推送就会被拉回来
        settings.setSyncEverConfigured()
        markVerifiedAgainstCurrentConfig()
        markVerifiedAgainstConfig()
        settings.setSyncLastStatus(
            "restore@" + TimeFormats.minute()
        )
    }

    /** 覆盖前另存的云端副本（设置页「从副本恢复」用） */
    data class LocalBackup(
        val file: File,
        /** 文件名里的 UTC 时间戳（裁剪排序靠它，别改格式） */
        val stamp: String,
        /** 展示用：本地时区的 MM-dd HH:mm（UTC 串直接给用户看，早晚差 8 小时对不上自己刚操作的时间） */
        val displayTime: String,
        val recordCount: Int,
        /**
         * 这份副本现在还能往本地补进几条。
         *
         * 只报总条数会误导：副本存的是「覆盖前的云端全量」，其中绝大部分往往已经在本地了，
         * 点恢复得到 0 条新增、只弹一句「无需恢复」——用户看到的就是「点了没用」。
         * -1 = 文件读不懂；0 = 已全部合并，只剩删除价值。
         */
        val mergeable: Int,
    )

    /** 把文件名里的 UTC 时间戳转成本地可读时间；解析失败就原样返回（不吞掉信息） */
    private fun formatBackupStamp(stamp: String): String =
        TimeFormats.parseFileStampUtc(stamp)?.let { TimeFormats.minute(it) } ?: stamp

    /** 列出本地副本，最新的在前。recordCount = -1 表示这份副本本身读不懂 */
    suspend fun listLocalBackups(): List<LocalBackup> = withContext(Dispatchers.IO) {
        // 本地全量与墓碑各取一次，别在每份副本的循环里反复查
        val local = recordDao.getRange("1970-01-01", "2999-12-31")
        val tombstones = RecordMerger.effectiveTombstones(
            settings.syncDeletedKeys.first().associateWith { 0L },
            settings.syncRevivedKeys.first(),
        )
        val dir = File(context.filesDir, "sync-backups")
        dir.listFiles { f: File -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
            ?.sortedByDescending { it.name }
            ?.map { f ->
                val text = try {
                    f.readText()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                val parsed = if (BackupCodec.looksLikeBackup(text)) BackupCodec.parse(text) else null
                val stamp = f.name.removePrefix(LOCAL_BACKUP_PREFIX).removeSuffix(".json")
                LocalBackup(
                    file = f,
                    stamp = stamp,
                    displayTime = formatBackupStamp(stamp),
                    recordCount = parsed?.records?.size ?: -1,
                    // 与「从云端恢复」同一把闸：墓碑挡住的键不算可补入
                    mergeable = parsed?.let { RecordMerger.missing(it.records, local, tombstones).size } ?: -1,
                )
            }
            .orEmpty()
    }

    /** 删除单份副本；文件不在也算成功（幂等） */
    suspend fun deleteLocalBackup(backup: LocalBackup): Boolean = withContext(Dispatchers.IO) {
        runCatching { !backup.file.exists() || backup.file.delete() }.getOrDefault(false)
    }

    /** 清空所有覆盖前副本，返回真正删掉的份数 */
    suspend fun clearLocalBackups(): Int = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "sync-backups")
        dir.listFiles { f: File -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
            ?.count { runCatching { it.delete() }.getOrDefault(false) }
            ?: 0
    }

    /**
     * 从副本恢复：只插入、不删本地（与「从云端恢复」同口径）。返回插入条数，副本读不懂返回 -1。
     * 与 [restoreCommit] 同理，恢复期间不许并发推送。
     */
    suspend fun restoreFromLocalBackup(backup: LocalBackup): Int = withContext(Dispatchers.IO) {
        pushMutex.withLock { restoreFromLocalBackupLocked(backup) }
    }

    private suspend fun restoreFromLocalBackupLocked(backup: LocalBackup): Int {
        val records = try {
            BackupCodec.parse(backup.file.readText()).records
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return -1
        }
        // 本机删过的键不复活：与云端恢复同一条墓碑闸
        val tombstones = settings.syncDeletedKeys.first()
        val pending = RecordMerger.withoutTombstones(records, tombstones)
        if (pending.isEmpty()) return 0
        return recordDao.insertAllIgnore(pending.map { it.toEntity() }).count { it != -1L }
    }

    /**
     * 破坏性覆盖前，把旧云端快照另存成本地副本（`koil_backup.before-<UTC>.json`），只保留最近 3 份。
     * 覆盖是不可逆的：本机独有记录一旦被云端版本盖掉，没有副本就再也找不回来。
     */
    internal suspend fun backupBeforeOverwrite(cloudJson: String): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.filesDir, "sync-backups").apply { mkdirs() }
            // UTC + 毫秒：同一秒内连点两次也不能互相覆盖，否则「保留最近 3 份」会退化成一个
            val stamp = TimeFormats.fileStampUtc()
            var file = File(dir, LOCAL_BACKUP_PREFIX + "$stamp.json")
            var seq = 1
            while (file.exists()) {
                seq++
                file = File(dir, LOCAL_BACKUP_PREFIX + "$stamp-$seq.json")
            }
            file.writeText(cloudJson)
            val kept = dir.listFiles { f -> f.name.startsWith(LOCAL_BACKUP_PREFIX) }
                ?.sortedBy { it.name }
                .orEmpty()
            // 保留最近 3 份：按文件名（含时间戳）升序，删掉靠前的
            if (kept.size > 3) kept.dropLast(3).forEach { it.delete() }
            file
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** 首拉自动恢复：本地空库且已配置 → 直接恢复（合并预览全 valid 场景） */
    private suspend fun startupCheck() {
        try {
            val configured = isConfigured()
            if (!configured) return
            if (recordDao.count() == 0) {
                val preview = restorePreview()
                if (preview?.valid?.isNotEmpty() == true) {
                    restoreCommit(preview)
                }
                // 本地空但墓碑非空：云端快照里对应的记录已被本机删除，不能通过
                // startupCheck 自动恢复。全部被墓碑覆盖时 preview.valid 为空，
                // 这里推一次空/剩余快照，清墓碑并让云端镜像本地删除。
                if (settings.syncDeletedKeys.first().isNotEmpty()) {
                    pushWithRetry()
                }
            } else {
                // 本地有数据：上次推送失败则补推一次（失败重试，不进恢复路径）。
                // 与变更订阅同一道闸：首次配对未对账时不得自动推。
                val lastStatus = settings.syncLastStatus.first()
                val paired = settings.syncFirstPairDone.first()
                if (lastStatus.startsWith("fail:") && autoPushAllowed(configured, paired)) {
                    pushWithRetry()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 启动检查失败不阻断启动，下次记录变更/手动备份会自动重试
        }
    }

    // ===== 变更订阅 =====

    private suspend fun recordChangeCollector() {
        // 采用 Room 表级失效流——只在 koil_record 有写入时发一个"表名集合"信号，
        // 不跑查询、不物化实体，避免 observeAll() 把整张表拉成 List<Entity>
        // 再 distinctUntilChanged() 对列表做全量 equals（每次写入 O(n) 对象比较、O(n) 内存分配）。
        // 失效流对插入/更新/删除都会触发，语义比"行数变化"更完整（编辑记录同样会推）。
        // onStart 补一次：失效流不像 observeAll 那样在订阅瞬间就发首个值，这里显式补上，
        // 实现"每次启动检查一次云端是否需要推送"的语义（内部受 30s 最小间隔节流）。
        db.invalidationTracker.createFlow("koil_record")
            .onStart { emit(setOf("koil_record")) }
            .debounce(RECORD_DEBOUNCE_MS)
            // 只丢一个“有变更”的信号，由 pushRequestLoop 负责节流等待/失败补推；
            // 直接在 collect 里 pushIfAllowed 的话，30s 内的事件会被 return 掉且永不补发。
            .collect { pushRequests.trySend(Unit) }
    }
}
