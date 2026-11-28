package gov.anzong.androidnga.base.kv

interface IDataStore {

    fun putData(key: String, value: String?)

    /** 同步写入并返回是否成功；用于“写成功才信任内存对象”的缓存更新。 */
    fun putDataSync(key: String, value: String?): Boolean

    fun putData(key: String, value: Int)

    fun putData(key: String, value: Boolean)

    fun putData(key: String, value: Float)

    fun putData(key: String, value: Long)

    fun getData(key: String, defValue: String?): String?

    fun getData(key: String, defValue: Boolean): Boolean

    fun getData(key: String, defValue: Float): Float

    fun getData(key: String, defValue: Long): Long

    fun getData(key: String, defValue: Int): Int
}