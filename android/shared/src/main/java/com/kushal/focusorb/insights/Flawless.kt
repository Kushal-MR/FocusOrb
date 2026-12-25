package com.kushal.focusorb.insights

/** The reward for a long finished session without a single distraction. */
fun isFlawless(minutes: Int, distractions: Int) = minutes >= 40 && distractions == 0
