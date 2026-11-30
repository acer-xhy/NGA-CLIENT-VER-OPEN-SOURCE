package gov.anzong.androidnga.db.cache

import android.os.SystemClock
import gov.anzong.androidnga.BuildConfig
import gov.anzong.androidnga.base.util.ContextUtils
import java.io.File
import java.util.Locale

/**
 * 进出帖链路的耗时埋点，只在 `-PperfTrace=true` 构建里生效，正式包恒定关闭。
 *
 * 存在的理由：真机（vivo，`ro.build.type=user`）会把第三方应用的 logcat 整体吞掉，
 * `adb logcat --pid` 拿到 0 条，`Log.i` 这条路走不通。要量「读库 / 转换 / 上屏」各占多少，
 * 只能把时间戳写进应用外部私有目录再 `adb pull`。
 *
 * 落盘：`/sdcard/Android/data/<包名>/files/perf/pageload.log`，一行一个事件。
 * 取数：`adb pull /sdcard/Android/data/gov.anzong.androidnga/files/perf/pageload.log`。
 *
 * 每行固定格式，方便直接算差值：
 * `ts=123456789 thread=main ev=setData.begin tid=48010963 page=2 extra=...`
 * `ts` 是 [SystemClock.elapsedRealtimeNanos] 的纳秒值，同一台机器同一次开机内单调递增。
 */
object PerfTrace {

    private const val DIR_NAME = "perf"

    private const val FILE_NAME = "pageload.log"

    /** 单文件上限，超了就滚动一次，避免长期开着写爆存储 */
    private const val MAX_BYTES = 512 * 1024L

    @Volatile
    private var initialized = false

    fun enabled(): Boolean = BuildConfig.PERF_TRACE

    /**
     * 记一个事件点。
     *
     * @param event 事件名，用 `阶段.动作` 形式，例如 `cache.db.page`
     * @param tid 帖子 id，用来把同一次会话的事件串起来
     * @param page 页码
     * @param extra 附加信息，别放长文本
     */
    fun mark(event: String, tid: Int = 0, page: Int = 0, extra: String = "") {
        if (!enabled()) {
            return
        }
        val line = String.format(
            Locale.US,
            "ts=%d thread=%s ev=%s tid=%d page=%d extra=%s",
            SystemClock.elapsedRealtimeNanos(),
            Thread.currentThread().name,
            event,
            tid,
            page,
            extra
        )
        write(line)
    }

    /** 当前纳秒时间戳，调用方自己算区间时用 */
    fun now(): Long = SystemClock.elapsedRealtimeNanos()

    /** 从某个纳秒时间点到现在过了多少毫秒（浮点，日志里直接看） */
    fun msSince(fromNanos: Long): Double =
        (SystemClock.elapsedRealtimeNanos() - fromNanos) / 1_000_000.0

    /** 记一个「从 sinceNanos 到现在」的区间事件，extra 写成 `12.34ms` */
    fun markSince(event: String, sinceNanos: Long, tid: Int = 0, page: Int = 0, extra: String = "") {
        if (!enabled()) {
            return
        }
        markMs(event, msSince(sinceNanos), tid, page, extra)
    }

    /**
     * 记一个已经算好的毫秒值。
     *
     * 必须在取时间点的那一刻就调 [msSince] 把值算出来再传进来：
     * 如果先记下纳秒、等业务跑完再统一回算，几个时间点会被压到最后紧挨着，
     * 分不出哪段花了多久。
     */
    fun markMs(event: String, ms: Double, tid: Int = 0, page: Int = 0, extra: String = "") {
        if (!enabled()) {
            return
        }
        val suffix = String.format(Locale.US, "%.2fms", ms)
        mark(event, tid, page, if (extra.isEmpty()) suffix else "$extra $suffix")
    }

    private fun write(line: String) {
        try {
            val dir = File(ContextUtils.getContext().getExternalFilesDir(null), DIR_NAME)
            if (!dir.exists() && !dir.mkdirs()) {
                return
            }
            val file = File(dir, FILE_NAME)
            if (file.length() > MAX_BYTES) {
                File(dir, "$FILE_NAME.1").delete()
                file.renameTo(File(dir, "$FILE_NAME.1"))
            }
            if (!initialized) {
                initialized = true
                file.appendText("# perf trace start\n", Charsets.UTF_8)
            }
            synchronized(PerfTrace) {
                file.appendText(line + "\n", Charsets.UTF_8)
            }
        } catch (ignore: Throwable) {
            // 埋点写不进去不能影响业务
        }
    }
}
