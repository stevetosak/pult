package net.tosak.pult.base

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Rows that read as one rounded container: the first row rounds the top
 * corners, the last row the bottom corners, and a divider separates two rows.
 * A group of one row rounds all four corners.
 */
object ListGroup {
    val Radius: Dp = 16.dp

    /** The space between a group and the sides of the screen. */
    val Margin: Dp = 12.dp

    /** The start padding of a group's heading, so it lines up with the text of the rows. */
    val HeadingStart: Dp = Margin + 16.dp

    /** The shape of row [index] of a group of [count] rows. */
    fun shape(index: Int, count: Int, radius: Dp = Radius): Shape {
        require(count > 0 && index in 0 until count) { "row $index of $count" }
        val top = if (index == 0) radius else 0.dp
        val bottom = if (index == count - 1) radius else 0.dp
        return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    }

    /** The same shape in every state, so a pressed row keeps the group's corners. */
    fun shapes(index: Int, count: Int): ListItemShapes {
        val s = shape(index, count)
        return ListItemShapes(s, s, s, s, s, s)
    }
}

/** The heading of a group of rows. */
@Composable
fun GroupHeading(text: String) {
    Text(
        text,
        Modifier.padding(start = ListGroup.HeadingStart, top = 16.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

/**
 * Adds [items] to the list as one group (see [ListGroup]). [itemContent]
 * gets the row's shapes for its ListItem.
 */
fun <T> LazyListScope.groupedItems(
    items: List<T>,
    key: (T) -> Any,
    itemContent: @Composable (item: T, shapes: ListItemShapes) -> Unit,
) {
    itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
        Column(Modifier.padding(horizontal = ListGroup.Margin)) {
            itemContent(item, ListGroup.shapes(index, items.size))
            if (index < items.lastIndex) HorizontalDivider()
        }
    }
}
