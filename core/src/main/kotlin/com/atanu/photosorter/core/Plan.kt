package com.atanu.photosorter.core

/** Move one file. Both paths are POSIX strings relative to the root. */
data class Move(val src: String, val dst: String)

/** The moves a sort would make, shown to the owner before Go. */
data class Plan(
    val mode: String,
    val moves: List<Move>,
    val summary: List<String>,
    val unchanged: Int = 0,
)
