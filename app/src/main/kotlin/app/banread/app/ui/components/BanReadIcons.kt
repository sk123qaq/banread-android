package app.banread.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp


private fun PathBuilder.circle(centerX: Float, centerY: Float, radius: Float) {
    moveTo(centerX - radius, centerY)
    arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = centerX + radius, y1 = centerY)
    arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = centerX - radius, y1 = centerY)
}

/**
 * 轻量线条图标集：24dp 视口、1.6dp 描边，风格与 W2 静态原型一致，
 * 不依赖 material-icons-extended。
 */
object BanReadIcons {
    val Sparkles: ImageVector = strokeIcon("Sparkles") {
        moveTo(11f, 3f); lineTo(12.6f, 7.4f); lineTo(17f, 9f); lineTo(12.6f, 10.6f)
        lineTo(11f, 15f); lineTo(9.4f, 10.6f); lineTo(5f, 9f); lineTo(9.4f, 7.4f); close()
        moveTo(18f, 13.5f); lineTo(18.9f, 15.6f); lineTo(21f, 16.5f); lineTo(18.9f, 17.4f)
        lineTo(18f, 19.5f); lineTo(17.1f, 17.4f); lineTo(15f, 16.5f); lineTo(17.1f, 15.6f); close()
    }

    val DesktopTerminal: ImageVector = strokeIcon("DesktopTerminal") {
        moveTo(3f, 5f); lineTo(21f, 5f); lineTo(21f, 19f); lineTo(3f, 19f); close()
        moveTo(7f, 10f); lineTo(10f, 13f); lineTo(7f, 16f)
        moveTo(13f, 16f); lineTo(17f, 16f)
    }

    val CloudSync: ImageVector = strokeIcon("CloudSync") {
        moveTo(7f, 18f); curveTo(4.2f, 18f, 2.5f, 15.8f, 2.5f, 13.5f)
        curveTo(2.5f, 11.2f, 4.4f, 9.3f, 6.7f, 9.4f)
        curveTo(7.3f, 6.6f, 9.8f, 4.5f, 13f, 4.5f)
        curveTo(16.7f, 4.5f, 19.7f, 7.2f, 19.9f, 10.8f)
        curveTo(21.7f, 11.4f, 22.5f, 13f, 22f, 14.8f)
        curveTo(21.5f, 16.7f, 19.9f, 18f, 18f, 18f); lineTo(7f, 18f); close()
        moveTo(12f, 15f); lineTo(12f, 10.5f)
        moveTo(9.8f, 12.5f); lineTo(12f, 10.3f); lineTo(14.2f, 12.5f)
    }

    val ChevronRight: ImageVector = strokeIcon("ChevronRight") {
        moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f)
    }

    val ChevronDown: ImageVector = strokeIcon("ChevronDown") {
        moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f)
    }

    val ChevronUp: ImageVector = strokeIcon("ChevronUp") {
        moveTo(5f, 15f); lineTo(12f, 8f); lineTo(19f, 15f)
    }

    val QrScan: ImageVector = strokeIcon("QrScan") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
        moveTo(8f, 12f); lineTo(16f, 12f)
    }

    val QrCode: ImageVector = strokeIcon("QrCode") {
        moveTo(4f, 4f); lineTo(10f, 4f); lineTo(10f, 10f); lineTo(4f, 10f); close()
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f); close()
        moveTo(4f, 14f); lineTo(10f, 14f); lineTo(10f, 20f); lineTo(4f, 20f); close()
        moveTo(15f, 15f); lineTo(15f, 15.1f)
        moveTo(20f, 20f); lineTo(20f, 20.1f)
        moveTo(14f, 20f); lineTo(17f, 20f)
        moveTo(20f, 14f); lineTo(20f, 17f)
    }

    val LinkArrow: ImageVector = strokeIcon("LinkArrow") {
        moveTo(8f, 16f); lineTo(16f, 8f)
        moveTo(10f, 8f); lineTo(16f, 8f); lineTo(16f, 14f)
    }

    val Download: ImageVector = strokeIcon("Download") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f)
        moveTo(5f, 20f); lineTo(19f, 20f)
    }

    val MatrixGrid: ImageVector = strokeIcon("MatrixGrid") {
        moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close()
        moveTo(12f, 4f); lineTo(12f, 20f)
        moveTo(4f, 12f); lineTo(20f, 12f)
    }

    val Bookshelf: ImageVector = strokeIcon("Bookshelf") {
        moveTo(4f, 4f); lineTo(4f, 20f); lineTo(10f, 20f); lineTo(10f, 4f); close()
        moveTo(12f, 4f); lineTo(12f, 20f); lineTo(18f, 20f); lineTo(18f, 4f); close()
        moveTo(2.5f, 20f); lineTo(21.5f, 20f)
    }

    val BookArchive: ImageVector = strokeIcon("BookArchive") {
        moveTo(5f, 4.5f); curveTo(5f, 3.67f, 5.67f, 3f, 6.5f, 3f)
        lineTo(18.5f, 3f); curveTo(19.05f, 3f, 19.5f, 3.45f, 19.5f, 4f)
        lineTo(19.5f, 20f); curveTo(19.5f, 20.55f, 19.05f, 21f, 18.5f, 21f)
        lineTo(6.5f, 21f); curveTo(5.67f, 21f, 5f, 20.33f, 5f, 19.5f); close()
        moveTo(8.5f, 3f); lineTo(8.5f, 21f)
        moveTo(11.5f, 8.5f); lineTo(16.5f, 8.5f)
        moveTo(11.5f, 12.5f); lineTo(16.5f, 12.5f)
        moveTo(11.5f, 16.5f); lineTo(14.5f, 16.5f)
    }

    val ListBullet: ImageVector = strokeIcon("ListBullet") {
        moveTo(9f, 6f); lineTo(20f, 6f)
        moveTo(9f, 12f); lineTo(20f, 12f)
        moveTo(9f, 18f); lineTo(20f, 18f)
        moveTo(4.5f, 6f); lineTo(4.6f, 6f)
        moveTo(4.5f, 12f); lineTo(4.6f, 12f)
        moveTo(4.5f, 18f); lineTo(4.6f, 18f)
    }

    val GraphNodes: ImageVector = strokeIcon("GraphNodes") {
        moveTo(8.2f, 6.6f); lineTo(15.8f, 7.2f)
        moveTo(7.6f, 8.2f); lineTo(10.8f, 15.9f)
        moveTo(13.2f, 16.9f); lineTo(16.9f, 8.9f)
        circle(6f, 6f, 2.2f)
        circle(18f, 7f, 2.2f)
        circle(12f, 18f, 2.2f)
    }

    val TrendChart: ImageVector = strokeIcon("TrendChart") {
        moveTo(4f, 4f); lineTo(4f, 20f); lineTo(20f, 20f)
        moveTo(7f, 15f); lineTo(11f, 10f); lineTo(14f, 13f); lineTo(18f, 7f)
    }


    val Sort: ImageVector = strokeIcon("Sort") {
        moveTo(4f, 6f); lineTo(16f, 6f)
        moveTo(4f, 12f); lineTo(12f, 12f)
        moveTo(4f, 18f); lineTo(8f, 18f)
        moveTo(17f, 9f); lineTo(17f, 20f)
        moveTo(14.4f, 17.4f); lineTo(17f, 20f); lineTo(19.6f, 17.4f)
    }

    val Pin: ImageVector = strokeIcon("Pin") {
        moveTo(9f, 3f); lineTo(15f, 3f)
        moveTo(10f, 3f); lineTo(10f, 9f); lineTo(6.5f, 13f); lineTo(17.5f, 13f); lineTo(14f, 9f); lineTo(14f, 3f)
        moveTo(12f, 13f); lineTo(12f, 21f)
    }

    val ShieldAudit: ImageVector = strokeIcon("ShieldAudit") {
        moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12f)
        curveTo(19f, 16.5f, 15.8f, 19.6f, 12f, 21f)
        curveTo(8.2f, 19.6f, 5f, 16.5f, 5f, 12f); lineTo(5f, 6f); close()
        moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15.2f, 10.2f)
    }

    val Smartphone: ImageVector = strokeIcon("Smartphone") {
        moveTo(8.5f, 2f); lineTo(15.5f, 2f); curveTo(17f, 2f, 18f, 3f, 18f, 4.5f)
        lineTo(18f, 19.5f); curveTo(18f, 21f, 17f, 22f, 15.5f, 22f)
        lineTo(8.5f, 22f); curveTo(7f, 22f, 6f, 21f, 6f, 19.5f)
        lineTo(6f, 4.5f); curveTo(6f, 3f, 7f, 2f, 8.5f, 2f); close()
        moveTo(11f, 18f); lineTo(13f, 18f)
    }

    val Sun: ImageVector = strokeIcon("Sun") {
        circle(12f, 12f, 4f)
        moveTo(12f, 2f); lineTo(12f, 4f)
        moveTo(12f, 20f); lineTo(12f, 22f)
        moveTo(4.93f, 4.93f); lineTo(6.34f, 6.34f)
        moveTo(17.66f, 17.66f); lineTo(19.07f, 19.07f)
        moveTo(2f, 12f); lineTo(4f, 12f)
        moveTo(20f, 12f); lineTo(22f, 12f)
        moveTo(6.34f, 17.66f); lineTo(4.93f, 19.07f)
        moveTo(19.07f, 4.93f); lineTo(17.66f, 6.34f)
    }

    val AlignJustify: ImageVector = strokeIcon("AlignJustify") {
        moveTo(3f, 6f); lineTo(21f, 6f)
        moveTo(3f, 10f); lineTo(21f, 10f)
        moveTo(3f, 14f); lineTo(21f, 14f)
        moveTo(3f, 18f); lineTo(21f, 18f)
    }

    val VolumeKeys: ImageVector = strokeIcon("VolumeKeys") {
        moveTo(12f, 4f); lineTo(12f, 20f)
        moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f)
        moveTo(8f, 16f); lineTo(12f, 20f); lineTo(16f, 16f)
    }

    val Font: ImageVector = strokeIcon("Font") {
        moveTo(4f, 20f); lineTo(10.5f, 4f); lineTo(13.5f, 4f); lineTo(20f, 20f)
        moveTo(6.8f, 14.5f); lineTo(17.2f, 14.5f)
    }

    val Storage: ImageVector = strokeIcon("Storage") {
        moveTo(4f, 6f)
        curveTo(4f, 4.2f, 7.6f, 3f, 12f, 3f)
        curveTo(16.4f, 3f, 20f, 4.2f, 20f, 6f)
        curveTo(20f, 7.8f, 16.4f, 9f, 12f, 9f)
        curveTo(7.6f, 9f, 4f, 7.8f, 4f, 6f); close()
        moveTo(4f, 6f); lineTo(4f, 12f)
        curveTo(4f, 13.7f, 7.6f, 15f, 12f, 15f)
        curveTo(16.4f, 15f, 20f, 13.7f, 20f, 12f); lineTo(20f, 6f)
        moveTo(4f, 12f); lineTo(4f, 18f)
        curveTo(4f, 19.7f, 7.6f, 21f, 12f, 21f)
        curveTo(16.4f, 21f, 20f, 19.7f, 20f, 18f); lineTo(20f, 12f)
    }

    val Copy: ImageVector = strokeIcon("Copy") {
        moveTo(11f, 9f); lineTo(18f, 9f); curveTo(19.2f, 9f, 20f, 9.8f, 20f, 11f)
        lineTo(20f, 18f); curveTo(20f, 19.2f, 19.2f, 20f, 18f, 20f)
        lineTo(11f, 20f); curveTo(9.8f, 20f, 9f, 19.2f, 9f, 18f)
        lineTo(9f, 11f); curveTo(9f, 9.8f, 9.8f, 9f, 11f, 9f); close()
        moveTo(5f, 15f); lineTo(4f, 15f); curveTo(2.9f, 15f, 2f, 14.1f, 2f, 13f)
        lineTo(2f, 4f); curveTo(2f, 2.9f, 2.9f, 2f, 4f, 2f)
        lineTo(13f, 2f); curveTo(14.1f, 2f, 15f, 2.9f, 15f, 4f); lineTo(15f, 5f)
    }

    val Edit: ImageVector = strokeIcon("Edit") {
        moveTo(11f, 4f); lineTo(4f, 4f); curveTo(2.9f, 4f, 2f, 4.9f, 2f, 6f)
        lineTo(2f, 20f); curveTo(2f, 21.1f, 2.9f, 22f, 4f, 22f)
        lineTo(18f, 22f); curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f); lineTo(20f, 13f)
        moveTo(18.5f, 2.5f); curveTo(19.3f, 1.7f, 20.7f, 1.7f, 21.5f, 2.5f)
        curveTo(22.3f, 3.3f, 22.3f, 4.7f, 21.5f, 5.5f)
        lineTo(12f, 15f); lineTo(8f, 16f); lineTo(9f, 12f); close()
    }

    val Trash: ImageVector = strokeIcon("Trash") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(10f, 11f); lineTo(10f, 17f)
        moveTo(14f, 11f); lineTo(14f, 17f)
        moveTo(5f, 7f); lineTo(6f, 19f); curveTo(6.1f, 20.1f, 7f, 21f, 8f, 21f)
        lineTo(16f, 21f); curveTo(17f, 21f, 17.9f, 20.1f, 18f, 19f); lineTo(19f, 7f)
        moveTo(9f, 7f); lineTo(9f, 4f); curveTo(9f, 3.4f, 9.4f, 3f, 10f, 3f)
        lineTo(14f, 3f); curveTo(14.6f, 3f, 15f, 3.4f, 15f, 4f); lineTo(15f, 7f)
    }

    val PackageBox: ImageVector = strokeIcon("PackageBox") {
        moveTo(16.5f, 9.4f); lineTo(7.5f, 4.2f)
        moveTo(21f, 16f); lineTo(21f, 8f); curveTo(21f, 7.2f, 20.6f, 6.6f, 20f, 6.27f)
        lineTo(13f, 2.27f); curveTo(12.4f, 1.9f, 11.6f, 1.9f, 11f, 2.27f)
        lineTo(4f, 6.27f); curveTo(3.4f, 6.6f, 3f, 7.2f, 3f, 8f); lineTo(3f, 16f)
        curveTo(3f, 16.8f, 3.4f, 17.4f, 4f, 17.73f)
        lineTo(11f, 21.73f); curveTo(11.6f, 22.1f, 12.4f, 22.1f, 13f, 21.73f)
        lineTo(20f, 17.73f); curveTo(20.6f, 17.4f, 21f, 16.8f, 21f, 16f); close()
        moveTo(3.27f, 6.96f); lineTo(12f, 12.01f); lineTo(20.73f, 6.96f)
        moveTo(12f, 22f); lineTo(12f, 12f)
    }

    val Upload: ImageVector = strokeIcon("Upload") {
        moveTo(12f, 15f); lineTo(12f, 4f)
        moveTo(7f, 9f); lineTo(12f, 4f); lineTo(17f, 9f)
        moveTo(5f, 20f); lineTo(19f, 20f)
    }

    val Lock: ImageVector = strokeIcon("Lock") {
        moveTo(7f, 11f); lineTo(17f, 11f); curveTo(18.1f, 11f, 19f, 11.9f, 19f, 13f)
        lineTo(19f, 19f); curveTo(19f, 20.1f, 18.1f, 21f, 17f, 21f)
        lineTo(7f, 21f); curveTo(5.9f, 21f, 5f, 20.1f, 5f, 19f)
        lineTo(5f, 13f); curveTo(5f, 11.9f, 5.9f, 11f, 7f, 11f); close()
        moveTo(8f, 11f); lineTo(8f, 7f); curveTo(8f, 4.8f, 9.8f, 3f, 12f, 3f)
        curveTo(14.2f, 3f, 16f, 4.8f, 16f, 7f); lineTo(16f, 11f)
    }

    val Camera: ImageVector = strokeIcon("Camera") {
        moveTo(23f, 19f); curveTo(23f, 20.1f, 22.1f, 21f, 21f, 21f)
        lineTo(3f, 21f); curveTo(1.9f, 21f, 1f, 20.1f, 1f, 19f); lineTo(1f, 8f)
        curveTo(1f, 6.9f, 1.9f, 6f, 3f, 6f); lineTo(7f, 6f); lineTo(9f, 3f)
        lineTo(15f, 3f); lineTo(17f, 6f); lineTo(21f, 6f)
        curveTo(22.1f, 6f, 23f, 6.9f, 23f, 8f); close()
        circle(12f, 13f, 4f)
    }

    val Torch: ImageVector = strokeIcon("Torch") {
        moveTo(13f, 2f); lineTo(4f, 14f); lineTo(12f, 14f)
        lineTo(11f, 22f); lineTo(20f, 10f); lineTo(12f, 10f); close()
    }

    val Refresh: ImageVector = strokeIcon("Refresh") {
        moveTo(20f, 11f); curveTo(19.4f, 6.9f, 15.8f, 4f, 11.6f, 4f)
        curveTo(8.5f, 4f, 5.8f, 5.7f, 4.5f, 9f)
        moveTo(4f, 5f); lineTo(4f, 9f); lineTo(8f, 9f)
        moveTo(4f, 13f); curveTo(4.6f, 17.1f, 8.2f, 20f, 12.4f, 20f)
        curveTo(15.5f, 20f, 18.2f, 18.3f, 19.5f, 15f)
        moveTo(20f, 19f); lineTo(20f, 15f); lineTo(16f, 15f)
    }
}

private fun strokeIcon(name: String, build: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color(0xFF000000)),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = build,
        )
    }.build()
