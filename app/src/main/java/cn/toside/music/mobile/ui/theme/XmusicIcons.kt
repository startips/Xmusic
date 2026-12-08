package cn.toside.music.mobile.ui.theme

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
   * Minimalist Material Rounded dual-footprint icon (24x24dp viewport) matching
   * the optical weight and rounded geometry of Icons.Rounded.*.
   */
  val Footprint: ImageVector by lazy {
    ImageVector.Builder(
      name = "XmusicIcons.Footprint",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f,
    ).apply {
      // Left footprint (slightly higher)
      path(
        fill = SolidColor(Color.Black),
        pathFillType = PathFillType.NonZero,
      ) {
        // Forefoot rounded pad
        moveTo(7.4f, 3.0f)
        curveTo(9.1f, 3.0f, 10.4f, 4.5f, 10.3f, 6.6f)
        curveTo(10.2f, 8.6f, 9.6f, 10.7f, 8.1f, 11.1f)
        curveTo(6.7f, 11.4f, 5.5f, 10.0f, 5.2f, 8.0f)
        curveTo(4.9f, 5.5f, 5.8f, 3.0f, 7.4f, 3.0f)
        close()

        // Heel rounded oval
        moveTo(7.7f, 12.6f)
        curveTo(8.9f, 12.6f, 9.7f, 13.5f, 9.7f, 14.8f)
        curveTo(9.7f, 16.0f, 8.8f, 16.9f, 7.7f, 16.9f)
        curveTo(6.6f, 16.9f, 5.8f, 16.0f, 5.8f, 14.8f)
        curveTo(5.8f, 13.5f, 6.6f, 12.6f, 7.7f, 12.6f)
        close()
      }

      // Right footprint (slightly lower, mirrored)
      path(
        fill = SolidColor(Color.Black),
        pathFillType = PathFillType.NonZero,
      ) {
        // Forefoot rounded pad
        moveTo(16.6f, 7.1f)
        curveTo(18.2f, 7.1f, 19.1f, 9.6f, 18.8f, 12.1f)
        curveTo(18.5f, 14.1f, 17.3f, 15.5f, 15.9f, 15.2f)
        curveTo(14.4f, 14.8f, 13.8f, 12.7f, 13.7f, 10.7f)
        curveTo(13.6f, 8.6f, 14.9f, 7.1f, 16.6f, 7.1f)
        close()

        // Heel rounded oval
        moveTo(16.3f, 16.7f)
        curveTo(17.4f, 16.7f, 18.2f, 17.6f, 18.2f, 18.9f)
        curveTo(18.2f, 20.1f, 17.4f, 21.0f, 16.3f, 21.0f)
        curveTo(15.2f, 21.0f, 14.3f, 20.1f, 14.3f, 18.9f)
        curveTo(14.3f, 17.6f, 15.1f, 16.7f, 16.3f, 16.7f)
        close()
      }
    }.build()
  }
}
