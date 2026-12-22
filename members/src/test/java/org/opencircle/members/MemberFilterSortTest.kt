package org.opencircle.members

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.MemberLocation

class MemberFilterSortTest {
    private val sample = listOf(
        CircleMember("1", "c1", "Maya", "B", batteryPercent = 65, isCharging = false,
            location = MemberLocation(48.1, 11.5, speedMetersPerSecond = 20f, isDriving = true)),
        CircleMember("2", "c1", "Lucas", "B", batteryPercent = 15, isCharging = false,
            location = MemberLocation(48.1, 11.5, placeName = "School")),
        CircleMember("3", "c1", "Clara", "B", batteryPercent = 95, isCharging = true,
            location = MemberLocation(48.1, 11.5, placeName = "Home"))
    )

    @Test
    fun filtersByDrivingLowBatteryAndPlace() {
        assertEquals(listOf("Maya"), MemberFilterSortHelper.apply(sample, "", MemberFilter.DRIVING, MemberSort.NAME).map { it.firstName })
        assertEquals(listOf("Lucas"), MemberFilterSortHelper.apply(sample, "", MemberFilter.LOW_BATTERY, MemberSort.NAME).map { it.firstName })
        assertEquals(listOf("Clara", "Lucas"), MemberFilterSortHelper.apply(sample, "", MemberFilter.AT_PLACE, MemberSort.NAME).map { it.firstName })
    }

    @Test
    fun sortsByBatteryAndSpeed() {
        assertEquals(listOf("Lucas", "Maya", "Clara"), MemberFilterSortHelper.apply(sample, "", MemberFilter.ALL, MemberSort.BATTERY_LOW).map { it.firstName })
        assertEquals(listOf("Maya", "Lucas", "Clara"), MemberFilterSortHelper.apply(sample, "", MemberFilter.ALL, MemberSort.SPEED).map { it.firstName })
    }

    @Test
    fun compositeCircleMemberKeyDistinguishesSameUserAcrossCircles() {
        val m1 = CircleMember("shared-id", "circle-1", "Alex", "B")
        val m2 = CircleMember("shared-id", "circle-2", "Alex", "B")
        val keys = listOf(m1, m2).map { "${it.circleId}:${it.id}" }.toSet()
        assertEquals(2, keys.size)
        val deduped = listOf(m1, m2).sortedByDescending { it.circleId == "circle-2" }.distinctBy { it.id }
        assertEquals("circle-2", deduped.single().circleId)
    }
}
