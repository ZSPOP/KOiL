package com.llpop.koil.data.local

import android.util.Log
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.RecordMerger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * **用户写入**的唯一入口（云同步写库不走这里，直接拿裸 DAO）。
 *
 * 分开的理由：墓碑/撤销这两套标记只该由「人」的动作触发。
 * - 用户新增/编辑命中墓碑 → 打撤销标记（撤销高于墓碑，「删错了重录」不能被当场删掉）；
 * - 用户删除 → 写墓碑 + 清该键的撤销标记；
 * - 同步插入 / 同步侧删除 → 一个标记都不许留（否则下次推送又把这些改动当成本机主张推上去）。
 *
 * 只接管写，不接管读：查询路径直连 DAO，多一层转发只会让调用点变多、没有收益。
 */
class RecordStore(
    private val dao: KOiLRecordDao,
    private val settings: AppSettings,
) {

    /** 用户新增一条。命中墓碑（删过又重录）时打撤销标记 */
    suspend fun insert(record: KOiLRecordEntity): Long {
        markRevivedIfTombstoned(listOf(record))
        return dao.insert(record)
    }

    /** 用户批量写入（CSV 导入、备份恢复）。同键重复按忽略处理 */
    suspend fun insertAll(entities: List<KOiLRecordEntity>): Int {
        if (entities.isEmpty()) return 0
        markRevivedIfTombstoned(entities)
        return dao.insertAllIgnore(entities).count { it != -1L }
    }

    /** 用户编辑。日期/里程可能被改，按「新键」判定撤销 */
    suspend fun update(record: KOiLRecordEntity) {
        markRevivedIfTombstoned(listOf(record))
        dao.update(record)
    }

    /**
     * 用户删除。成功推送过云同步才留墓碑（否则无意义累积）。
     *
     * **顺序不能反**：先删记录、再写墓碑。反过来的话，两步之间进程被杀会留下
     * 「墓碑在 + 记录还在」的不一致态——同步侧 [RecordMerger.dataWinsOverDeletion]
     * 见到本地仍有这条，会把刚写的墓碑登记成「撤销」并在下次推送摘掉云端的删除，
     * 于是这次删除被永久撤销，用户再也删不掉这条。
     *
     * 按现在的顺序，崩溃或墓碑写失败的后果是「云端这条还在、本地却没有墓碑」：
     * 下次推送会先把云端快照合进本地，判定成「云端有、本地没有、也没删过」，
     * 把这条插回本地——删除等于被撤销。所以墓碑写失败必须如实上报给调用方
     * （见返回值），既不能当删除失败，也不能静默当成功。
     */
    suspend fun delete(record: KOiLRecordEntity): DeleteOutcome = deleteWith(
        record = record,
        everConfigured = { settings.syncEverConfigured.first() },
        writeTombstone = { settings.markRecordDeleted(record.reoilDate, record.mileage) },
    )

    /**
     * [delete] 的可注入实现：两个 IO 动作由调用方传进来，「重试几次、失败报什么」留在这里。
     * 有了这个接缝，测试能直接构造「墓碑写失败」，不必伪造整个 [AppSettings]。
     *
     * 不把两个 lambda 做成 [delete] 的默认参数，是为了让调用契约保持 `delete(record)` 一种形态，
     * 注入点只对同模块测试开放。
     */
    internal suspend fun deleteWith(
        record: KOiLRecordEntity,
        everConfigured: suspend () -> Boolean,
        writeTombstone: suspend () -> Unit,
    ): DeleteOutcome {
        dao.deleteById(record.id)
        // 走到这里记录已经不在库里了：剩下的只决定「云端那条何时被摘」。
        // 写失败不能报删除失败（记录确实已删，报失败会让界面与列表自相矛盾），
        // 但也不能当完全成功（墓碑丢了下次推送会把这条合回来），所以单独返回 SyncMarkFailed。
        repeat(TOMBSTONE_ATTEMPTS) { attempt ->
            try {
                // 判定读 hasEverConfiguredSync 标记：「URL 非空 + 用户名非空」会被内置默认地址架空；
                // 从未配置过云同步就不需要墓碑，直接算成功
                if (!everConfigured()) return DeleteOutcome.Deleted
                writeTombstone()
                return DeleteOutcome.Deleted
            } catch (e: CancellationException) {
                // 挂起点取消必须透传，不能被当成「写失败」吞掉
                throw e
            } catch (e: Exception) {
                Log.w(
                    "KOiL",
                    "delete tombstone write failed (${attempt + 1}/$TOMBSTONE_ATTEMPTS): " +
                        "${e.javaClass.simpleName} ${e.message}",
                )
                // 两次之间让一下：若首次失败是 DataStore 并发写竞争，紧贴着重试大概率同样失败
                if (attempt < TOMBSTONE_ATTEMPTS - 1) delay(TOMBSTONE_RETRY_DELAY_MS)
            }
        }
        return DeleteOutcome.SyncMarkFailed
    }

    /**
     * 只对**命中墓碑**的记录打撤销标记。
     * 没删过的记录不该进这个集合——集合里每多一个键，推送时就多摘一条云端的删除，
     * 而那条删除是别的设备真实做过的动作。
     */
    private suspend fun markRevivedIfTombstoned(entities: List<KOiLRecordEntity>) {
        val tombstones = settings.syncDeletedKeys.first()
        if (tombstones.isEmpty()) return
        entities.forEach { r ->
            val key = RecordMerger.keyOf(r.reoilDate, r.mileage)
            if (key in tombstones) settings.markRecordRevived(key)
        }
    }

    private companion object {
        /** 墓碑写入尝试次数：首次 + 一次重试 */
        const val TOMBSTONE_ATTEMPTS = 2

        /** 两次尝试之间的间隔：绕开 DataStore 并发写的瞬时竞争 */
        const val TOMBSTONE_RETRY_DELAY_MS = 50L
    }
}

/**
 * 删除结果。删行失败仍走异常；这里只区分「墓碑是否写入」。
 *
 * 两类失败对用户的含义完全不同：
 * - 删行失败 = 记录还在，可以重试，界面弹「删除失败」
 * - 墓碑失败 = 记录已经删了，但云同步不知道，下次推送可能把它合回来，界面要如实说明
 */
enum class DeleteOutcome {
    /** 删行成功，墓碑已写入（或从未配置云同步、本来就不需要写） */
    Deleted,

    /** 删行成功，墓碑两次都没写成：下次同步可能把这条记录恢复回来 */
    SyncMarkFailed,
}
