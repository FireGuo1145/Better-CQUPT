package cn.edu.cqupt.better.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

internal object CampusIcons {
    val Timetable = icon("Timetable", "M6,5 H18 Q21,5 21,8 V18 Q21,21 18,21 H6 Q3,21 3,18 V8 Q3,5 6,5 M7,3 V7 M17,3 V7 M3,11 H21 M8,15 H10 M14,15 H16 M8,18 H10")
    val Messages = icon("Messages", "M21,12 A8.5,8.5 0,0 1,12.5,20.5 Q10,20.5 8.35,19.5 L3,21 L4.55,16.05 A8.5,8.5 0,1 1,21,12 Z M8.5,12 h.01 M12,12 h.01 M15.5,12 h.01")
    val Profile = icon("Profile", "M16,7 A4,4 0,1 1,8,7 A4,4 0,1 1,16,7 M4,21 V19 A8,8 0,0 1,20,19 V21")
    val Refresh = icon("Refresh", "M20,7 A9,9 0,0 0,4,7 M20,3 V7 H16 M4,17 A9,9 0,0 0,20,17 M4,21 V17 H8")
    val Forward = icon("Forward", "M9,5 L16,12 L9,19")
    val Back = icon("Back", "M15,5 L8,12 L15,19")
    val Plus = icon("Plus", "M5,12 H19 M12,5 V19")
    val More = icon("More", "M5,12 h.1 M12,12 h.1 M19,12 h.1")
    val Members = icon("Members", "M12,7 A4,4 0,1 1,4,7 A4,4 0,1 1,12,7 M2,21 V19 Q2,14 8,14 Q14,14 14,19 V21 M16,4 A4,4 0,0 1,16,11 M17,14 Q22,15 22,19 V21")
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()
}
