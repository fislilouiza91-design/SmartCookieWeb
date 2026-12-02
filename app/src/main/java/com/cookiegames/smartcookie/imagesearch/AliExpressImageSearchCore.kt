package com.cookiegames.smartcookie.imagesearch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Protocol facts recovered from AliExpress Android 8.180.1.
 *
 * This module deliberately separates verified protocol metadata from transport
 * credentials and undocumented AHE property mappings. It never fabricates
 * products or silently substitutes a public web-search endpoint.
 */
object AliExpressImageSearchProtocol {
    const val API = "mtop.relationrecommend.aliexpressrecommend.recommend"
    const val VERSION = "1.0"
    const val TAG = "AeRecommend"
    const val HTTP_METHOD = "POST"
    const val NEED_SESSION = true
    const val NEED_ECODE = false

    const val PAGE_SIZE = 10
    const val DEFAULT_LOCALE = "en_US"
    const val BUSINESS_SCENE = "imageSearch"
    const val STYLE = "gallery"
    const val CLIENT_TYPE = "android"

    const val PAGE_NAME = "ImageSearchSimilar"
    const val SPM_B = "imagesearchsimilar"

    const val TYPE_PRODUCT_V3 = "productV3"
    const val TYPE_NT_JS_CELL = "nt_js_cell"
    const val TYPE_NJ_PREFIX = "nj_"

    const val EVENT_BEFORE_REQUEST = "BUS_IMAGE_SEARCH_BEFORE_REQUEST"
    const val EVENT_AFTER_REQUEST = "BUS_IMAGE_SEARCH_AFTER_REQUEST"
    const val EVENT_REFRESH_LIST = "SEARCH_DSA_REFRESH_LIST"
    const val EVENT_POP_BROADCAST = "AEPopBroadcast"

    /**
     * Only parameters observed in ImageSearchDataSourceV3.N(map) are emitted
     * here. Session cookies, device identifiers, ttid, utd_id and security
     * headers must be supplied by a real authenticated transport.
     */
    fun verifiedSearchParameters(page: Int, locale: String = DEFAULT_LOCALE): Map<String, String> {
        require(page >= 1) { "page must be >= 1" }
        return linkedMapOf(
            "searchBizScene" to BUSINESS_SCENE,
            "style" to STYLE,
            "isAENSearch" to "true",
            "supportNJ" to "true",
            "clientType" to CLIENT_TYPE,
            "locale" to locale,
            "page" to page.toString(),
            "pageSize" to PAGE_SIZE.toString()
        )
    }

    /**
     * Optional values populated by the Android data source from its live app
     * environment. Unknown values are omitted rather than replaced with
     * placeholders; authenticated identifiers are emitted only when logged in.
     */
    data class Environment(
        val isLoggedIn: Boolean = false,
        val userId: String? = null,
        val memberSeq: String? = null,
        val utdId: String? = null,
        val ttid: String? = null,
        val deviceId: String? = null,
        val appVersion: String? = null,
        val sversion: String? = null,
        val shippingCountry: String? = null,
        val state: String? = null,
        val city: String? = null,
        val language: String? = null,
        val currency: String? = null,
        val selectedStyleTab: Boolean = false,
        val dayFloorFatigue: String? = null,
        val streamId: String? = null
    )

    fun buildSearchParameters(
        page: Int,
        locale: String = DEFAULT_LOCALE,
        environment: Environment = Environment(),
        previousPageWasCached: Boolean = false
    ): Map<String, String> {
        val result = LinkedHashMap(verifiedSearchParameters(page, locale))
        fun add(key: String, value: String?) {
            if (!value.isNullOrBlank()) result[key] = value
        }
        if (environment.isLoggedIn) {
            add("userId", environment.userId)
            add("userMemberSeq", environment.memberSeq)
        }
        add("utd_id", environment.utdId)
        add("ttid", environment.ttid)
        add("deviceId", environment.deviceId)
        add("appVersion", environment.appVersion)
        add("sversion", environment.sversion)
        add("shpt_co", environment.shippingCountry)
        add("_state", environment.state)
        add("_city", environment.city)
        add("_lang", environment.language)
        add("_currency", environment.currency)
        add("lang", environment.language)
        if (environment.selectedStyleTab) add("selectedStyleTab", "1")
        if (page == 1) add("dayFloorFatigue", environment.dayFloorFatigue)
        if (page > 1 && !previousPageWasCached) add("streamId", environment.streamId)
        return result
    }

    /**
     * Route extras observed for ImageSearchSimilar. These are kept separate
     * from the MTop parameter map because the APK analysis did not prove that
     * every route extra is forwarded unchanged to the API.
     */
    fun similarPageArguments(
        imageUrl: String,
        productId: String? = null,
        skuId: String? = null,
        subScenario: String? = null,
        osf: String? = null,
        page: Int = 1
    ): Map<String, String> {
        require(imageUrl.startsWith("https://") || imageUrl.startsWith("http://")) {
            "imageUrl must be an HTTP(S) URL; local file upload is not implemented"
        }
        require(page >= 1) { "page must be >= 1" }
        val values = linkedMapOf(
            "image" to imageUrl,
            "page" to page.toString(),
            "isNewImageSearch" to "true",
            "isSimilarPage" to "true"
        )
        if (!productId.isNullOrBlank()) values["productId"] = productId
        if (!skuId.isNullOrBlank()) values["skuId"] = skuId
        if (!subScenario.isNullOrBlank()) values["subScenario"] = subScenario
        if (!osf.isNullOrBlank()) values["osf"] = osf
        return values
    }
}

/** Credentials are deliberately injected; this project cannot derive AliExpress app signatures. */
data class AuthenticatedMtopContext(
    val gatewayUrl: String,
    val cookieHeader: String,
    val ttid: String? = null,
    val utdId: String? = null,
    val deviceId: String? = null,
    val appVersion: String? = null,
    val extraHeaders: Map<String, String> = emptyMap()
) {
    fun validate() {
        require(gatewayUrl.startsWith("https://")) { "An HTTPS MTop gateway URL is required" }
        require(cookieHeader.isNotBlank()) { "AliExpress session cookie is required" }
    }
}

/**
 * Transport-neutral call description. A caller must supply a valid authenticated
 * context and the missing app-specific signing fields before executing it.
 */
data class MtopCallSpec(
    val api: String = AliExpressImageSearchProtocol.API,
    val version: String = AliExpressImageSearchProtocol.VERSION,
    val tag: String = AliExpressImageSearchProtocol.TAG,
    val method: String = AliExpressImageSearchProtocol.HTTP_METHOD,
    val needSession: Boolean = AliExpressImageSearchProtocol.NEED_SESSION,
    val needEcode: Boolean = AliExpressImageSearchProtocol.NEED_ECODE,
    val parameters: Map<String, String>
) {
    fun validate(context: AuthenticatedMtopContext) {
        context.validate()
        require(api == AliExpressImageSearchProtocol.API) { "Unexpected MTop API" }
        require(method == "POST") { "Image search MTop request must use POST" }
        require(needSession) { "This API requires an authenticated session" }
    }
}

/**
 * The APK's app-specific signing algorithm and appKey were not reconstructed.
 * Callers must provide values obtained from a legitimate authenticated app
 * session; this encoder never manufactures a signature.
 */
data class MtopSignedFields(
    val appKey: String,
    val timestamp: String,
    val signature: String
) {
    fun validate() {
        require(appKey.isNotBlank()) { "MTop appKey is required" }
        require(timestamp.isNotBlank()) { "MTop timestamp is required" }
        require(signature.isNotBlank()) { "A valid app-generated MTop signature is required" }
    }
}

data class PreparedMtopRequest(
    val url: String,
    val headers: Map<String, String>,
    val formFields: Map<String, String>
) {
    fun encodeFormBody(): String {
        return formFields.entries.joinToString("&") { entry ->
            java.net.URLEncoder.encode(entry.key, "UTF-8") + "=" +
                    java.net.URLEncoder.encode(entry.value, "UTF-8")
        }
    }
}

object MtopRequestEncoder {
    @JvmStatic
    fun prepare(
        call: MtopCallSpec,
        context: AuthenticatedMtopContext,
        signed: MtopSignedFields
    ): PreparedMtopRequest {
        call.validate(context)
        signed.validate()

        // ImageSearchDataSourceV3 extends ia.a, whose a() method places
        // the serialized search map under the outer MTop "params" field:
        // form data = {"params":"{...search parameters...}"}.
        // Keep this nesting exact; a flat data object is not accepted by
        // the AliExpress search transport.
        val searchParams = JSONObject()
        call.parameters.forEach { (key, value) -> searchParams.put(key, value) }
        val data = JSONObject().put("params", searchParams.toString())

        val form = linkedMapOf(
            "api" to call.api,
            "v" to call.version,
            "appKey" to signed.appKey,
            "t" to signed.timestamp,
            "sign" to signed.signature,
            "data" to data.toString()
        )
        val headers = LinkedHashMap<String, String>()
        headers["Cookie"] = context.cookieHeader
        context.extraHeaders.forEach { (key, value) -> headers[key] = value }

        return PreparedMtopRequest(context.gatewayUrl, headers, form)
    }
}

data class AhePageInfo(
    val finished: Boolean?,
    val raw: JSONObject
) {
    /** AliExpress pagination is finished when pageInfo.finished is true. */
    val hasMore: Boolean
        get() = finished != true
}

data class AheListItem(
    val type: String?,
    val itemType: String?,
    val originalItemType: String?,
    val itemId: String?,
    val cardType: String?,
    val templateName: String?,
    val productId: String?,
    val p4p: JSONObject?,
    val pageInfoExtra: JSONObject?,
    val template: JSONObject?,
    val pageName: String?,
    val displayStyle: String?,
    val imageSearchRealPos: Int?,
    val rawModel: JSONObject,
    val raw: JSONObject
) {
    val isProductCell: Boolean
        get() = type == AliExpressImageSearchProtocol.TYPE_NT_JS_CELL ||
                itemType == AliExpressImageSearchProtocol.TYPE_NT_JS_CELL
}

data class AheSearchPage(
    val pageInfo: AhePageInfo?,
    val items: List<AheListItem>,
    val rawMods: JSONArray?,
    val rawRoot: JSONObject
)

/**
 * Paging semantics recovered from ImageSearchDataSourceV3 and cb.a:
 * page size is 10, isNew resets list counters, isCache is independent, and
 * streamId is reused only for a later page whose previous result was not cache.
 */
data class ImageSearchPagingState(
    val pageNumber: Int = 1,
    val isNew: Boolean = true,
    val isCache: Boolean = false,
    val streamId: String? = null
) {
    init {
        require(pageNumber >= 1) { "pageNumber must be >= 1" }
    }

    val pageSize: Int
        get() = AliExpressImageSearchProtocol.PAGE_SIZE

    val shouldResetListPosition: Boolean
        get() = isNew

    fun streamIdForRequest(previousPageWasCached: Boolean): String? {
        return if (pageNumber > 1 && !previousPageWasCached) {
            streamId?.takeIf { it.isNotBlank() }
        } else null
    }

    fun nextPage(previousPageWasCached: Boolean, nextStreamId: String? = streamId): ImageSearchPagingState {
        return copy(
            pageNumber = pageNumber + 1,
            isNew = false,
            isCache = false,
            streamId = if (previousPageWasCached) null else nextStreamId
        )
    }
}

/**
 * The AHE holder's v8.b.d() payload shape. Status/storage are passed through
 * from the caller so the app-specific metadata is never guessed here.
 */
data class AheTemplateRenderPayload(
    val nxType: String,
    val model: JSONObject,
    val status: JSONObject,
    val storage: JSONObject? = null
) {
    fun toJson(): JSONObject {
        val result = JSONObject()
            .put("__nxType__", nxType)
            .put("model", model)
            .put("status", status)
        if (storage != null) result.put("storage", storage)
        return result
    }
}

/**
 * Partial AHE envelope parser. It preserves raw model/template payloads rather
 * than guessing undocumented image/title/price property identifiers.
 */
object AheSearchResponseParser {

    @JvmStatic
    fun parse(json: String): AheSearchPage {
        val root = JSONObject(json)
        val pageInfoObject = findObject(root, "pageInfo")
        val pageInfo = pageInfoObject?.let {
            val finishedValue = if (it.has("finished") && !it.isNull("finished")) {
                when (val value = it.opt("finished")) {
                    is Boolean -> value
                    is String -> value.equals("true", ignoreCase = true)
                    is Number -> value.toInt() != 0
                    else -> null
                }
            } else null
            AhePageInfo(finishedValue, it)
        }

        // Prefer the response's named "mods" branch. A generic recursive
        // array scan can otherwise mistake filter/product metadata arrays for
        // the result list when they happen to contain model-like objects.
        val mods = findNamedModsArray(root) ?: findItemArray(root)
        val items = ArrayList<AheListItem>()
        if (mods != null) {
            for (index in 0 until mods.length()) {
                val value = mods.optJSONObject(index) ?: continue
                items.add(parseListItem(value))
            }
        }
        return AheSearchPage(pageInfo, items, mods, root)
    }

    private fun parseListItem(raw: JSONObject): AheListItem {
        val model = raw.optJSONObject("model") ?: raw
        val originalItemType = raw.optString("itemType").takeIf { it.isNotBlank() }
        val tItemType = raw.optString("tItemType").takeIf { it.isNotBlank() }
        val normalizedType = if (
            originalItemType == AliExpressImageSearchProtocol.TYPE_PRODUCT_V3 &&
            tItemType?.startsWith(AliExpressImageSearchProtocol.TYPE_NJ_PREFIX) == true
        ) {
            AliExpressImageSearchProtocol.TYPE_NT_JS_CELL
        } else {
            raw.optString("type").takeIf { it.isNotBlank() } ?: originalItemType
        }

        return AheListItem(
            type = normalizedType,
            itemType = if (normalizedType == AliExpressImageSearchProtocol.TYPE_NT_JS_CELL) {
                AliExpressImageSearchProtocol.TYPE_NT_JS_CELL
            } else originalItemType,
            originalItemType = originalItemType,
            itemId = raw.optString("item_id").takeIf { it.isNotBlank() },
            cardType = raw.optString("cardType").takeIf { it.isNotBlank() },
            templateName = raw.optString("templateName").takeIf { it.isNotBlank() },
            productId = raw.optString("productId").takeIf { it.isNotBlank() }
                ?: model.optString("productId").takeIf { it.isNotBlank() },
            p4p = raw.optJSONObject("p4p") ?: model.optJSONObject("p4p"),
            pageInfoExtra = raw.optJSONObject("pageInfoExtra"),
            template = raw.optJSONObject("template"),
            pageName = raw.optString("pageName").takeIf { it.isNotBlank() },
            displayStyle = raw.optString("displayStyle").takeIf { it.isNotBlank() },
            imageSearchRealPos = raw.takeIf { it.has("imageSearchRealPos") }
                ?.optInt("imageSearchRealPos"),
            rawModel = model,
            raw = raw
        )
    }

    private fun findObject(root: JSONObject, key: String): JSONObject? {
        root.optJSONObject(key)?.let { return it }
        val names = root.keys()
        while (names.hasNext()) {
            val value = root.opt(names.next())
            if (value is JSONObject) {
                findObject(value, key)?.let { return it }
            }
        }
        return null
    }

    private fun findNamedModsArray(value: Any?): JSONArray? {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if (key == "mods") {
                        findItemArray(child)?.let { return it }
                    }
                    if (child is JSONObject) {
                        findNamedModsArray(child)?.let { return it }
                    }
                }
            }
            is JSONArray -> {
                for (index in 0 until value.length()) {
                    findNamedModsArray(value.opt(index))?.let { return it }
                }
            }
        }
        return null
    }

    private fun findItemArray(value: Any?): JSONArray? {
        when (value) {
            is JSONArray -> {
                var candidate = false
                for (index in 0 until value.length()) {
                    val item = value.optJSONObject(index) ?: continue
                    if (item.has("itemType") || item.has("tItemType") ||
                        item.has("productId") || item.has("model") ||
                        item.has("originItemType")) {
                        candidate = true
                        break
                    }
                }
                if (candidate) return value
                for (index in 0 until value.length()) {
                    findItemArray(value.opt(index))?.let { return it }
                }
            }
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    findItemArray(value.opt(keys.next()))?.let { return it }
                }
            }
        }
        return null
    }
}

/**
 * Product bean fields recovered from ImageSearchSimilarBeanV3.
 * Complex fields are retained as JSON because their internal schemas have not
 * been fully mapped; UI code must not invent a formatted price from them.
 */
data class AliExpressSimilarProduct(
    val productId: String?,
    val title: String?,
    val image: String?,
    val prices: Any?,
    val evaluation: Any?,
    val trade: Any?,
    val p4p: JSONObject?,
    val union: Any?,
    val skuId: String?,
    val trace: Any?,
    val raw: JSONObject
) {
    val canOpenProduct: Boolean
        get() = !productId.isNullOrBlank()

    /** App route observed for the product header when a union payload exists. */
    fun observedProductRoute(): String? {
        if (!canOpenProduct) return null
        return if (union != null && union != JSONObject.NULL) {
            "https://m.aliexpress.com/app/aff_product_detail.html"
        } else {
            "https://m.aliexpress.com/s/item/$productId.html"
        }
    }

    /** Sponsored cells carry their own clickUrl; never synthesize one. */
    fun sponsoredClickUrl(): String? {
        val value = p4p?.optString("clickUrl")?.takeIf { it.isNotBlank() }
        return value
    }
}

object AheProductAdapter {
    @JvmStatic
    fun adapt(item: AheListItem): AliExpressSimilarProduct? {
        val model = item.rawModel
        val productId = model.optString("productId").takeIf { it.isNotBlank() }
            ?: item.productId
            ?: return null

        // ImageSearchSimilarBeanV3 is nested: image.imgUrl and
        // title.displayTitle. The old flat lookup silently returned blanks.
        val imageObject = model.optJSONObject("image")
        val titleObject = model.optJSONObject("title")
        val pricesObject = model.optJSONObject("prices")
        val imageUrl = imageObject?.optString("imgUrl")
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: model.optString("image").takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            }
        val title = titleObject?.optString("displayTitle")
            ?.takeIf { it.isNotBlank() }
            ?: model.optString("title").takeIf { it.isNotBlank() }

        return AliExpressSimilarProduct(
            productId = productId,
            title = title,
            image = imageUrl,
            prices = model.opt("prices").takeUnless { it == null || it == JSONObject.NULL },
            evaluation = model.opt("evaluation").takeUnless { it == null || it == JSONObject.NULL },
            trade = model.opt("trade").takeUnless { it == null || it == JSONObject.NULL },
            p4p = model.optJSONObject("p4p") ?: item.p4p,
            union = model.opt("union").takeUnless { it == null || it == JSONObject.NULL },
            skuId = model.optString("skuId").takeIf { it.isNotBlank() }
                ?: pricesObject?.optString("skuId")?.takeIf { it.isNotBlank() },
            trace = model.opt("trace").takeUnless { it == null || it == JSONObject.NULL },
            raw = model
        )
    }

    @JvmStatic
    fun adaptAll(page: AheSearchPage): List<AliExpressSimilarProduct> {
        return page.items.mapNotNull { adapt(it) }
    }
}

/**
 * Widget IDs confirmed in f4/d.java from the AliExpress APK.
 * Attribute/property IDs are intentionally not invented: the decompiled
 * widget setters must be inspected to map them safely.
 */
object AheWidgetCatalog {
    const val IMAGE_WIDGET_CLASS = "AHEImageWidgetNode"
    const val TEXT_WIDGET_CLASS = "AHETextViewWidgetNode"
    const val FAST_TEXT_WIDGET_CLASS = "AHEFastTextWidgetNode"
    const val LINEAR_LAYOUT_WIDGET_CLASS = "AHELinearLayoutWidgetNode"
    const val RECYCLER_LAYOUT_WIDGET_CLASS = "AHERecyclerLayout"
    const val RICH_TEXT_WIDGET_CLASS = "AHERichTextWidgetNode"

    val imageWidgetIds: Set<Long> = setOf(
        7700670404894374791L,
        8840950490744612256L
    )

    /**
     * AHE records carry binary widget IDs and typed attributes. Until each
     * widget's setStringAttribute/setMapAttribute IDs are mapped, consumers
     * must retain the original template bytes and must not invent URL/title keys.
     */
    fun isKnownImageWidget(id: Long): Boolean = imageWidgetIds.contains(id)
}
