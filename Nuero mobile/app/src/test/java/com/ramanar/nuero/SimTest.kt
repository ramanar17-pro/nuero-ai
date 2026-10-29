package com.ramanar.nuero

import com.ramanar.nuero.actions.Matching
import com.ramanar.nuero.actions.SimPick
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dual SIM phones ask "SIM 1 or SIM 2?" before calling unless a default is set (owner's Realme C21). */
class SimTest {
    @Test
    fun twoSimsAndNoDefaultMeansNueroAsks() {
        assertEquals(SimPick.Ask, Matching.pickSim(simCount = 2, asked = null, hasDefault = false))
    }

    @Test
    fun theSimTheOwnerSaidIsUsed() {
        assertEquals(SimPick.Use(1), Matching.pickSim(simCount = 2, asked = 2, hasDefault = false))
        assertEquals(SimPick.Use(0), Matching.pickSim(simCount = 2, asked = 1, hasDefault = true))
    }

    @Test
    fun aSimThatIsNotThereIsRefused() {
        assertEquals(SimPick.Invalid, Matching.pickSim(simCount = 2, asked = 3, hasDefault = false))
        assertEquals(SimPick.Invalid, Matching.pickSim(simCount = 1, asked = 2, hasDefault = false))
    }

    @Test
    fun oneSimOrADefaultNeedsNoQuestion() {
        assertEquals(SimPick.Default, Matching.pickSim(simCount = 1, asked = null, hasDefault = false))
        assertEquals(SimPick.Default, Matching.pickSim(simCount = 2, asked = null, hasDefault = true))
        assertEquals(SimPick.Default, Matching.pickSim(simCount = 0, asked = null, hasDefault = false))
    }
}
