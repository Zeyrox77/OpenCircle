package org.opencircle.members

import org.opencircle.core.model.CircleMember

enum class MemberFilter(val label: String) {
    ALL("All"),
    DRIVING("Driving"),
    AT_PLACE("At Place"),
    LOW_BATTERY("Low Battery"),
    CHARGING("Charging")
}

enum class MemberSort(val label: String) {
    NAME("Name"),
    BATTERY_LOW("Battery (Low first)"),
    RECENT("Recently Updated"),
    SPEED("Speed (Fast first)")
}

object MemberFilterSortHelper {
    fun apply(
        members: List<CircleMember>,
        query: String,
        filter: MemberFilter,
        sort: MemberSort,
        lowBatteryThreshold: Int = 20
    ): List<CircleMember> {
        val q = query.trim().lowercase()
        val filtered = members.filter { m ->
            val matchesQuery = q.isEmpty() ||
                m.displayName.lowercase().contains(q) ||
                m.location?.placeName?.lowercase()?.contains(q) == true ||
                m.location?.addressLine?.lowercase()?.contains(q) == true

            val matchesFilter = when (filter) {
                MemberFilter.ALL -> true
                MemberFilter.DRIVING -> m.location?.isDriving == true
                MemberFilter.AT_PLACE -> !m.location?.placeName.isNullOrBlank()
                MemberFilter.LOW_BATTERY -> (m.batteryPercent ?: 100) <= lowBatteryThreshold
                MemberFilter.CHARGING -> m.isCharging
            }
            matchesQuery && matchesFilter
        }

        return when (sort) {
            MemberSort.NAME -> filtered.sortedBy { it.displayName.lowercase() }
            MemberSort.BATTERY_LOW -> filtered.sortedBy { it.batteryPercent ?: Int.MAX_VALUE }
            MemberSort.RECENT -> filtered.sortedByDescending { it.lastUpdatedMillis }
            MemberSort.SPEED -> filtered.sortedByDescending { it.location?.speedKmh ?: 0f }
        }
    }
}
