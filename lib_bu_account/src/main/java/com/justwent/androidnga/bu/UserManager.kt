package com.justwent.androidnga.bu

import android.app.AlertDialog
import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.justwen.androidnga.base.service.api.IUserManagerService
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.base.util.ThreadUtils
import gov.anzong.androidnga.base.util.ToastUtils
import gov.anzong.androidnga.common.PreferenceKey
import gov.anzong.androidnga.db.AppDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sp.phone.common.User

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

object UserManager : IUserManagerService {

    private val activeIndexLiveData: MutableLiveData<Int> = MutableLiveData(0)

    private var userListLiveData: MutableLiveData<List<User>> = MutableLiveData(emptyList())

    /**
     * 头像地址的变更计数。
     *
     * [User.equals] 只比 uid，改完头像后整份列表跟旧值仍然「相等」，LiveData → Compose 的
     * structuralEqualityPolicy 会判成没变化而跳过重组，于是侧边栏还挂着默认头像，
     * 要等下次进程重启才更新。这里单独发一个只增计数，专门用来叫醒头像那一块。
     */
    private var avatarVersionLiveData: MutableLiveData<Int> = MutableLiveData(0)

    /**
     * 账号状态的唯一串行执行器。
     *
     * 读库、切换、新增、删除、改头像全部在这条线程上按入队顺序执行；主线程只负责
     * 接收结果并刷新 UI。这样“读库结果落地”和“用户切换账号”之间存在确定的先后关系：
     * 读库任务先入队就先执行，切换任务后入队就后执行，不会出现旧索引覆盖新账号。
     * 读库仍然不在主线程，主线程也不会被 Room 查询阻塞。
     */
    private val accountExecutor = Executors.newSingleThreadExecutor()

    /**
     * 账号内存状态。只有 [accountExecutor] 线程会修改；标注 Volatile 是为了让网络线程
     * 读取 [activeUser] / [activeUid] 时能看到最新写入。
     */
    @Volatile
    private var userList: List<User> = emptyList()

    @Volatile
    private var activeIndex: Int = 0

    @Volatile
    private var activeUser: User? = null

    /**
     * 当前活动账号的 uid。活动账号以 uid 为唯一标识，索引只是它在列表里的位置；
     * 这样读库、排序、删除都不会因为下标变化把“当前是谁”指错。
     */
    @Volatile
    private var activeUid: String? = null

    private val _accountState = MutableStateFlow(0)

    /**
     * 账号从库里读完时释放。启动流程里依赖登录态的动作（签到、消息轮询）必须在它之后执行，
     * 否则会拿到空 cookie，被服务端当成未登录。
     */
    private val readyLatch = CountDownLatch(1)

    override val activeAccountIndexState: StateFlow<Int>
        get() = _accountState.asStateFlow()

    init {
        // 第一步同步还原：读的是 SharedPreferences，Application.onCreate 前面已经触达过
        // 这个 SP 对象，此处只是内存里的哈希查找，没有磁盘 IO，不会 ANR。
        // 这样 getActiveUser() / getCookie() 一上来就有值，启动顺序与改造前完全一致。
        restoreFromSnapshot()
        // 第二步后台校正：读库任务先入队，后续任何切换/增删命令都排在它后面执行。
        // 因此读库期间即使 UI 已经发出切换请求，也不会和读库的落地过程交叉。
        accountExecutor.execute { loadUsersFromDatabase() }
    }

    /**
     * 等账号数据从库里读完。
     *
     * 只允许在 OkHttp 拦截器这类网络线程上调用，不能放进 getCookie() 本体——
     * 主线程也有 getCookie() 的调用者，那边必须立刻返回。启动阶段内存里已有 SP 快照，
     * 等读库只是为了拿持久层的最新结果，因此不设超时：超时等于默许请求带着过期 cookie 发出去。
     */
    fun awaitReady() {
        try {
            readyLatch.await()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun loadUsersFromDatabase() {
        try {
            val dbUsers = AppDatabase.getInstance().userDao().loadUser()
            val memory = userList
            if (dbUsers.isEmpty()) {
                // 库是空的（首次运行 / 用户清了应用数据），而快照里有账号：
                // 把快照回灌进库，让持久层与内存重新对齐。
                if (memory.isNotEmpty()) {
                    var index = resolveActiveIndex(memory)
                    markActiveFlags(memory, index)
                    userList = memory.toList()
                    activeIndex = index
                    activeUser = userList[index]
                    activeUid = activeUser?.userId
                    PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, index)
                    PreferenceUtils.putData(PreferenceKey.KEY_USER_SNAPSHOT, userList)
                    persistUsers(userList)
                    publishState(index)
                } else {
                    clearActiveState()
                }
            } else {
                // 当前账号以 uid 为准；库里的 is_active 是跨进程/重启后的第二来源，
                // SP 索引只是最后兜底。
                var index = dbUsers.indexOfFirst { it.userId == activeUid }
                if (index < 0) {
                    index = dbUsers.indexOfFirst { it.mIsActive }
                }
                if (index < 0) {
                    index = resolveActiveIndex(dbUsers)
                }
                if (index !in dbUsers.indices) {
                    index = 0
                }

                val flagsChanged = markActiveFlags(dbUsers, index)
                userList = dbUsers.toList()
                activeIndex = index
                activeUser = userList[index]
                activeUid = activeUser?.userId
                PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, index)
                PreferenceUtils.putData(PreferenceKey.KEY_USER_SNAPSHOT, userList)
                publishState(index)
                if (flagsChanged) {
                    persistUsers(userList)
                }
            }
        } catch (e: Throwable) {
            // 读库失败不应该让启动流程或网络请求卡在等待上，快照已经在内存里顶上
            e.printStackTrace()
        } finally {
            readyLatch.countDown()
        }
    }

    /**
     * 按 activeUid 找当前账号；找不到再看 SP 里的索引，最后退回第一个。
     * 只在 [accountExecutor] 线程或初始化主线程调用。
     */
    private fun resolveActiveIndex(users: List<User>): Int {
        if (users.isEmpty()) {
            return 0
        }
        val uidIndex = users.indexOfFirst { it.userId == activeUid }
        if (uidIndex >= 0) {
            return uidIndex
        }
        val indexPref = PreferenceUtils.getData(PreferenceKey.USER_ACTIVE_INDEX, -1)
        return if (indexPref in users.indices) indexPref else 0
    }

    /**
     * 把列表里的活动标记统一成 index 对应的账号；返回值表示是否有字段变化。
     * 只在 [accountExecutor] 线程或初始化主线程调用。
     */
    private fun markActiveFlags(users: List<User>, index: Int): Boolean {
        var changed = false
        users.forEachIndexed { i, user ->
            val active = i == index
            if (user.mIsActive != active) {
                user.mIsActive = active
                changed = true
            }
        }
        return changed
    }

    private fun clearActiveState() {
        userList = emptyList()
        activeIndex = 0
        activeUser = null
        activeUid = null
        PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, 0)
        publishState(0)
    }

    /**
     * 把上次退出时的账号列表（SP 快照）同步还原进内存。
     * 只在 object 初始化时调一次，之后由后台读库校正。
     */
    private fun restoreFromSnapshot() {
        try {
            val users = PreferenceUtils.getData(PreferenceKey.KEY_USER_SNAPSHOT, User::class.java)
            if (users.isEmpty()) {
                return
            }
            var index = PreferenceUtils.getData(PreferenceKey.USER_ACTIVE_INDEX, -1)
            if (index !in users.indices) {
                index = users.indexOfFirst { it.mIsActive }
                if (index < 0) {
                    index = 0
                }
            }
            markActiveFlags(users, index)
            userList = users.toList()
            activeIndex = index
            activeUser = userList[index]
            activeUid = activeUser?.userId
            userListLiveData.value = userList
            activeIndexLiveData.value = index
            _accountState.value = index
        } catch (e: Throwable) {
            // 快照坏了就当没有，后面读库会补上；异常不能冒到 Application.onCreate
            e.printStackTrace()
        }
    }

    /**
     * 把账号状态发布到主线程。只传不可变快照，避免主线程拿到正在被后台修改的列表。
     * 调用方必须是 [accountExecutor] 线程。
     */
    private fun publishState(index: Int) {
        val snapshot = userList.toList()
        val indexSnapshot = index
        ThreadUtils.runOnMainThread {
            userListLiveData.value = snapshot
            activeIndexLiveData.value = indexSnapshot
            _accountState.value = indexSnapshot
        }
    }

    /**
     * 账号列表有任何变化后，立刻把整份列表写回 SP。
     * 只在 [accountExecutor] 线程或初始化主线程调用。
     */
    private fun writeSnapshot(users: List<User>) {
        try {
            PreferenceUtils.putData(PreferenceKey.KEY_USER_SNAPSHOT, users.toList())
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    /**
     * 整表写库。调用方必须已经在 [accountExecutor] 线程上，不能再切线程，
     * 否则同一轮账号变更的数据库写入顺序就无法保证。
     */
    private fun persistUsers(users: List<User>) {
        if (users.isEmpty()) {
            return
        }
        try {
            AppDatabase.getInstance().userDao()
                .updateUsers(*users.toTypedArray<User>())
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    fun hasValidUser(): Boolean {
        return activeUser != null && userList.isNotEmpty()
    }

    public fun getActiveIndex(): Int {
        return activeIndex
    }

    public fun getActiveIndexLiveData(): MutableLiveData<Int> {
        return activeIndexLiveData
    }

    /**
     * 头像变更计数，见 [avatarVersionLiveData]。读侧只需要 observe 它建立依赖，
     * 真正的头像地址仍从 [getUserListLiveData] 或 [getActiveUser] 取。
     */
    public fun getAvatarVersionLiveData(): MutableLiveData<Int> {
        return avatarVersionLiveData
    }

    fun getActiveUser(): User? {
        return activeUser
    }

    public fun setActiveIndex(index: Int) {
        setActiveIndex(index, false)
    }

    /**
     * 切换当前账号。
     *
     * 这里只负责把命令按调用顺序放进串行队列；真正修改内存、写 SP/DB、刷新 UI
     * 都在 [accountExecutor] 线程上完成。这样即使读库还没结束，切换也一定排在读库之后，
     * 不会被读库结果覆盖。
     */
    fun setActiveIndex(index: Int, forceCookieSync: Boolean) {
        accountExecutor.execute {
            setActiveIndexInternal(index, forceCookieSync)
        }
    }

    /**
     * 切换账号的实际落地。调用方必须已经在 [accountExecutor] 线程上。
     */
    private fun setActiveIndexInternal(index: Int, forceCookieSync: Boolean) {
        if (index !in userList.indices) {
            return
        }
        val changed = activeIndex != index
        markActiveFlags(userList, index)
        activeIndex = index
        activeUser = userList[index]
        activeUid = activeUser?.userId
        PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, index)
        writeSnapshot(userList)
        publishState(index)
        persistUsers(userList)
        if (changed || forceCookieSync) {
            // 账号切换后，内置浏览器里还是上一个账号的 cookie，同步成当前账号。
            // CookieManager 放在主线程执行，账号状态已经先发布，网络层也能立即读到新 activeUser。
            ThreadUtils.runOnMainThread {
                NgaWebCookie.clear()
                NgaWebCookie.sync()
            }
        }
    }

    /**
     * 顺序切到下一个/上一个账号。下一次索引必须在串行线程上、相对队列里最新的 activeIndex
     * 计算；否则连续点两次箭头会拿到同一个旧索引，看起来只切换了一次。
     */
    fun toggleUser(isNext: Boolean) {
        accountExecutor.execute {
            val nextIndex = getNextActiveIndex(isNext)
            if (nextIndex >= 0) {
                setActiveIndexInternal(nextIndex, false)
            }
        }
    }

    public fun getNextActiveIndex(isNext: Boolean): Int {
        val size = userList.size
        if (size == 0) {
            return -1
        }
        val current = activeIndex.coerceIn(0, size - 1)
        val index = if (isNext) current + 1 else current + size - 1
        return index % size
    }

    fun addUser(user: User) {
        accountExecutor.execute {
            addUserInternal(user)
        }
    }

    /**
     * 新增/更新账号并自动激活。调用方必须已经在 [accountExecutor] 线程上。
     */
    private fun addUserInternal(user: User) {
        val currentList = userList.toMutableList()
        val existingIndex = currentList.indexOfFirst { it.userId == user.userId }
        val targetIndex: Int
        if (existingIndex >= 0) {
            // 同一个 uid 重复登录只更新，不插重复行；保留旧头像和排序，避免被重置。
            val old = currentList[existingIndex]
            user.mAvatarUrl = old.mAvatarUrl
            user.mSortOrder = old.mSortOrder
            currentList[existingIndex] = user
            targetIndex = existingIndex
        } else {
            // 新账号排在末尾；用最大排序 + 1，避免和迁移后的非连续 sort_order 撞值
            user.mSortOrder = (currentList.maxOfOrNull { it.mSortOrder } ?: -1) + 1
            currentList.add(user)
            targetIndex = currentList.lastIndex
        }
        userList = currentList.toList()
        // 登录成功即激活新账号：否则 WebView cookie 已是新号，App 请求还带旧号。
        setActiveIndexInternal(targetIndex, true)
    }

    override fun showUserSwitchDialog(
        context: Context,
        callback: (() -> Unit)?
    ) {
        val users = getUserList()
        if (users.isEmpty()) {
            return
        }
        val index = getActiveIndex().coerceIn(0, users.lastIndex)
        val items = Array<CharSequence>(users.size) { i -> users[i].nickName }

        val dialogBuilder = AlertDialog.Builder(context)
        dialogBuilder.setSingleChoiceItems(
            items, index
        ) { dialog, which ->
            run {
                setActiveIndex(which)
                ToastUtils.info(
                    "切换账户成功,当前账户名:" + items[which]
                )
                dialog.dismiss()
                callback?.invoke()
            }
        }.setTitle("切换账号")
        dialogBuilder.show()
    }

    override fun addUser(uid: String, cid: String, name: String) {
        val user = User()
        user.setCid(cid)
        user.setUserId(uid)
        user.setNickName(name)
        addUser(user)
    }

    override fun isActiveAccount(uid: String, name: String): Boolean {
        val active = getActiveUser() ?: return false
        if (uid.isNotEmpty()) {
            return active.userId == uid
        }
        if (name.isNotEmpty()) {
            return active.nickName == name
        }
        return false
    }

    fun removeUser(index: Int) {
        accountExecutor.execute {
            removeUserInternal(index)
        }
    }

    /**
     * 删除账号。调用方必须已经在 [accountExecutor] 线程上。
     */
    private fun removeUserInternal(index: Int) {
        if (index !in userList.indices) {
            return
        }
        val currentList = userList.toMutableList()
        val removed = currentList.removeAt(index)
        val removedActiveUser = activeUid == removed.userId
        var newActiveIndex = activeIndex
        if (newActiveIndex >= index) {
            newActiveIndex -= 1
        }
        if (newActiveIndex >= currentList.size || newActiveIndex < 0) {
            newActiveIndex = 0
        }

        // 删掉一条后重排 sort_order，保证库里顺序与内存列表一致
        currentList.forEachIndexed { i, item -> item.mSortOrder = i }
        userList = currentList.toList()

        try {
            AppDatabase.getInstance().userDao().removeUsers(removed)
            if (userList.isNotEmpty()) {
                AppDatabase.getInstance().userDao()
                    .updateUsers(*userList.toTypedArray<User>())
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        if (userList.isEmpty()) {
            activeIndex = 0
            activeUser = null
            activeUid = null
            PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, 0)
            writeSnapshot(userList)
            publishState(0)
            // 所有账号都没了，内置浏览器里不能留着已注销账号的 cookie
            ThreadUtils.runOnMainThread {
                NgaWebCookie.clear()
            }
        } else {
            // 先让列表状态就位，再按 activeUid 重新定位；被删的是当前账号时强制重写 WebView cookie。
            activeIndex = newActiveIndex
            setActiveIndexInternal(newActiveIndex, removedActiveUser)
        }
    }

    fun getUserListLiveData(): MutableLiveData<List<User>> {
        return userListLiveData
    }

    fun getUserList(): List<User> {
        return userList
    }

    fun getCookie(user: User? = activeUser): String {
        user?.let {
            if (!it.cid.isNullOrEmpty() && !it.userId.isNullOrEmpty()) {
                return "ngaPassportUid=" + it.userId + "; ngaPassportCid=" + it.cid
            }
        }
        return ""
    }

    fun getNextCookie(): String {
        val list = userList
        val next = getNextActiveIndex(true)
        if (next !in list.indices) {
            return ""
        }
        return getCookie(list[next])
    }

    override fun setAvatarUrl(uid: String, url: String) {
        accountExecutor.execute {
            val target = userList.firstOrNull { it.userId == uid } ?: return@execute
            if (target.avatarUrl == url) {
                return@execute
            }
            target.avatarUrl = url
            userList = userList.toList()
            writeSnapshot(userList)
            persistUsers(listOf(target))
            publishState(activeIndex)
            // 列表内容与旧值 equals 相等，光发 publishState 叫不醒头像控件，另发一次计数
            avatarVersionLiveData.postValue((avatarVersionLiveData.value ?: 0) + 1)
        }
    }
}
