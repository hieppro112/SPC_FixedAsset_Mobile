package com.example.fixedasset_v2.data

import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.Machine
import com.example.fixedasset_v2.session.TagInfo
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Blocking client for scan-machine-api; call it off the main thread. */
class ApiClient(baseUrl: String) {

    private val base: HttpUrl = baseUrl.trim().toHttpUrlOrNull()
        ?: throw ApiException("Địa chỉ API không hợp lệ: $baseUrl")

    fun ping(): Boolean = get("api/ping") { it.trim() == "ok" }

    fun factories(): List<String> = get("api/factories", parse = ApiJson::factories)

    fun areas(factory: String): List<AreaSummary> =
        get("api/areas", "factory" to factory, parse = ApiJson::areas)

    fun machines(area: AreaKey): List<Machine> =
        get("api/areas/machines", "factory" to area.factory, "positionAA" to area.positionAA, parse = ApiJson::machines)

    fun tags(): List<TagInfo> = get("api/tags", parse = ApiJson::tags)

    /** The area's floor-plan outlines; null when its machines are not drawn on any floor. */
    fun layout(area: AreaKey): LayoutInfo? =
        call("api/areas/layout", areaQuery(area), http, notFoundAsNull = true) { ApiJson.layout(it.string()) }

    /** PNG of the area, matching [layout]'s width and height. */
    fun layoutImage(area: AreaKey): ByteArray =
        call("api/areas/layout/image", areaQuery(area), slowHttp, notFoundAsNull = false) { it.bytes() }!!

    private fun areaQuery(area: AreaKey) = arrayOf("factory" to area.factory, "positionAA" to area.positionAA)

    private fun <T> get(path: String, vararg query: Pair<String, String>, parse: (String) -> T): T =
        call(path, query, http, notFoundAsNull = false) { parse(it.string()) }!!

    private fun <T> call(
        path: String,
        query: Array<out Pair<String, String>>,
        client: OkHttpClient,
        notFoundAsNull: Boolean,
        read: (ResponseBody) -> T,
    ): T? {
        val url = base.newBuilder().addPathSegments(path).apply {
            for ((k, v) in query) addQueryParameter(k, v)
        }.build()
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (resp.code == 404 && notFoundAsNull) return null
                if (!resp.isSuccessful) throw ApiException("Máy chủ trả lỗi ${resp.code} cho $path")
                return read(resp.body ?: throw ApiException("Máy chủ trả về rỗng cho $path"))
            }
        } catch (e: IOException) {
            throw ApiException("Không kết nối được máy chủ: ${e.message}", e)
        } catch (e: org.json.JSONException) {
            throw ApiException("Dữ liệu trả về không hợp lệ", e)
        }
    }

    private companion object {
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

        // The first picture of a floor makes the server fetch and decode the whole drawing.
        val slowHttp: OkHttpClient = http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
    }
}
