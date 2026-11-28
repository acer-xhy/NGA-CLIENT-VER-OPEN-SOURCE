package com.justwent.androidnga.bu

import android.app.AlertDialog
import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.justwen.androidnga.base.service.api.IUserManagerService
import gov.anzong.androidnga.base.util.PreferenceUtils
import gov.anzong.androidnga.base.util.ToastUtils
import gov.anzong.androidnga.base.utils.ThreadProvider
import gov.anzong.androidnga.common.PreferenceKey
import gov.anzong.androidnga.db.AppDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sp.phone.common.User

import java.util.concurrent.CountDownLatch

object UserManager : IUserManagerService {

    private val activeIndexLiveData: MutableLiveData<Int> = MutableLiveData(0)

    private var userListLiveData: MutableLiveData<List<User>> = MutableLiveData(mutableListOf())

    @Volatile
    private var activeUser: User? = null

    private val _accountState = MutableStateFlow(0)

    /**
     * 账号从库里读完时释放。启动流程里依赖登录态的动作（签到、消息轮询）必须在它之后执行，
     * 否则会拿到空 cookie，被服务端当成未登录。
     */
    private val readyLatch = CountDownLatch(1)

    /**
     * 读库任务还没轮到执行，用户就已经在内存里登录 / 删号 / 换了头像。
     * 写库和读库在同一条单线程队列上，正常情况下读库先跑完；这个标志只兜住
     * 「读库已入队但还没执行」的窗口，避免读回来的旧列表把刚加的账号冲掉。
     */
    @Volatile
    private var mutatedAfterInit = false

    override val activeAccountIndexState: StateFlow<Int>
        get() = _accountState.asStateFlow()

    init {
        // 第一步同步还原：读的是 SharedPreferences，Application.onCreate 前面已经触达过
        // 这个 SP 对象，此处只是内存里的哈希查找，没有磁盘 IO，不会 ANR。
        // 这样 getActiveUser() / getCookie() 一上来就有值，启动顺序与改造前完全一致。
        restoreFromSnapshot()
        // 第二步后台校正：读库不能留在主线程（已关 allowMainThreadQueries）。
        // 复用与写库同一条单线程队列，读写天然串行，不需要额外的锁或第二套调度。
        ThreadProvider.runOnSingleThread { loadUsersFromDatabase() }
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
            val indexPref = PreferenceUtils.getData(PreferenceKey.USER_ACTIVE_INDEX, 0)
            val dbUsers = AppDatabase.getInstance().userDao().loadUser()
            synchronized(this) {
                if (mutatedAfterInit) {
                    // 读库还没跑，用户就已经登录 / 删号 / 换头像：内存是权威。
                    // 串行队列保证这些写排在读之后，这里把内存整体回写一遍即可，
                    // 否则读到的旧列表会把新账号冲掉。
                    val memory = userListLiveData.value ?: emptyList<User>()
                    if (memory.isNotEmpty()) {
                        AppDatabase.getInstance().userDao()
                            .updateUsers(*memory.toTypedArray<User>())
                    }
                    return
                }
                if (dbUsers.isEmpty()) {
                    // 库是空的（首次运行 / 用户清了应用数据），而快照里有账号：
                    // 把快照回灌进库，让持久层与内存重新对齐。
                    val memory = userListLiveData.value ?: emptyList<User>()
                    if (memory.isNotEmpty()) {
                        AppDatabase.getInstance().userDao()
                            .updateUsers(*memory.toTypedArray<User>())
                    }
                    return
                }
                // 库里有账号：库是持久层的真相，用它覆盖快照还原出来的内存状态，
                // 同时把快照按库里的内容重写一份，两边保持一致。
                var index = indexPref
                if (index >= dbUsers.size || index < 0) {
                    index = 0
                }
                userListLiveData.postValue(dbUsers)
                activeIndexLiveData.postValue(index)
                activeUser = dbUsers[index]
                _accountState.value = index
                PreferenceUtils.putData(PreferenceKey.KEY_USER_SNAPSHOT, dbUsers)
            }
        } catch (e: Throwable) {
            // 读库失败不应该让启动流程或网络请求卡在等待上，快照已经在内存里顶上
            e.printStackTrace()
        } finally {
            readyLatch.countDown()
        }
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
            var index = PreferenceUtils.getData(PreferenceKey.USER_ACTIVE_INDEX, 0)
            if (index < 0 || index >= users.size) {
                index = 0
            }
            userListLiveData.value = users
            activeIndexLiveData.value = index
            activeUser = users[index]
            _accountState.value = index
        } catch (e: Throwable) {
            // 快照坏了就当没有，后面读库会补上；异常不能冒到 Application.onCreate
            e.printStackTrace()
        }
    }

    /**
     * 账号列表有任何变化后，立刻把整份列表写回 SP。
     * apply() 是异步落盘，内容只是几个小对象，主线程调用没有压力。
     */
    private fun writeSnapshot() {
        try {
            val users = userListLiveData.value ?: return
            PreferenceUtils.putData(PreferenceKey.KEY_USER_SNAPSHOT, users)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    private fun saveUsers() {
        ThreadProvider.runOnSingleThread {
            synchronized(this) {
                AppDatabase.getInstance().userDao()
                    .updateUsers(*userListLiveData.value!!.toTypedArray<User>())
            }
        }
    }

    fun hasValidUser(): Boolean {
        return activeUser != null && userListLiveData.value?.isNotEmpty() == true
    }

    public fun getActiveIndex(): Int {
        return activeIndexLiveData.value!!
    }

    public fun getActiveIndexLiveData(): MutableLiveData<Int> {
        return activeIndexLiveData
    }

    fun getActiveUser(): User? {
        return activeUser
    }

    public fun setActiveIndex(index: Int) {
        val changed = activeIndexLiveData.value != index
        activeIndexLiveData.value = index
        activeUser = userListLiveData.value!![index]
        _accountState.value = index
        PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, index)
        writeSnapshot()
        if (changed) {
            // 账号切换后，内置浏览器里还是上一个账号的 cookie，同步成当前账号
            NgaWebCookie.clear()
            NgaWebCookie.sync()
        }
    }

    fun toggleUser(isNext: Boolean): Int {
        val activeUserIndex = getNextActiveIndex(isNext)
        setActiveIndex(activeUserIndex)
        return activeUserIndex
    }

    public fun getNextActiveIndex(isNext: Boolean): Int {
        val size = userListLiveData.value!!.size
        if (size == 0) {
            return -1
        }
        val activeIndex = activeIndexLiveData.value!!

        val index = if (isNext) activeIndex + 1 else activeIndex + size - 1
        return index % size
    }

    fun addUser(user: User) {
        val userList = userListLiveData.value!!.toMutableList()
        var index: Int? = null
        for (i in userList.indices) {
            if (userList[i].userId == user.userId) {
                index = i
                break
            }
        }
        if (index == null) {
            // 新账号排在末尾；顺序显式落库，不再依赖内存列表的偶然次序
            user.mSortOrder = userList.size
            userList.add(user)
        } else {
            userList[index] = user
        }
        activeUser = userList[activeIndexLiveData.value!!]
        userListLiveData.value = userList
        mutatedAfterInit = true
        saveUsers()
        writeSnapshot()
    }

    override fun showUserSwitchDialog(
        context: Context,
        callback: (() -> Unit)?
    ) {
        val users = getUserList()
        if (users.isEmpty()) {
            return
        }
        val index = getActiveIndex()
        val items = Array<CharSequence>(users.size) { i -> users[i].nickName }

        val dialogBuilder = AlertDialog.Builder(context)
        dialogBuilder.setSingleChoiceItems(
            items, index
        ) { dialog, which ->
            run {
                setActiveIndex(which)
                ToastUtils.info(
                    "切换账户成功,当前账户名:" + items[index]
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
        val userList = userListLiveData.value!!.toMutableList()
        val user = userList.removeAt(index)
        val removedActiveUser = activeUser?.userId == user.userId
        var activeIndex = activeIndexLiveData.value!!
        if (activeIndex >= index) {
            activeIndex -= 1
        }

        if (activeIndex >= userList.size || activeIndex < 0) {
            activeIndex = 0
        }

        // 先更新列表，setActiveIndex 才能取到正确的账号（否则删除最后一个账号时会越界）
        userListLiveData.value = userList

        if (userList.isEmpty()) {
            activeUser = null
            activeIndex = 0
            activeIndexLiveData.value = 0
            _accountState.value = 0
            PreferenceUtils.putData(PreferenceKey.USER_ACTIVE_INDEX, activeIndex)
            // 所有账号都没了，内置浏览器里不能留着已注销账号的 cookie
            NgaWebCookie.clear()
        } else {
            setActiveIndex(activeIndex)
        }
        if (removedActiveUser && userList.isNotEmpty()) {
            // 被删的正是当前账号：setActiveIndex 内部已按新账号重写 cookie，
            // 这里只需确保旧账号在其它域名下的残留也被清掉
            NgaWebCookie.clear()
            NgaWebCookie.sync()
        }
        // 删掉一条后重排 sort_order，保证库里顺序与内存列表一致
        userList.forEachIndexed { i, item -> item.mSortOrder = i }
        val remaining = userList.toTypedArray<User>()
        ThreadProvider.runOnSingleThread {
            AppDatabase.getInstance().userDao().removeUsers(user)
            AppDatabase.getInstance().userDao().updateUsers(*remaining)
        }
        mutatedAfterInit = true
        writeSnapshot()
    }

    fun getUserListLiveData(): MutableLiveData<List<User>> {
        return userListLiveData
    }

    fun getUserList(): List<User> {
        return userListLiveData.value!!
    }

    fun getCookie(user: User? = activeUser): String {
        user?.let {
            if (it.cid.isNotEmpty() && it.userId.isNotEmpty()) {
                return "ngaPassportUid=" + it.userId + "; ngaPassportCid=" + it.cid
            }
        }
        return ""
    }

    fun getNextCookie(): String {
        val next = getNextActiveIndex(true)
        return getCookie(userListLiveData.value!![next])
    }

    override fun setAvatarUrl(uid: String, url: String) {
        userListLiveData.value?.forEach {
            if (it.userId == uid) {
                if (it.avatarUrl != url) {
                    it.avatarUrl = url
                    mutatedAfterInit = true
                    writeSnapshot()
                    ThreadProvider.runOnSingleThread {
                        AppDatabase.getInstance().userDao().updateUsers(it)
                    }
                }
                return
            }
        }
    }
}
