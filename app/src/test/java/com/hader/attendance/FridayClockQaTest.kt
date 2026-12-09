package com.hader.attendance

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class FridayClockQaTest {
    @Test fun nextReminderUsesTheLocalFridayBoundary() {
        val instant = Instant.parse("2026-12-04T06:00:00Z")
        val aden = ZoneId.of("Asia/Aden")
        val utc = ZoneId.of("UTC")
        assertEquals(Instant.parse("2026-12-04T06:00:00Z"),
            Rules.nextFriday(instant.minusNanos(1).atZone(aden)).toInstant())
        assertEquals(Instant.parse("2026-12-11T06:00:00Z"),
            Rules.nextFriday(instant.atZone(aden)).toInstant())
        assertEquals(Instant.parse("2026-12-04T09:00:00Z"),
            Rules.nextFriday(instant.atZone(utc)).toInstant())
    }

    @Test fun daylightSavingKeepsNineAmRatherThanAdding168Hours() {
        val zone = ZoneId.of("America/New_York")
        val friday = LocalDateTime.parse("2026-03-06T09:00:00").atZone(zone)
        val next = Rules.nextFriday(friday)
        assertEquals(LocalDateTime.parse("2026-03-13T09:00:00"), next.toLocalDateTime())
        assertEquals(Instant.parse("2026-03-13T13:00:00Z"), next.toInstant())
    }
}
