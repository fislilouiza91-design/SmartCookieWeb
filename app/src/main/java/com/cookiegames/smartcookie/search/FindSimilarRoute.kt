package com.cookiegames.smartcookie.search

import android.net.Uri
import org.json.JSONObject

/**
 * Builds the AliExpress SKU-level "Find Similar" route.
 *
 * This is the route discovered in AliExpress' moduleaisku implementation.
 * It opens the similar-results page; it does not implement the results API.
 */
data class FindSimilarRoute(
    val skuId: String?,
    val skuStock: Int?,
    val previewImgUrl: String?,
    val defaultImageUrl: String?,
    val sourceType: String? = null,
    val recommendParam4SoldOut: Map<String, String> = emptyMap(),
    val recommendParam4PurchaseLimitation: Map<String, String> = emptyMap()
) {
    val imageUrl: String?
        get() = previewImgUrl?.takeIf { it.isNotBlank() }
            ?: defaultImageUrl?.takeIf { it.isNotBlank() }

    /** Unknown stock is not proof that the SKU is sold out. */
    val isSoldOut: Boolean
        get() = skuStock?.let { it < 1 } == true

    val osf: String
        get() = if (isSoldOut) "app_pdp_sold_out" else "app_pdp_buy_limit"

    /** Parameters the AliExpress dialog passes to its navigation Bundle. */
    fun navigationParams(): Map<String, String> =
        if (isSoldOut) recommendParam4SoldOut else recommendParam4PurchaseLimitation

    /**
     * Exact page route observed in the AliExpress singleton call t70.c.a.c().
     * Uri.Builder safely encodes image URLs and other query values.
     */
    fun toUrl(): String {
        val builder = Uri.parse(BASE_URL).buildUpon()
            .appendQueryParameter("isSimilarPage", "true")
            .appendQueryParameter("subScenario", "skuOutOfStock")
        skuId?.takeIf { it.isNotBlank() }?.let {
            builder.appendQueryParameter("skuId", it)
        }
        builder.appendQueryParameter("osf", osf)
        imageUrl?.let { builder.appendQueryParameter("image", it) }
        sourceType?.takeIf { it.isNotBlank() }?.let {
            builder.appendQueryParameter("sourceType", it)
        }
        return builder.build().toString()
    }

    /**
     * Strict route for callers that are about to launch the popup. The legacy
     * toUrl() remains available for inspecting partial product-detail data.
     */
    fun toValidatedUrl(): String? {
        val sku = skuId?.takeIf { it.matches(Regex("\\d{5,}")) } ?: return null
        val image = imageUrl?.takeIf {
            it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
        } ?: return null
        return Uri.parse(BASE_URL).buildUpon()
            .appendQueryParameter("isSimilarPage", "true")
            .appendQueryParameter("subScenario", "skuOutOfStock")
            .appendQueryParameter("skuId", sku)
            .appendQueryParameter("osf", osf)
            .appendQueryParameter("image", image)
            .apply {
                sourceType?.takeIf { it.isNotBlank() }?.let {
                    appendQueryParameter("sourceType", it)
                }
            }
            .build().toString()
    }

    companion object {
        const val BASE_URL = "https://m.aliexpress.com/imagesearch/similarpop.html"

        /**
         * Reads the same product-detail JSON fields used by AliExpress:
         * selectSkuPriceCo.{skuId,skuStock,previewImgUrl},
         * defaultImageUrl and recommendInfo.
         */
        fun fromProductDetail(
            detail: JSONObject?,
            sourceType: String? = null,
            fallbackImageUrl: String? = null,
            fallbackSkuId: String? = null,
            fallbackSkuStock: Int? = null
        ): FindSimilarRoute {
            val sku = detail?.optJSONObject("selectSkuPriceCo")
            val recommendValue = detail?.opt("recommendInfo")
            val recommend = when (recommendValue) {
                is JSONObject -> recommendValue
                is String -> runCatching { JSONObject(recommendValue) }.getOrNull()
                else -> null
            }
            val stockValue = sku?.opt("skuStock")
            val parsedStock = when (stockValue) {
                is Number -> stockValue.toInt()
                is String -> stockValue.toIntOrNull()
                else -> null
            }
            return FindSimilarRoute(
                skuId = sku?.optString("skuId")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: fallbackSkuId?.takeIf { it.isNotBlank() && it != "null" },
                skuStock = parsedStock ?: fallbackSkuStock,
                previewImgUrl = sku?.optString("previewImgUrl")
                    ?.takeIf { it.isNotBlank() && it != "null" } ?: fallbackImageUrl,
                defaultImageUrl = detail?.optString("defaultImageUrl")
                    ?.takeIf { it.isNotBlank() && it != "null" },
                sourceType = sourceType,
                recommendParam4SoldOut = recommend?.optJSONObject("recommendParam4SoldOut").toStringMap(),
                recommendParam4PurchaseLimitation = recommend
                    ?.optJSONObject("recommendParam4PurchaseLimitation").toStringMap()
            )
        }

        private fun JSONObject?.toStringMap(): Map<String, String> {
            if (this == null) return emptyMap()
            val result = LinkedHashMap<String, String>()
            val keys = keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = opt(key)
                if (value != null && value != JSONObject.NULL) {
                    result[key] = value.toString()
                }
            }
            return result
        }
    }
}
