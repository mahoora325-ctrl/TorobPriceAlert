package ir.example.torobpricealert

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ProductInfo(val title: String?, val priceToman: Long?, val imageUrl: String?)

/**
 * یک فروشنده (فروشگاه) برای یک محصول در ترب.
 * (نام کلاس و فیلدها برای سازگاری با بقیه‌ی برنامه «variant/colorName» مانده‌اند،
 *  ولی در ترب «رنگ» معنایی ندارد و منظور از آن «فروشگاه» است.)
 */
data class ProductVariant(
    val variantId: String,
    val colorName: String?,
    val priceToman: Long?
)

/** اطلاعات کامل محصول به‌همراه فهرست فروشنده‌هایش. */
data class ProductDetails(
    val title: String?,
    val imageUrl: String?,
    val variants: List<ProductVariant>
)

/** یک نتیجه‌ی جستجو، قبل از افزوده شدن به فهرست پایش. */
data class SearchResultItem(
    val productId: String,
    val title: String?,
    val priceToman: Long?,
    val imageUrl: String?
)

/**
 * کلاینت API غیررسمی و مستندنشده‌ی ترب (api.torob.com).
 * productId همان prk (شناسه‌ی UUID) محصول در ترب است: torob.com/p/<prk>/...
 *
 * چون API رسمی نیست، ساختار پاسخ ممکن است بدون اطلاع تغییر کند؛ برای همین پارس کردن
 * defensive است و اگر API جواب نداد، به خواندن خود صفحه‌ی محصول (JSON-LD و __NEXT_DATA__)
 * برمی‌گردد. اگر کار نکرد، تگ TorobApi را در Logcat ببینید.
 */
object TorobApi {

    private const val TAG = "TorobApi"
    private const val API = "https://api.torob.com/v4/base-product"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 13; SM-A536B) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36"

    @Volatile
    var lastError: String? = null
        private set

    private val UUID_RE = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    private fun buildRequest(url: String, json: Boolean): Request = Request.Builder()
        .url(url)
        .header("User-Agent", BROWSER_UA)
        .header("Referer", "https://torob.com/")
        .header("Origin", "https://torob.com")
        .header("Accept", if (json) "application/json, text/plain, */*" else "text/html,application/xhtml+xml,*/*")
        .header("Accept-Language", "fa-IR,fa;q=0.9,en-US;q=0.8,en;q=0.7")
        .build()

    /** از لینک کامل ترب (یا خود prk) شناسه‌ی محصول را درمی‌آورد. */
    fun extractProductId(input: String): String? =
        UUID_RE.find(input.trim())?.value?.lowercase()

    /** لینک صفحه‌ی محصول در ترب. */
    fun productUrl(productId: String) = "https://torob.com/p/$productId/"

    // ---------------------------------------------------------------- HTTP

    /** GET همزمان؛ در صورت خطا null و lastError را پر می‌کند. */
    private fun get(url: String, json: Boolean = true): String? {
        return try {
            client.newCall(buildRequest(url, json)).execute().use { r ->
                if (!r.isSuccessful) {
                    Log.w(TAG, "HTTP ${r.code} برای $url")
                    lastError = "HTTP ${r.code}"
                    null
                } else {
                    val b = r.body?.string()
                    if (b.isNullOrEmpty()) { lastError = "پاسخ خالی"; null } else b
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "خطا در $url", e)
            lastError = "خطای اتصال: ${e.javaClass.simpleName}"
            null
        }
    }

    // ------------------------------------------------------------- helpers

    private fun latinDigits(s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            sb.append(
                when (ch) {
                    in '۰'..'۹' -> '0' + (ch - '۰')
                    in '٠'..'٩' -> '0' + (ch - '٠')
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    /** هر مقدار (عدد یا متن فارسی مثل «۴۶۰٬۰۰۰ تومان») را به عدد تبدیل می‌کند. */
    private fun toLong(v: Any?): Long? {
        return when (v) {
            null, JSONObject.NULL -> null
            is Number -> v.toLong()
            is String -> {
                val digits = latinDigits(v).filter { it.isDigit() }
                if (digits.isEmpty() || digits.length > 15) null else digits.toLongOrNull()
            }
            else -> null
        }
    }

    private fun firstString(o: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (o.has(k) && !o.isNull(k)) {
                val s = o.optString(k).trim()
                if (s.isNotEmpty()) return s
            }
        }
        return null
    }

    /** قیمت (تومان) یک آبجکت فروشنده/محصول؛ اول فیلد عددی price، بعد price_text. */
    private fun priceOf(o: JSONObject): Long? {
        val p = toLong(o.opt("price"))
        if (p != null && p > 0) return p
        val t = toLong(o.opt("price_text"))
        return if (t != null && t > 0) t else null
    }

    private fun imageOf(o: JSONObject): String? {
        firstString(o, "image_url", "image", "imageUrl")?.let { return it }
        val arr = o.optJSONArray("image_urls") ?: o.optJSONArray("images")
        if (arr != null && arr.length() > 0) {
            val first = arr.opt(0)
            if (first is String) return first
            if (first is JSONObject) return firstString(first, "url", "image_url", "src")
        }
        return null
    }

    /** اولین آرایه‌ای از آبجکت‌ها که حداقل یکی‌شان کلید خواسته‌شده را داشته باشد. */
    private fun findArrayWithKey(node: Any?, key: String): JSONArray? {
        when (node) {
            is JSONArray -> {
                if (node.length() > 0) {
                    var hit = false
                    for (i in 0 until minOf(node.length(), 5)) {
                        val e = node.opt(i)
                        if (e is JSONObject && e.has(key)) { hit = true; break }
                    }
                    if (hit) return node
                }
                for (i in 0 until node.length()) findArrayWithKey(node.opt(i), key)?.let { return it }
            }
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) findArrayWithKey(node.opt(keys.next()), key)?.let { r -> return r }
            }
        }
        return null
    }

    // -------------------------------------------------------------- search

    /** جستجوی محصول در ترب. در خطا فهرست خالی و lastError پر می‌شود. */
    fun searchProducts(query: String): List<SearchResultItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        lastError = null
        val body = get("$API/search/?page=0&size=24&q=${URLEncoder.encode(q, "UTF-8")}") ?: return emptyList()
        return try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("results") ?: findArrayWithKey(root, "random_key") ?: JSONArray()
            val out = mutableListOf<SearchResultItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = (firstString(o, "random_key", "prk") ?: continue).lowercase()
                if (!UUID_RE.matches(id)) continue
                val title = listOfNotNull(firstString(o, "name1", "title", "name"), firstString(o, "name2"))
                    .firstOrNull()
                out.add(SearchResultItem(id, title, priceOf(o), imageOf(o)))
            }
            if (out.isEmpty()) lastError = "نتیجه‌ای پیدا نشد یا ساختار پاسخ تغییر کرده"
            out
        } catch (e: Exception) {
            Log.e(TAG, "پارس جستجو ناموفق", e)
            lastError = "ساختار پاسخ جستجو تغییر کرده"
            emptyList()
        }
    }

    // ------------------------------------------------------------- details

    private fun sellersFromArray(arr: JSONArray): List<ProductVariant> {
        // برای هر فروشگاه کمترین قیمتِ موجود را نگه می‌داریم
        val best = LinkedHashMap<String, ProductVariant>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val price = priceOf(o) ?: continue
            val availOk = !(o.has("availability") && !o.optBoolean("availability", true)) &&
                !(o.has("is_available") && !o.optBoolean("is_available", true))
            if (!availOk) continue
            val shop = firstString(o, "shop_name", "shop_name2", "seller_name", "name") ?: continue
            val old = best[shop]
            if (old == null || (old.priceToman ?: Long.MAX_VALUE) > price) {
                best[shop] = ProductVariant(shop, shop, price)
            }
        }
        return best.values.sortedBy { it.priceToman ?: Long.MAX_VALUE }
    }

    private fun fetchSellers(productId: String): List<ProductVariant>? {
        val body = get("$API/sellers/?prk=$productId&list_type=products_info&sort=price") ?: return null
        return try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("results") ?: findArrayWithKey(root, "shop_name") ?: return null
            sellersFromArray(arr)
        } catch (e: Exception) {
            Log.e(TAG, "پارس فروشنده‌ها ناموفق", e)
            null
        }
    }

    private class Basic(val title: String?, val image: String?, val price: Long?, val sellers: List<ProductVariant>)

    private fun fetchDetailsApi(productId: String): Basic? {
        val body = get("$API/details/?prk=$productId") ?: return null
        return try {
            val root = JSONObject(body)
            val title = firstString(root, "name1", "title") ?: firstString(root, "name2")
            val embedded = findArrayWithKey(root, "shop_name")?.let { sellersFromArray(it) } ?: emptyList()
            Basic(title, imageOf(root), priceOf(root), embedded)
        } catch (e: Exception) {
            Log.e(TAG, "پارس جزئیات ناموفق", e)
            null
        }
    }

    /** پشتیبان: خواندن خود صفحه‌ی محصول (JSON-LD + __NEXT_DATA__). */
    private fun fetchFromPage(productId: String): Basic? {
        val html = get(productUrl(productId), json = false) ?: return null
        var title: String? = null
        var image: String? = null
        var low: Long? = null
        val sellers = mutableListOf<ProductVariant>()

        // JSON-LD (قیمت‌ها به ریال)
        Regex("<script[^>]*application/ld\\+json[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).forEach { m ->
                try {
                    val t = m.groupValues[1].trim()
                    val node: Any = if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
                    val objs = if (node is JSONArray) (0 until node.length()).mapNotNull { node.optJSONObject(it) }
                    else listOf(node as JSONObject)
                    for (o in objs) {
                        if (!o.optString("@type").contains("Product")) continue
                        title = title ?: firstString(o, "name")
                        image = image ?: o.opt("image")?.let { if (it is JSONArray) it.optString(0) else it.toString() }
                        val offers = o.optJSONObject("offers")
                        if (offers != null) {
                            toLong(offers.opt("lowPrice"))?.let { low = it / 10 }
                            val list = offers.optJSONArray("offers")
                            if (list != null) for (i in 0 until list.length()) {
                                val of = list.optJSONObject(i) ?: continue
                                val p = toLong(of.opt("price"))?.div(10) ?: continue
                                val shop = of.optJSONObject("seller")?.let { firstString(it, "name") }
                                    ?: firstString(of, "name") ?: continue
                                sellers.add(ProductVariant(shop, shop, p))
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

        // __NEXT_DATA__ (قیمت‌ها به تومان)
        Regex("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.let { m ->
                try {
                    val root = JSONObject(m.groupValues[1])
                    val bp = root.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("baseProduct")
                    if (bp != null) {
                        title = title ?: firstString(bp, "name1", "title")
                        image = image ?: imageOf(bp)
                        if (low == null) low = priceOf(bp)
                        findArrayWithKey(bp, "shop_name")?.let { sellers.addAll(sellersFromArray(it)) }
                    }
                } catch (_: Exception) {}
            }

        if (title == null && low == null && sellers.isEmpty()) return null
        val merged = LinkedHashMap<String, ProductVariant>()
        for (s in sellers) {
            val old = merged[s.variantId]
            if (old == null || (old.priceToman ?: Long.MAX_VALUE) > (s.priceToman ?: Long.MAX_VALUE)) merged[s.variantId] = s
        }
        return Basic(title, image, low, merged.values.sortedBy { it.priceToman ?: Long.MAX_VALUE })
    }

    /** عنوان، عکس و فهرست کامل فروشنده‌ها (به‌ترتیب ارزان‌ترین). */
    fun fetchProductDetails(productId: String): ProductDetails? {
        lastError = null
        val api = fetchDetailsApi(productId)
        var sellers = fetchSellers(productId)
        if (sellers.isNullOrEmpty()) sellers = api?.sellers
        var title = api?.title
        var image = api?.image
        var low = api?.price

        if (title == null || (sellers.isNullOrEmpty() && low == null)) {
            val page = fetchFromPage(productId)
            if (page != null) {
                title = title ?: page.title
                image = image ?: page.image
                low = low ?: page.price
                if (sellers.isNullOrEmpty()) sellers = page.sellers
            }
        }
        val list = sellers ?: emptyList()
        val variants = if (list.isNotEmpty()) list
        else if (low != null) listOf(ProductVariant("lowest", null, low)) else emptyList()

        if (title == null && variants.isEmpty()) {
            if (lastError == null) lastError = "ساختار پاسخ ترب تغییر کرده"
            return null
        }
        lastError = null
        return ProductDetails(title, image, variants)
    }

    /** مثل fetchProductDetails ولی فقط کمترین قیمتِ کل. */
    fun fetchProductInfo(productId: String): ProductInfo? {
        val d = fetchProductDetails(productId) ?: return null
        val min = d.variants.mapNotNull { it.priceToman }.minOrNull()
        return ProductInfo(d.title, min, d.imageUrl)
    }
}
