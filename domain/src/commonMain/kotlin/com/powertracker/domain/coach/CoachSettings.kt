package com.powertracker.domain.coach

import com.powertracker.domain.injury.Joint

data class CoachSettings(
    val defaultRpe: Double = 8.0,
    val changePlates: Boolean = false,
    val stallWeeks: Int = 3,
    val deadliftStallWeeks: Int = 4,
    /**
     * The joints the lifter has marked as injured (1.29). The coach works around them ([com.powertracker.domain.injury.Injuries]):
     * an exercise that loads one gets no increase, is never suggested, and is not read as stalled or stuck.
     */
    val injured: Set<Joint> = emptySet(),
)
