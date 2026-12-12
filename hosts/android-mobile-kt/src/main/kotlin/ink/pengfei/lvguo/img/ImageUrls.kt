package ink.pengfei.lvguo.img

import java.net.URI

/** Public JPEG rendition for legacy TV decoders and mobile browsers. */
object ImageUrls {
    @JvmStatic
    fun preview(input: String?): String? {
        val url = compatible(input) ?: return null
        if (url.startsWith("https://p3-novel.byteimg.com/img/novel-pic/")) {
            return url.split("~")[0] + "~tplv-shrink:48:0.jpeg"
        }
        return null
    }

    @JvmStatic
    fun compatible(input: String?): String? {
        if (input == null) return null
        var value = input
        // 账号头像/背景等签名图常给 http://，Android 9+ 默认禁止明文请求 → 统一升级 https（CDN 都支持）
        if (value.startsWith("http://")) {
            try {
                val h = URI(value).host
                if (h != null && (h.endsWith(".fqnovelpic.com") || h.endsWith(".byteimg.com") ||
                            h.endsWith(".snssdk.com") || h.endsWith(".pstatp.com"))
                ) {
                    value = "https://" + value.substring(7)
                }
            } catch (ignored: Exception) {
            }
        }
        try {
            val uri = URI(value)
            val host = uri.host
            val path = uri.path
            if (host != null && (host.endsWith(".fqnovelpic.com") || host.endsWith(".byteimg.com")) && path != null) {
                // 封面在 /novel-pic/，头像在 /novel-static/；都统一成公开 JPEG 版式，
                // 避免 ~tplv-obj.image 这种默认（WebP/HEIC）在老解码器上出不来。
                for (seg in arrayOf("/novel-pic/", "/novel-static/")) {
                    if (path.contains(seg)) {
                        val id = path.substring(path.indexOf(seg) + seg.length).split("[~.]".toRegex())[0]
                        if (id.matches("[a-fA-F0-9]{32}".toRegex())) {
                            return "https://p3-novel.byteimg.com/img$seg$id~tplv-noop.jpeg"
                        }
                    }
                }
            }
        } catch (ignored: Exception) {
        }
        return value
    }
}
