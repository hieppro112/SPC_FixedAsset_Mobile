package com.example.fixedasset_v2.data

import com.example.fixedasset_v2.session.AreaKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiJsonTest {

    @Test
    fun factories_parsesStringArray() {
        assertEquals(listOf("Factory 1", "Factory 2"), ApiJson.factories("""["Factory 1","Factory 2"]"""))
    }

    @Test
    fun areas_readsCountsAsInt() {
        val a = ApiJson.areas("""[{"factory":"Factory 2","positionAA":"A1-1","total":21,"tagged":3}]""")
        assertEquals(listOf(AreaSummary(AreaKey("Factory 2", "A1-1"), 21, 3)), a)
    }

    @Test
    fun machines_nullOrBlankTag_isNull() {
        val m = ApiJson.machines(
            """[{"machineCode":"A-1508","faName":"Lathe","floor":"1F","codeRFID":null},
               {"machineCode":"A-1509","faName":"Lathe","floor":null,"codeRFID":"  "},
               {"machineCode":"A-1039","faName":"Swiss","floor":"1F","codeRFID":"E200001D350B12181240C5C9"}]"""
        )
        assertNull(m[0].codeRfid)
        assertNull(m[1].codeRfid)
        assertNull(m[1].floor)
        assertEquals("E200001D350B12181240C5C9", m[2].codeRfid)
        assertEquals("1F", m[2].floor)
    }

    @Test
    fun tags_mapsArea() {
        val t = ApiJson.tags(
            """[{"codeRFID":"E200001D350B12181240C5C9","machineCode":"A-1039","factory":"Factory 2","positionAA":"A1-1"}]"""
        )
        assertEquals("A-1039", t[0].machineCode)
        assertEquals(AreaKey("Factory 2", "A1-1"), t[0].area)
    }

    @Test
    fun layout_readsFlatPolygonsAndDropsDegenerateOnes() {
        val l = ApiJson.layout(
            """{"floorId":"factoryA-f1","floorName":"Factory A, tầng 1","version":53,"width":1000,"height":564,
                "shapes":{"A-1039":[[10.5,20,30,20,30,40],[1,2]],"A-1288":[[0,0,5,0,5,5,0,5]]}}"""
        )
        assertEquals("Factory A, tầng 1", l.floorName)
        assertEquals(1000, l.width)
        assertEquals(564, l.height)
        assertEquals(1, l.shapes.getValue("A-1039").size)
        assertEquals(10.5f, l.shapes.getValue("A-1039")[0][0])
        assertEquals(8, l.shapes.getValue("A-1288")[0].size)
    }
}
