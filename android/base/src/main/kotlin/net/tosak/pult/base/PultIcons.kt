package net.tosak.pult.base

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

/**
 * Material Symbols icons that material-icons-core lacks, as vector files
 * copied from google/material-design-icons at commit 10ecc14 (Apache-2.0,
 * assets/licenses) without their theme tint. The extended icon library would
 * add several MB to an APK without code shrinking.
 */
object PultIcons {
    val History: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.icon_history)

    val Terminal: ImageVector
        @Composable get() = ImageVector.vectorResource(R.drawable.icon_terminal)
}
