package com.pulseline

import com.pulseline.ui.TodayCards
import com.pulseline.ui.TodayCards.ACTIVITY
import com.pulseline.ui.TodayCards.BAND
import com.pulseline.ui.TodayCards.DEFAULT
import com.pulseline.ui.TodayCards.MEDICATIONS
import com.pulseline.ui.TodayCards.SLEEP
import org.junit.Assert.assertEquals
import org.junit.Test

class TodayCardsTest {
    @Test fun `nothing saved gives the default order`() {
        assertEquals(DEFAULT, TodayCards.resolve(emptyList()))
        assertEquals(DEFAULT, TodayCards.resolve(listOf("gone")))
    }

    @Test fun `a saved order is kept, without unknown or repeated cards`() {
        val saved = listOf(SLEEP, "gone", MEDICATIONS) + DEFAULT.reversed() + SLEEP
        val order = TodayCards.resolve(saved)
        assertEquals(listOf(SLEEP, MEDICATIONS), order.take(2))
        assertEquals(DEFAULT.toSet(), order.toSet())
        assertEquals(DEFAULT.size, order.size)
    }

    @Test fun `a card the saved order doesn't know goes after the one before it by default`() {
        val saved = DEFAULT.filter { it != ACTIVITY }.reversed()
        val order = TodayCards.resolve(saved)
        assertEquals(order.indexOf(DEFAULT[DEFAULT.indexOf(ACTIVITY) - 1]) + 1, order.indexOf(ACTIVITY))
        assertEquals(BAND, TodayCards.resolve(DEFAULT.drop(1)).first())
    }

    @Test fun `moving a card`() {
        assertEquals(listOf(SLEEP, BAND, ACTIVITY), TodayCards.move(listOf(BAND, ACTIVITY, SLEEP), 2, 0))
        assertEquals(listOf(ACTIVITY, BAND, SLEEP), TodayCards.move(listOf(BAND, ACTIVITY, SLEEP), 0, 1))
        assertEquals(listOf(BAND, ACTIVITY), TodayCards.move(listOf(BAND, ACTIVITY), 1, 2))
    }
}
