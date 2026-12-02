package gov.anzong.androidnga.db.cache

import com.client.androidnga.core.data.model.ImageDimension
import gov.anzong.androidnga.account.AccountDataScope
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 图片尺寸的落库通道：渲染层把「这一楼所有已知图片的宽高」异步写回缓存行。
 *
 * 为什么单独开一个线程而不是让调用方自己切线程：写入点在 Compose 的 Glide 回调里，
 * 也就是主线程上，一屏几十张图连着回调时同步写库会直接卡住滚动。
 *
 * 为什么每次写整张表而不是只写一张图：整张表是 [com.client.androidnga.core.data.model.ThreadPostInfo.imageSizes]
 * 的快照，覆盖写天然幂等；只写单张图就得先读行、改 JSON、再写回，
 * 中间被 [CacheDao.savePage] 的整行 REPLACE 插一脚还会丢更新。
 *
 * 单线程队列保证同一楼的多次覆盖按顺序落地，中途失败只影响这一次（下次加载完成还会再写）。
 * 这一层只是加速：写不进去时渲染依然正确，只是下次进帖子还得等 Glide 把 intrinsic 尺寸回来。
 */
object ImageSizeStore {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "image-size").apply { isDaemon = true }
    }

    /**
     * 把 [sizes] 异步覆盖写进 `(uid, tid, pid)` 这一行的尺寸列。
     *
     * @param tid 主题 id；0 表示来源没有真实帖子（样例页、测试），直接跳过
     * @param pid 楼层 id；主楼恒为 0，但 0 也是合法主键值，所以这里**不能**把 pid 当非法值挡掉，
     *            只挡 tid
     * @param sizes 这一楼当前的完整尺寸表，调用方传的是楼层对象里那张表的快照
     */
    @JvmStatic
    fun record(tid: Int, pid: Int, sizes: Map<String, ImageDimension>) {
        if (tid <= 0 || sizes.isEmpty()) return
        val uid = AccountDataScope.currentUid()
        val json = CacheEntityMapper.encodeImageSizes(sizes) ?: return
        executor.execute {
            runCatching {
                CacheDatabase.getInstance().cacheDao().updateImageSizes(uid, tid, pid, json)
            }
        }
    }
}
