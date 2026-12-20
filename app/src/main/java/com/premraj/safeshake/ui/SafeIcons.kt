package com.premraj.safeshake.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Local vectors keep every control clear at large font sizes and without network assets. */
internal enum class SafeSymbol(val path: String) {
    SHIELD("M12 3 L20 6 V11 C20 16 16 19 12 21 C8 19 4 16 4 11 V6 Z M8 12 L11 15 L16 9"),
    FLASHLIGHT("M8 3 H16 V7 L14 11 V21 H10 V11 L8 7 Z M8 7 H16 M11 14 H13"),
    FOLDER("M2 6 H10 L12 8 H22 V21 H2 Z M2 6 V3 H9 L12 6 H20 V8"),
    CAMERA("M3 7 H7 L9 4 H15 L17 7 H21 V21 H3 Z M16 14 A4 4 0 1 1 8 14 A4 4 0 1 1 16 14"),
    SOS("M12 3 L22 20 H2 Z M12 9 V14 M12 17 V17.2"),
    PHONE("M5 3 H8 L10 8 L7 10 C8.5 13 11 15.5 14 17 L16 14 L21 16 V19 C21 20 20 21 19 21 C10 20 4 14 3 5 C3 4 4 3 5 3 Z"),
    CONTACTS("M15 8 A3 3 0 1 1 9 8 A3 3 0 1 1 15 8 M5 21 V19 C5 15 19 15 19 19 V21 M3 5 H5 M3 10 H5 M3 15 H5"),
    LOCATION("M19 10 C19 15 12 21 12 21 C12 21 5 15 5 10 A7 7 0 0 1 19 10 Z M15 10 A3 3 0 1 1 9 10 A3 3 0 1 1 15 10"),
    MESSAGE("M4 4 H20 V17 H9 L4 21 Z M8 8 H16 M8 12 H14"),
    QUIET("M9 5 L5 9 H2 V15 H5 L9 19 Z M13 9 L21 17 M21 9 L13 17"),
    SETTINGS("M12 8 A4 4 0 1 1 12 16 A4 4 0 1 1 12 8 M10 2 H14 L15 5 L18 6 L21 5 L23 9 L21 12 L23 15 L21 19 L18 18 L15 19 L14 22 H10 L9 19 L6 18 L3 19 L1 15 L3 12 L1 9 L3 5 L6 6 L9 5 Z"),
    TEST("M8 2 H16 M10 2 V9 L4 19 Q3 22 6 22 H18 Q21 22 20 19 L14 9 V2 M7 16 H17"),
    AUDIO("M9 5 A3 3 0 0 1 15 5 V12 A3 3 0 0 1 9 12 Z M5 10 V12 A7 7 0 0 0 19 12 V10 M12 19 V22 M8 22 H16"),
    CHECK("M4 12 L9 17 L20 6"),
    WARNING("M12 3 L22 20 H2 Z M12 9 V14 M12 17 V17.2"),
    LOCK("M6 10 H18 V21 H6 Z M8 10 V6 A4 4 0 0 1 16 6 V10 M12 14 V17"),
    ADD("M12 4 V20 M4 12 H20"),
    DELETE("M3 6 H21 M9 6 V3 H15 V6 M5 6 L6 21 H18 L19 6 M10 10 V17 M14 10 V17"),
    STAR("M12 2 L15 8 L22 9 L17 14 L18 21 L12 18 L6 21 L7 14 L2 9 L9 8 Z"),
    CHEVRON("M9 5 L16 12 L9 19"),
    PLAY("M7 3 L21 12 L7 21 Z"),
    STOP("M5 5 H19 V19 H5 Z"),
    REFRESH("M20 9 A8 8 0 1 0 20 15 M20 3 V9 H14"),
    SHARE("M16 5 A3 3 0 1 0 22 5 A3 3 0 1 0 16 5 M2 12 A3 3 0 1 0 8 12 A3 3 0 1 0 2 12 M16 19 A3 3 0 1 0 22 19 A3 3 0 1 0 16 19 M8 11 L16 6 M8 13 L16 18"),
    NOTIFICATIONS("M5 17 H19 L17 14 V9 A5 5 0 0 0 7 9 V14 Z M10 21 H14 M12 2 V4"),
    BATTERY("M7 4 H17 V22 H7 Z M10 1 H14 M10 8 H14 V18 H10 Z"),
    HELP("M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M9 8 A3 3 0 0 1 15 8 C15 11 12 10 12 14 M12 18 V18.2"),
    ;

    val vector: ImageVector by lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    }
}

@Composable
internal fun SafeIcon(
    symbol: SafeSymbol,
    description: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) = Icon(symbol.vector, description, modifier.size(24.dp), tint)

@Composable
internal fun IconLabel(symbol: SafeSymbol, text: String) {
    SafeIcon(symbol)
    Spacer(Modifier.width(8.dp))
    Text(text)
}

@Composable
internal fun ExpandableSection(
    title: String,
    symbol: SafeSymbol = SafeSymbol.HELP,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SafeIcon(symbol)
                Spacer(Modifier.width(12.dp))
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                SafeIcon(SafeSymbol.CHEVRON, if (expanded) "Collapse $title" else "Expand $title", Modifier.rotate(if (expanded) 90f else 0f))
            }
        }
        if (expanded) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
