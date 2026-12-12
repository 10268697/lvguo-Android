package ink.pengfei.lvguo.model

/** 单集 */
class Episode {
    @JvmField var index: Int = 0
    @JvmField var title: String? = null
    @JvmField var vid: String? = null
    @JvmField var durationSec: Int = 0
    @JvmField var cover: String? = null
    /** -1 表示详情接口未返回该字段。 */
    @JvmField var videoPlatform: Int = -1
    @JvmField var videoSeriesIdType: Int = -1
    @JvmField var contentType: Int = -1
}
