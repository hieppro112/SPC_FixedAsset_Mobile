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
}
