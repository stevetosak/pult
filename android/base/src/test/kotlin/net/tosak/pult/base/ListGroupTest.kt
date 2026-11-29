package net.tosak.pult.base

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ListGroupTest {
    /** The corners as top-start, top-end, bottom-end, bottom-start. */
    private fun corners(index: Int, count: Int): List<CornerSize> {
        val s = ListGroup.shape(index, count) as RoundedCornerShape
        return listOf(s.topStart, s.topEnd, s.bottomEnd, s.bottomStart)
    }

    private val round = CornerSize(ListGroup.Radius)
    private val square = CornerSize(0.dp)

    @Test
    fun aGroupOfOneRowRoundsEveryCorner() {
        assertEquals(listOf(round, round, round, round), corners(0, 1))
    }

    @Test
    fun onlyTheOuterCornersOfAGroupAreRound() {
        assertEquals(listOf(round, round, square, square), corners(0, 3))
        assertEquals(listOf(square, square, square, square), corners(1, 3))
        assertEquals(listOf(square, square, round, round), corners(2, 3))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aRowOutsideTheGroupIsAFault() {
        ListGroup.shape(3, 3)
    }
}
