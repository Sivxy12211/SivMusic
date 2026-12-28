package com.sivmusic.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Radii follow Aurora's rem scale: 0.45rem base -> 10/14/20/28 dp on Android. */
val SivShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

object SivRadius {
    val artwork = 12.dp
    val card = 20.dp
    val sheet = 28.dp
    val pill = 50
}
