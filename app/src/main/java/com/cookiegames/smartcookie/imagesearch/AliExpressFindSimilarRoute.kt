package com.cookiegames.smartcookie.imagesearch

import android.net.Uri

/**
 * Reconstructs the AliExpress Android Find Similar popup route.
 *
 * The image value must be the SKU property's remote imgPath, not a local
 * content:// URI. sourceType remains optional because it is optional in the
 * recovered route builder.
 */
data class FindSimilarRouteRequest(
    val imageUrl: String,
    val skuId: String,
    val stock: Int?,
    val sourceType: String? = null,
    val subScenario: String = "skuOutOfStock"
) {
    fun build(): String {
        require(imageUrl.startsWith("https://") || imageUrl.startsWith("http://")) {
            "Find Similar requires a remote SKU image URL"
        }
        require(skuId.matches(Regex("\\d{5,}"))) {
            "A valid SKU id is required; do not guess one from the product page"
        }
        require(subScenario.isNotBlank()) { "subScenario cannot be blank" }

        val osf = if (stock != null && stock < 1) {
            "app_pdp_sold_out"
        } else {
            "app_pdp_buy_limit"
        }

        val builder = Uri.Builder()
            .scheme("https")
            .authority("m.aliexpress.com")
            .appendPath("imagesearch")
            .appendPath("similarpop.html")
            .appendQueryParameter("isSimilarPage", "true")
            .appendQueryParameter("subScenario", subScenario)
            .appendQueryParameter("skuId", skuId)
            .appendQueryParameter("osf", osf)
            .appendQueryParameter("image", imageUrl)

        if (!sourceType.isNullOrBlank()) {
            builder.appendQueryParameter("sourceType", sourceType)
        }
        return builder.build().toString()
    }
}
