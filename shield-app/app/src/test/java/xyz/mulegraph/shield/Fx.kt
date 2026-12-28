package xyz.mulegraph.shield

import xyz.mulegraph.shield.core.Demo
import xyz.mulegraph.shield.core.Detector
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Links
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.Msg
import xyz.mulegraph.shield.core.Simulator
import xyz.mulegraph.shield.core.SmsParser
import xyz.mulegraph.shield.core.Txn
import xyz.mulegraph.shield.core.WhatIf

/** Plays demo stories through the real SMS parser and detector, as the app does, at fixed times. */
object Fx {
    const val T0 = 1_797_000_000_000L
    const val MIN = 60_000L
    val profile = Demo.PROFILE

    class World(val txns: List<Txn>, val msgs: List<Msg>, val inds: List<Indicator>, val now: Long) {
        val own = Links.ownIds(profile)
        fun input(done: WhatIf = WhatIf(), decided: Boolean = false) = Simulator.Input(inds, txns, msgs, own, done, decided)
    }

    fun story(id: String) = Demo.SCENARIOS.first { it.id == id }

    /** Each story starts at its own minute offset from [T0]. */
    fun world(vararg stories: Pair<String, Int>, stopped: Set<String> = emptySet(), planAt: Long = Long.MAX_VALUE): World {
        val parsed = stories.flatMap { (id, start) ->
            story(id).sms.map { val t = T0 + (start + it.atMin) * MIN; SmsParser.parse(it.sender, Demo.fill(it.body, t), t, profile, demo = true) }
        }
        val locs = stories.filter { story(it.first).needsLocation }.map { (_, start) -> LocSample(T0 + (start + 10) * MIN, Demo.HOME_LAT, Demo.HOME_LON, demo = true) }
        val now = T0 + (stories.maxOf { it.second } + 60) * MIN
        val txns = parsed.mapNotNull { it.txn }
        val msgs = parsed.map { it.msg }
        val inds = Detector.run(Detector.Input(profile, txns, msgs, parsed.mapNotNull { it.sec }, locs, now = now, stopped = stopped, planAt = planAt))
        return World(txns, msgs, inds, now)
    }
}
