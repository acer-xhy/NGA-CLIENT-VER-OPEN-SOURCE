package gov.anzong.androidnga.base.utils

import android.content.Context
import org.apache.commons.io.FileUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object Files {

    fun delete(file: File): Boolean {
        return FileUtils.deleteQuietly(file)
    }

    fun readAssetString(context: Context, path: String): String {
        try {
            context.assets.open(path).use {
                val length = it.available()
                val buffer = ByteArray(length)
                it.read(buffer)
                return String(buffer, Charsets.UTF_8)
            }
        } catch (e: IOException) {
            e.printStackTrace()
            return ""
        }
    }

    fun readFile(file: File): String {
        return FileUtils.readFileToString(file, Charsets.UTF_8)
    }

    fun writeFile(file: File, data: String) {
        FileUtils.write(file, data, Charsets.UTF_8)
    }

    /**
     * 原子写：先写同目录的 .tmp，flush + fsync 之后再 rename 覆盖目标。
     *
     * 项目里凡是「整体重写一个 JSON 配置」的场景都必须用它：直接 truncate + 写，
     * 进程被杀会留下半截 JSON，下次启动解析失败就把功能带崩了。
     * rename 在同一文件系统上由内核保证原子性，读者要么看到旧文件、要么看到新文件。
     */
    fun writeFileAtomic(file: File, data: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(data.toByteArray(Charsets.UTF_8))
                out.flush()
                // 让内容真正落到存储，而不是停在页缓存
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                // 极少数文件系统不支持 rename 覆盖，退化为「先删目标再改名」：
                // 这个窗口里目标不存在，但至少不会留下半截内容。
                if (!file.delete() || !tmp.renameTo(file)) {
                    throw IOException("rename ${tmp.name} -> ${file.name} failed")
                }
            }
        } finally {
            if (tmp.exists()) {
                tmp.delete()
            }
        }
    }

}