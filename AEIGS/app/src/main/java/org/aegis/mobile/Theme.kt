package org.aegis.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// AEGIS field palette: signal orange on black, white for readable text.
val AegisOrange = Color(0xFFFF7A1A)
val AegisOrangeDim = Color(0xFFB85400)
val AegisBlack = Color(0xFF070707)
val AegisSurface = Color(0xFF111111)
val AegisSurfaceHigh = Color(0xFF1A1A1A)
val AegisLine = Color(0xFF2C2C2C)
val AegisMuted = Color(0xFF9E9E9E)
val AegisWhite = Color(0xFFF5F5F5)

private val AegisColors = darkColorScheme(
    primary = AegisOrange,
    onPrimary = Color(0xFF150900),
    primaryContainer = Color(0xFF3A1B00),
    onPrimaryContainer = Color(0xFFFFD7B5),
    secondary = Color(0xFFFFA24D),
    onSecondary = Color(0xFF1A0D00),
    background = AegisBlack,
    onBackground = AegisWhite,
    surface = AegisSurface,
    onSurface = AegisWhite,
    surfaceVariant = AegisSurfaceHigh,
    onSurfaceVariant = Color(0xFFCFCFCF),
    outline = AegisLine,
    outlineVariant = Color(0xFF232323),
    error = Color(0xFFFF5C5C),
    onError = Color(0xFF1A0000)
)

private val AegisTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp),
    labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp)
)

@Composable
fun AegisTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AegisColors, typography = AegisTypography, content = content)
}

/** Small orange rule + tracking-spaced product mark used at the top of every screen. */
@Composable
fun BrandBar() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(AegisOrange, CircleShape))
        Spacer(Modifier.width(9.dp))
        Text("AEGIS   /   FIELD SYSTEM", style = MaterialTheme.typography.labelLarge, color = AegisOrange)
        Spacer(Modifier.weight(1f))
        Text("KARNATAKA", style = MaterialTheme.typography.labelSmall, color = AegisMuted)
    }
}

/** Large screen title with a heavy orange marker for quick scanning in the field. */
@Composable
fun PageTitle(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(4.dp)
                .height(30.dp)
                .background(AegisOrange, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.headlineLarge, color = AegisWhite)
    }
}

/** Connectivity and location state as a compact outlined pill. */
@Composable
fun StatusPill(online: Boolean, location: String) {
    val settled = online && location == "GPS fix"
    Row(
        Modifier
            .fillMaxWidth()
            .background(AegisSurface, RoundedCornerShape(50))
            .border(1.dp, AegisLine, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(if (settled) AegisOrange else AegisMuted, CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "${if (online) "Online" else "Offline"}   •   $location",
            style = MaterialTheme.typography.labelMedium,
            color = if (settled) AegisWhite else AegisMuted
        )
    }
}

/** All-caps group label separated from the content below by a hairline. */
@Composable
fun SectionLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = AegisMuted)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(AegisLine))
    }
}

/** Framed content block used for onboarding copy and notices. */
@Composable
fun AegisPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(AegisSurface, RoundedCornerShape(18.dp))
            .border(1.dp, AegisLine, RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

/** Solid orange call to action. Reserve this for the one thing to do next. */
@Composable
fun PrimaryAction(label: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AegisOrange)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = AegisBlack)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFF3A1B00))
        }
        Spacer(Modifier.width(10.dp))
        Text("›", color = AegisBlack, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
}
