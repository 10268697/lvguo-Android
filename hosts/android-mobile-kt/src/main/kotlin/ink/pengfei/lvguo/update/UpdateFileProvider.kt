package ink.pengfei.lvguo.update

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 只把「更新下载目录」里的 .apk 以只读方式交给系统安装器。
 * 不依赖 androidx，路径只认下载目录下的单层文件名，防目录穿越。
 */
class UpdateFileProvider : ContentProvider() {
    companion object {
        const val AUTHORITY_SUFFIX = ".updates"

        @JvmStatic
        fun uriFor(c: Context, f: File): Uri = Uri.Builder()
            .scheme("content").authority(c.packageName + AUTHORITY_SUFFIX).appendPath(f.name).build()

        /** 只认下载目录下的单层 .apk 文件名；其它（含目录穿越）一律返回 null。 */
        @JvmStatic
        fun safeFile(dir: File, name: String?): File? {
            if (name.isNullOrEmpty() || name.contains("/") || name.contains("\\") || name.contains("..") || !name.endsWith(".apk")) return null
            val f = File(dir, name)
            return if (f.isFile) f else null
        }
    }

    @Throws(FileNotFoundException::class)
    private fun resolve(uri: Uri): File {
        val f = safeFile(UpdateDownloader.dir(context!!), uri.lastPathSegment)
        if (f == null) throw FileNotFoundException()
        return f
    }

    override fun onCreate(): Boolean = true

    @Throws(FileNotFoundException::class)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if ("r" != mode) throw FileNotFoundException()
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<String>?, sel: String?, args: Array<String>?, sort: String?): Cursor? {
        try {
            val f = resolve(uri)
            val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            c.addRow(arrayOf<Any?>(f.name, f.length()))
            return c
        } catch (e: FileNotFoundException) { return null }
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun insert(uri: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = throw UnsupportedOperationException()
}
