package ink.pengfei.lvguo.net;

import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浏览数据本地持久化缓存：首页推荐 / 榜单 / 分类首屏的 Core 原始响应。
 *
 * <p>目的：App 每次冷启动不再空等 1~2 秒网络往返——先读磁盘缓存秒出旧数据，
 * 同时后台静默拉取新数据写回缓存，下次进入即为最新（跨会话的 stale-while-revalidate，
 * 页面无跳变感）。{@link #fresh(String)} 判定陈旧阈值；陈旧数据仍可用于秒出。</p>
 *
 * <p>只缓存首页（offset=0）一屏，体积控制在几百 KB；TTL 默认 10 分钟。
 * 线程安全：内存 Map + 磁盘 AtomicFile，写入串行化。</p>
 */
public final class BrowseCache {
    private BrowseCache() {}

    private static final String FILE = "browse_cache.json";
    public static final long TTL_MS = 10 * 60 * 1000L;

    private static final ConcurrentHashMap<String, Entry> MEM = new ConcurrentHashMap<>();
    private static volatile JSONObject disk = null;
    private static final Object LOCK = new Object();

    private static final class Entry {
        final long at;
        final JSONObject data;
        Entry(long at, JSONObject data) { this.at = at; this.data = data; }
    }

    private static File file() {
        return new File(ink.pengfei.lvguo.App.ctx().getFilesDir(), FILE);
    }

    /** 读取磁盘缓存（懒加载一次到内存）。 */
    private static synchronized JSONObject disk() {
        if (disk != null) return disk;
        JSONObject obj = new JSONObject();
        try {
            File f = file();
            if (f.isFile()) {
                byte[] raw = readAll(f);
                if (raw != null && raw.length > 0) obj = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
        disk = obj;
        return disk;
    }

    /** 读取缓存的原始响应；不存在返回 null。 */
    public static JSONObject get(String key) {
        if (key == null || key.isEmpty()) return null;
        Entry mem = MEM.get(key);
        if (mem != null) return mem.data;
        try {
            JSONObject node = disk().optJSONObject(key);
            if (node == null) return null;
            JSONObject data = node.optJSONObject("d");
            if (data == null) return null;
            long at = node.optLong("t", 0L);
            MEM.put(key, new Entry(at, data));
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    /** 缓存是否新鲜（未过 TTL）。陈旧数据仍可用 get() 取到用于秒出。 */
    public static boolean fresh(String key) {
        if (key == null || key.isEmpty()) return false;
        Entry mem = MEM.get(key);
        long at;
        if (mem != null) at = mem.at;
        else {
            try {
                JSONObject node = disk().optJSONObject(key);
                if (node == null) return false;
                at = node.optLong("t", 0L);
            } catch (Exception e) { return false; }
        }
        return at > 0 && System.currentTimeMillis() - at < TTL_MS;
    }

    /** 写入缓存（内存立即更新，磁盘后台异步落盘）。 */
    public static void put(String key, JSONObject data) {
        if (key == null || key.isEmpty() || data == null) return;
        long at = System.currentTimeMillis();
        MEM.put(key, new Entry(at, data));
        synchronized (LOCK) {
            try {
                JSONObject root = disk();
                root.put(key, new JSONObject().put("t", at).put("d", data));
            } catch (Exception ignored) { return; }
        }
        ink.pengfei.lvguo.App.io().execute(BrowseCache::flush);
    }

    /** 同步落盘（写入串行，磁盘与内存一致）。 */
    private static void flush() {
        synchronized (LOCK) {
            AtomicFile af = new AtomicFile(file());
            FileOutputStream out = null;
            try {
                out = af.startWrite();
                JSONObject root = disk();
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                af.finishWrite(out);
                out = null;
            } catch (Exception e) {
                if (out != null) af.failWrite(out);
            }
        }
    }

    private static byte[] readAll(File f) throws Exception {
        InputStream in = new AtomicFile(f).openRead();
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    /** 仅调试/设置里手动清理时使用。 */
    public static void clear() {
        synchronized (LOCK) {
            MEM.clear();
            disk = new JSONObject();
            File f = file();
            if (f.isFile()) f.delete();
        }
    }
}
