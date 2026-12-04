package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildContractTest {
    @Test fun applicationIdentityMatchesBaseline() {
        assertEquals("com.hader.attendance", BuildConfig.APPLICATION_ID)
        assertEquals("0.2.0", BuildConfig.VERSION_NAME)
        assertEquals(2, BuildConfig.VERSION_CODE)
    }

    @Test fun debugBuildUsesDebugConfiguration() {
        assertTrue(BuildConfig.DEBUG)
        assertEquals("debug", BuildConfig.BUILD_TYPE)
    }
}
