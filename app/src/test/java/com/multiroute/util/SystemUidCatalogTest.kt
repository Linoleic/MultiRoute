package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUidCatalogTest {

    @Test
    fun systemUidCatalog_matchesStandardAospAndPseudoUidsOnly() {
        val expected = listOf(0, 1000, 1001, 1002, 1010, 1014, 1020, 1021, 1027, 1029, 1051, 1068, 1073, 2000, 9999, -4, -5)
        for (uid in expected) {
            assertNotNull("Expected SystemUidCatalog entry for UID $uid", SystemUidCatalog.find(uid))
            assertTrue(SystemUidCatalog.isSystemOrSpecialUid(uid))
        }
        assertNull(SystemUidCatalog.find(10315))
        assertNull(SystemUidCatalog.find(6110))
        assertFalse(SystemUidCatalog.isSystemOrSpecialUid(10315))
    }

    @Test
    fun fixedProcessName_isPopulatedOnlyForArchitecturallyFixedDaemons() {
        assertEquals("dhcp", SystemUidCatalog.find(1014)?.fixedProcessName)
        assertEquals("mdnsd", SystemUidCatalog.find(1020)?.fixedProcessName)
        assertEquals("clatd", SystemUidCatalog.find(1029)?.fixedProcessName)
        assertEquals("netd", SystemUidCatalog.find(1051)?.fixedProcessName)
        assertEquals("NetworkStack", SystemUidCatalog.find(1073)?.fixedProcessName)

        for (sharedUid in listOf(0, 1000, 1001, 1002, 2000, 9999, -4, -5)) {
            val info = SystemUidCatalog.find(sharedUid)
            assertNotNull(info)
            assertTrue(info!!.isMultiProcessShared)
            assertNull("Shared UID $sharedUid must not hardcode fixedProcessName", info.fixedProcessName)
        }
    }

    @Test
    fun filterAndSortInternetPackages_filtersDeduplicatesAndSorts() {
        val input = listOf(
            StaticUidPackage("com.example.z", "Zebra", hasInternetPermission = true),
            StaticUidPackage("com.example.noinet", "NoNet", hasInternetPermission = false),
            StaticUidPackage("com.example.a", "Alpha", hasInternetPermission = true),
            StaticUidPackage("com.example.a", "Alpha", hasInternetPermission = true),
            StaticUidPackage("com.example.nolabel", null, hasInternetPermission = true)
        )
        val result = SystemUidCatalog.filterAndSortInternetPackages(input)
        assertEquals(
            listOf("com.example.a", "com.example.nolabel", "com.example.z"),
            result.map { it.packageName }
        )
    }
}
