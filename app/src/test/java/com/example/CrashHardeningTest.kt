package com.example

import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthRecord
import com.example.routing.ModelHealthStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashHardeningTest {

    @Test
    fun crashReportMasksApiKeysAndIncludesExceptionDetails() {
        val ex = IllegalStateException("Request failed with sk-1234567890abcdefghijklmnop and Bearer eyJhbGciOiJIUzI1NiIs")
        val report = OmniChatApplication.formatCrashReport(
            threadName = "main",
            throwable = ex,
            timestampMs = 1_767_000_000_000L
        )
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("***REDACTED***"))
        assertFalse(report.contains("sk-1234567890abcdefghijklmnop"))
        assertFalse(report.contains("eyJhbGciOiJIUzI1NiIs"))
    }

    @Test
    fun legacyHealthRecordWithoutQuarantineStageDeserializesSafely() {
        val legacyJson = JSONObject().apply {
            put("key", "p1::gpt-4o")
            put("providerId", "p1")
            put("model", "gpt-4o")
            put("failureCount", 2)
            put("lastFailureAt", 1_000_000L)
            put("cooldownUntil", 1_000_000L + ModelHealthManager.DAY_MS)
            put("lastCooldownDurationMs", ModelHealthManager.DAY_MS)
            put("lastError", "timeout")
        }
        val rec = ModelHealthRecord.fromJson(legacyJson)
        assertNotNull(rec)
        assertEquals(2, rec!!.quarantineStage)
        assertEquals(ModelHealthStatus.DAILY_PAUSED, rec.status(1_000_000L + 60_000L))
    }
}
