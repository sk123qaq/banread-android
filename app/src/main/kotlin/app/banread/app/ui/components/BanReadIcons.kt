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
