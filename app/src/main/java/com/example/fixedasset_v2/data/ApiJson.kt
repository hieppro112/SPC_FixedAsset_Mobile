package com.example.fixedasset_v2.data

import com.example.fixedasset_v2.session.AreaKey
import com.example.fixedasset_v2.session.Machine
import com.example.fixedasset_v2.session.TagInfo
import org.json.JSONArray
import org.json.JSONObject

data class AreaSummary(val area: AreaKey, val total: Int, val tagged: Int)

/**
 * Floor-plan outlines of one area. [shapes] maps a MachineCode to its polygons, each
 * [x0, y0, x1, y1, ...] in pixels of the area picture ([width] x [height]).
 */
class LayoutInfo(val floorName: String, val width: Int, val height: Int, val shapes: Map<String, List<FloatArray>>)

/** Parses the scan-machine-api responses. */
object ApiJson {

    fun factories(body: String): List<String> {
        val arr = JSONArray(body)
        return List(arr.length()) { arr.getString(it) }
    }

    fun areas(body: String): List<AreaSummary> = objects(body).map {
        AreaSummary(AreaKey(it.getString("factory"), it.getString("positionAA")), it.getInt("total"), it.getInt("tagged"))
    }

    fun machines(body: String): List<Machine> = objects(body).map {
        Machine(it.getString("machineCode"), it.optStringOrNull("faName").orEmpty(),
            it.optStringOrNull("floor"), it.optStringOrNull("codeRFID"))
    }

    fun tags(body: String): List<TagInfo> = objects(body).map {
        TagInfo(it.getString("codeRFID"), it.getString("machineCode"),
            AreaKey(it.getString("factory"), it.getString("positionAA")))
    }

    fun layout(body: String): LayoutInfo {
        val o = JSONObject(body)
        val shapes = o.getJSONObject("shapes")
        val map = HashMap<String, List<FloatArray>>()
        for (code in shapes.keys()) {
            val polys = shapes.getJSONArray(code)
            map[code] = List(polys.length()) { i ->
                val pts = polys.getJSONArray(i)
                FloatArray(pts.length()) { pts.getDouble(it).toFloat() }
            }.filter { it.size >= 6 }
        }
        return LayoutInfo(o.optStringOrNull("floorName").orEmpty(), o.getInt("width"), o.getInt("height"), map)
    }

    private fun objects(body: String): List<JSONObject> {
        val arr = JSONArray(body)
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    // optString() turns JSON null into the text "null", so check explicitly
    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else getString(key).takeIf { it.isNotBlank() }
}
