package com.llpop.koil.data.local

import android.util.Log
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.RecordMerger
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
     * 按现在的顺序，崩溃后果只是「云端这条暂时还在」，下次推送用快照覆盖即可自愈。
     */
    suspend fun delete(record: KOiLRecordEntity) {
        dao.deleteById(record.id)
        // 走到这里记录已经删掉了：下面两步只决定「云端那条何时被摘」，任一失败都不能
        // 当删除失败上报 —— 否则界面说「删除失败」、列表里却已经没了，且墓碑没写会被
        // 下次推送当成「本地仍有这条」而摘掉云端的删除。漏写的墓碑由快照覆盖自愈。
        runCatching {
            // 判定读 hasEverConfiguredSync 标记：「URL 非空 + 用户名非空」会被内置默认地址架空
            if (settings.syncEverConfigured.first()) {
                settings.markRecordDeleted(record.reoilDate, record.mileage)
            }
        }.onFailure { Log.w("KOiL", "delete tombstone write failed: ${it.message}") }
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
}
