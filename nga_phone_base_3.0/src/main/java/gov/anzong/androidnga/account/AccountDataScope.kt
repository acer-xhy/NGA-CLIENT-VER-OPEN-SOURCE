package gov.anzong.androidnga.account

import com.justwent.androidnga.bu.UserManager
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.common.PreferenceKey
import sp.phone.common.User

/**
 * 账号数据作用域。
 *
 * 所有「跟人走」的本地数据（缓存库、浏览历史、版面收藏、搜索历史）都通过这里拿当前 uid，
 * 保证切号后读写的都是当前账号自己的那一份。
 *
 * 老版本的数据没有 uid，升级时统一归到「升级那一刻的活动账号」：
 * [legacyUid] 在进程启动早期冻结一次，之后无论怎么切号都不会变，
 * 这样旧缓存/旧历史不会因为先切到小号就被小号继承。
 */
object AccountDataScope {

    const val GUEST = "guest"

    private const val SCOPE_PREFIX = "u_"

    /** 旧版本全局数据归属账号，第一次升级时落盘，之后不再随当前账号变化 */
    private const val LEGACY_OWNER_KEY = "account_legacy_data_owner"

    private val invalidChar = Regex("[^A-Za-z0-9_-]")

    @Volatile
    private var legacyUidCache: String? = null

    /**
     * 在 Application 启动、账号列表还原之后调用一次，冻结旧数据归属。
     * 不调用也能工作，但第一次调用必须发生在用户切号之前。
     */
    fun init() {
        legacyUid()
    }

    /** 数据库里存的原始 uid，不做任何变形 */
    fun currentUid(): String {
        val active = runCatching { UserManager.getActiveUser()?.userId }.getOrNull()
        val uid = if (active.isNullOrBlank()) snapshotUid() else active
        return sanitize(uid ?: GUEST)
    }

    /** 文件/SharedPreferences 键名用的安全片段，例如 u_61422772 */
    fun currentScopeKey(): String = scopeKey(currentUid())

    fun scopeKey(uid: String): String = SCOPE_PREFIX + sanitize(uid)

    /** 老版本全局数据归属的账号，进程内固定，并且落盘只认一次 */
    fun legacyUid(): String {
        legacyUidCache?.let { return it }
        synchronized(this) {
            legacyUidCache?.let { return it }
            val stored = PreferenceUtils.getData(LEGACY_OWNER_KEY, "")
            val value = if (!stored.isNullOrEmpty()) {
                sanitize(stored)
            } else {
                // 第一次升级：取启动时还原出来的活动账号，然后永久记住
                val computed = sanitize(snapshotUid() ?: GUEST)
                PreferenceUtils.putData(LEGACY_OWNER_KEY, computed)
                computed
            }
            legacyUidCache = value
            return value
        }
    }

    fun isLegacyAccount(): Boolean = currentUid() == legacyUid()

    /** 给 SharedPreferences 键加账号后缀 */
    fun scopedKey(baseKey: String): String = scopedKeyFor(baseKey, currentUid())

    /** 给 SharedPreferences 键加指定账号后缀，用于异步写入时锁定归属 */
    fun scopedKeyFor(baseKey: String, uid: String): String = baseKey + "_" + scopeKey(uid)

    /** 把老版本的全局键迁移到当前账号键；只对旧数据归属账号执行一次 */
    fun migrateLegacyStringKey(baseKey: String, scopedKey: String) {
        if (!isLegacyAccount()) {
            return
        }
        if (!PreferenceUtils.getData(scopedKey, "").isNullOrEmpty()) {
            return
        }
        val legacy = PreferenceUtils.getData(baseKey, "")
        if (!legacy.isNullOrEmpty()) {
            PreferenceUtils.putData(scopedKey, legacy)
            // 迁完就删掉全局键，避免以后又被别的账号读走
            PreferenceUtils.getDefaultPreferences().edit().remove(baseKey).apply()
        }
    }

    private fun snapshotUid(): String? {
        return try {
            val users = PreferenceUtils.getData(PreferenceKey.KEY_USER_SNAPSHOT, User::class.java)
            if (users.isEmpty()) {
                return null
            }
            var index = PreferenceUtils.getData(PreferenceKey.USER_ACTIVE_INDEX, -1)
            if (index !in users.indices) {
                index = users.indexOfFirst { it.mIsActive }
                if (index < 0) {
                    index = 0
                }
            }
            users[index].userId
        } catch (e: Throwable) {
            null
        }
    }

    private fun sanitize(uid: String?): String {
        if (uid.isNullOrBlank()) {
            return GUEST
        }
        return uid.replace(invalidChar, "_")
    }
}
