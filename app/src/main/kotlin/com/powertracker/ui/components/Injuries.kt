package com.powertracker.ui.components

import com.powertracker.domain.injury.Joint

/** "shoulder", "shoulder and elbow", "shoulder, elbow and wrist": the joints as they read inside a sentence. */
fun jointWords(joints: List<Joint>): String {
    val words = joints.map { it.label.lowercase() }
    return if (words.size <= 1) words.firstOrNull().orEmpty() else "${words.dropLast(1).joinToString(", ")} and ${words.last()}"
}

/**
 * The mark on an exercise that loads a joint marked as injured (1.29): "Loads your shoulder". It says where the load
 * is, and never that an exercise without it is safe. The web app's words.
 */
fun injuryMark(joints: List<Joint>): String = "Loads your ${jointWords(joints)}"

/** After the mark on Today's open card: what the coach does about it. */
const val WEIGHT_HELD = "weight held"

/** A Plan row's menu: opens the exercises that avoid the injured joints. */
const val SWAP_AROUND = "Swap to work around it"
