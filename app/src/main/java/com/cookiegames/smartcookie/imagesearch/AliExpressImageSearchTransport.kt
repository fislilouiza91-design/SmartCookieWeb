package com.cookiegames.smartcookie.imagesearch

import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Executes the reconstructed image-search MTop request.
 * Call search() on a worker thread. Session cookies and app-generated
 * MTop signatures must come from a legitimate authenticated AliExpress session.
 */
class AliExpressImageSearchTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000
) {
    data class SearchResult(
        val products: List<AliExpressSimilarProduct>,
        val page: AheSearchPage,
        val httpStatus: Int,
        val rawResponse: String
    )

    @Throws(Exception::class)
    fun search(
        imageUrl: String,
        context: AuthenticatedMtopContext,
        signedFields: MtopSignedFields,
        pageNumber: Int = 1,
        locale: String = AliExpressImageSearchProtocol.DEFAULT_LOCALE,
        environment: AliExpressImageSearchProtocol.Environment =
            AliExpressImageSearchProtocol.Environment(),
        productId: String? = null,
        skuId: String? = null,
        subScenario: String? = null,
        osf: String? = null,
        previousPageWasCached: Boolean = false
    ): SearchResult {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "AliExpress image search must run off the main thread"
        }
        require(imageUrl.startsWith("https://", true) ||
                imageUrl.startsWith("http://", true)) {
            "Image search requires an HTTP(S) image URL"
        }

        val parameters = LinkedHashMap(
            AliExpressImageSearchProtocol.buildSearchParameters(
                pageNumber, locale, environment, previousPageWasCached
            )
        )
        parameters["image"] = imageUrl
        if (!productId.isNullOrBlank()) parameters["productId"] = productId
        if (!skuId.isNullOrBlank()) parameters["skuId"] = skuId
        if (!subScenario.isNullOrBlank()) parameters["subScenario"] = subScenario
        if (!osf.isNullOrBlank()) parameters["osf"] = osf

        val call = MtopCallSpec(parameters = parameters)
        val prepared = MtopRequestEncoder.prepare(call, context, signedFields)
        val connection = (URL(prepared.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            prepared.headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }

        try {
            connection.outputStream.use { output ->
                output.write(prepared.encodeFormBody().toByteArray(Charsets.UTF_8))
                output.flush()
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()

            if (status !in 200..299) {
                throw MtopHttpException(status, safeErrorSummary(body))
            }
            val payload = unwrapMtopPayload(body)
            val parsed = AheSearchResponseParser.parse(payload)
            val products = AheProductAdapter.adaptAll(parsed)
            if (products.isEmpty()) {
                throw MtopEmptyResultsException(
                    "HTTP succeeded, but no product cards could be adapted. " +
                    "The response may contain an MTop business error or an unmapped AHE template."
                )
            }
            return SearchResult(products, parsed, status, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun unwrapMtopPayload(body: String): String {
        var current = body.trim()
        repeat(6) {
            val parsed: Any = when {
                current.startsWith("[") -> JSONArray(current)
                current.startsWith("{") -> JSONObject(current)
                else -> return current
            }
            val root = when (parsed) {
                is JSONArray -> parsed.optJSONObject(0) ?: return current
                is JSONObject -> parsed
                else -> return current
            }
            if (root.has("mods") || root.has("pageInfo")) return root.toString()

            val ret = root.optJSONArray("ret")
            if (ret != null) {
                val messages = (0 until ret.length()).map { ret.optString(it) }
                if (messages.any { it.contains("FAIL", true) || it.contains("ERROR", true) }) {
                    throw MtopBusinessException(messages.joinToString("; "))
                }
            }
            val next = sequenceOf("data", "result", "resultData")
                .mapNotNull { root.opt(it) }
                .firstOrNull {
                    it is JSONObject || it is JSONArray ||
                    (it is String && (it.trim().startsWith("{") || it.trim().startsWith("[")))
                } ?: return root.toString()
            current = when (next) {
                is JSONObject, is JSONArray -> next.toString()
                is String -> next.trim()
                else -> return root.toString()
            }
        }
        return current
    }

    private fun safeErrorSummary(body: String): String =
        body.take(300).replace(
            Regex("(?i)(cookie|sign|token|session)[^,}]*"),
            "[redacted]"
        )
}

class MtopHttpException(val statusCode: Int, message: String) :
    java.io.IOException("AliExpress MTop HTTP $statusCode: $message")

class MtopBusinessException(message: String) :
    java.io.IOException("AliExpress MTop business error: $message")

class MtopEmptyResultsException(message: String) :
    java.io.IOException(message)
