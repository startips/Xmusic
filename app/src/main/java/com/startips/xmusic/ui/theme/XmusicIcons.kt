package com.startips.xmusic.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom Material Rounded-styled vector icons not bundled in material-icons-extended.
 */
object XmusicIcons {

  /**
   * Soft organic Material Rounded dual-footprint icon (24x24dp viewport) with gentle
   * contoured soles and minimalist rounded toe dots matching Icons.Rounded.* optical weight.
   */
  val Footprint: ImageVector by lazy {
    ImageVector.Builder(
      name = "XmusicIcons.Footprint",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f,
    ).apply {
      // Left footprint (upper-left, subtle natural outward stride)
      path(
        fill = SolidColor(Color.Black),
        pathFillType = PathFillType.NonZero,
      ) {
        // Left toe 1 (big toe)
        moveTo(9.1f, 3.6f)
        curveTo(9.1f, 4.35f, 8.55f, 4.95f, 7.85f, 4.95f)
        curveTo(7.15f, 4.95f, 6.6f, 4.35f, 6.6f, 3.6f)
        curveTo(6.6f, 2.85f, 7.15f, 2.25f, 7.85f, 2.25f)
        curveTo(8.55f, 2.25f, 9.1f, 2.85f, 9.1f, 3.6f)
        close()

        // Left toe 2 (middle)
        moveTo(6.35f, 4.65f)
        curveTo(6.35f, 5.25f, 5.9f, 5.75f, 5.35f, 5.75f)
        curveTo(4.8f, 5.75f, 4.35f, 5.25f, 4.35f, 4.65f)
        curveTo(4.35f, 4.05f, 4.8f, 3.55f, 5.35f, 3.55f)
        curveTo(5.9f, 3.55f, 6.35f, 4.05f, 6.35f, 4.65f)
        close()

        // Left toe 3 (outer)
        moveTo(4.65f, 6.55f)
        curveTo(4.65f, 7.05f, 4.25f, 7.45f, 3.8f, 7.45f)
        curveTo(3.35f, 7.45f, 2.95f, 7.05f, 2.95f, 6.55f)
        curveTo(2.95f, 6.05f, 3.35f, 5.65f, 3.8f, 5.65f)
        curveTo(4.25f, 5.65f, 4.65f, 6.05f, 4.65f, 6.55f)
        close()

        // Left contoured organic sole (arch curves gently inward)
        moveTo(7.4f, 6.1f)
        curveTo(9.15f, 6.0f, 10.35f, 7.35f, 10.15f, 9.35f)
        curveTo(10.0f, 10.75f, 9.2f, 11.75f, 9.25f, 13.15f)
        curveTo(9.3f, 14.35f, 9.65f, 15.1f, 9.4f, 16.05f)
        curveTo(9.1f, 17.15f, 8.1f, 17.75f, 7.0f, 17.6f)
        curveTo(5.85f, 17.45f, 5.15f, 16.45f, 5.25f, 15.2f)
        curveTo(5.35f, 14.0f, 5.95f, 13.15f, 5.75f, 11.75f)
        curveTo(5.55f, 10.45f, 4.75f, 9.55f, 4.95f, 8.15f)
        curveTo(5.15f, 6.85f, 6.1f, 6.18f, 7.4f, 6.1f)
        close()
      }

      // Right footprint (lower-right, mirrored natural stride)
      path(
        fill = SolidColor(Color.Black),
        pathFillType = PathFillType.NonZero,
      ) {
        // Right toe 1 (big toe)
        moveTo(17.4f, 7.65f)
        curveTo(17.4f, 8.4f, 16.85f, 9.0f, 16.15f, 9.0f)
        curveTo(15.45f, 9.0f, 14.9f, 8.4f, 14.9f, 7.65f)
        curveTo(14.9f, 6.9f, 15.45f, 6.3f, 16.15f, 6.3f)
        curveTo(16.85f, 6.3f, 17.4f, 6.9f, 17.4f, 7.65f)
        close()

        // Right toe 2 (middle)
        moveTo(19.65f, 8.7f)
        curveTo(19.65f, 9.3f, 19.2f, 9.8f, 18.65f, 9.8f)
        curveTo(18.1f, 9.8f, 17.65f, 9.3f, 17.65f, 8.7f)
        curveTo(17.65f, 8.1f, 18.1f, 7.6f, 18.65f, 7.6f)
        curveTo(19.2f, 7.6f, 19.65f, 8.1f, 19.65f, 8.7f)
        close()

        // Right toe 3 (outer)
        moveTo(21.05f, 10.6f)
        curveTo(21.05f, 11.1f, 20.65f, 11.5f, 20.2f, 11.5f)
        curveTo(19.75f, 11.5f, 19.35f, 11.1f, 19.35f, 10.6f)
        curveTo(19.35f, 10.1f, 19.75f, 9.7f, 20.2f, 9.7f)
        curveTo(20.65f, 9.7f, 21.05f, 10.1f, 21.05f, 10.6f)
        close()

        // Right contoured organic sole
        moveTo(16.6f, 10.15f)
        curveTo(17.9f, 10.23f, 18.85f, 10.9f, 19.05f, 12.2f)
        curveTo(19.25f, 13.6f, 18.45f, 14.5f, 18.25f, 15.8f)
        curveTo(18.05f, 17.2f, 18.65f, 18.05f, 18.75f, 19.25f)
        curveTo(18.85f, 20.5f, 18.15f, 21.5f, 17.0f, 21.65f)
        curveTo(15.9f, 21.8f, 14.9f, 21.2f, 14.6f, 20.1f)
        curveTo(14.35f, 19.15f, 14.7f, 18.4f, 14.75f, 17.2f)
        curveTo(14.8f, 15.8f, 14.0f, 14.8f, 13.85f, 13.4f)
        curveTo(13.65f, 11.4f, 14.85f, 10.05f, 16.6f, 10.15f)
        close()
      }
    }.build()
  }
}
