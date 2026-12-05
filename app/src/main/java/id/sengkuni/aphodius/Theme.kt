package id.sengkuni.aphodius

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design system Aphodius (lihat 00-design-system.svg).
 * Nama lama (Ocean, Aqua, Navy, Surface, Muted, Brand) dipertahankan agar layar lain tetap jalan.
 */
/** Satu set warna tema. Default "samudra" = warna asli Aphodius. */
data class Pal(
    val name: String, val ocean: Color, val aqua: Color, val navy: Color, val surface: Color, val high: Color,
    val outline: Color, val muted: Color, val subtle: Color, val onAqua: Color, val gold: Color,
)

val THEMES = linkedMapOf(
    "samudra" to Pal("Samudra", Color(0xFF0A84C6), Color(0xFF22C7EC), Color(0xFF050D16), Color(0xFF0D1A28), Color(0xFF15283B), Color(0xFF223850), Color(0xFFABC0D4), Color(0xFF91AAC2), Color(0xFF031019), Color(0xFFF2A33A)),
    // merah-hitam yang akrab bagi pengguna layanan streaming besar
    "bioskop" to Pal("Bioskop (merah)", Color(0xFFB20710), Color(0xFFE50914), Color(0xFF000000), Color(0xFF141414), Color(0xFF232323), Color(0xFF333333), Color(0xFFB3B3B3), Color(0xFF8C8C8C), Color(0xFFFFFFFF), Color(0xFFF5C518)),
    "malam" to Pal("Malam (ungu)", Color(0xFF6D28D9), Color(0xFFA78BFA), Color(0xFF0B0716), Color(0xFF160F26), Color(0xFF221838), Color(0xFF33264F), Color(0xFFC4B5E0), Color(0xFF9D8DBD), Color(0xFF12062B), Color(0xFFF2A33A)),
    "emas" to Pal("Emas", Color(0xFFB7791F), Color(0xFFF2B84B), Color(0xFF0E0B06), Color(0xFF1A150C), Color(0xFF272013), Color(0xFF3A301C), Color(0xFFD9C9A8), Color(0xFFB3A27F), Color(0xFF1A1205), Color(0xFFF2A33A)),
    "senja" to Pal("Senja (oranye)", Color(0xFFC2410C), Color(0xFFFB923C), Color(0xFF120804), Color(0xFF1E120A), Color(0xFF2B1A0F), Color(0xFF402816), Color(0xFFE5C7B0), Color(0xFFBFA088), Color(0xFF1A0A02), Color(0xFFFACC15)),
    "mawar" to Pal("Mawar (merah muda)", Color(0xFFBE185D), Color(0xFFF472B6), Color(0xFF14060E), Color(0xFF220D18), Color(0xFF301423), Color(0xFF47213A), Color(0xFFE8C3D6), Color(0xFFBF98AC), Color(0xFF200514), Color(0xFFF2A33A)),
    "amoled" to Pal("Amoled (hitam)", Color(0xFF3F3F46), Color(0xFFE4E4E7), Color(0xFF000000), Color(0xFF0A0A0A), Color(0xFF18181B), Color(0xFF27272A), Color(0xFFA1A1AA), Color(0xFF71717A), Color(0xFF09090B), Color(0xFFF2A33A)),
    "hutan" to Pal("Hutan (hijau)", Color(0xFF0F7A55), Color(0xFF2FD08A), Color(0xFF04110C), Color(0xFF0B1D16), Color(0xFF132B21), Color(0xFF1F3E31), Color(0xFFA8CFBF), Color(0xFF86B3A0), Color(0xFF03140D), Color(0xFFF2A33A)),
)

/**
 * Design system Aphodius. Warna dibaca dari tema aktif (state Compose), jadi mengganti tema langsung menggambar ulang layar.
 * Nama lama (Ocean, Aqua, Navy, Surface, Muted, Brand) dipertahankan agar layar lain tetap jalan.
 */
object C {
    var pal by androidx.compose.runtime.mutableStateOf(THEMES.getValue("samudra"))
    val Ocean get() = pal.ocean
    val Aqua get() = pal.aqua           // warna utama (aksi, aktif)
    val Navy get() = pal.navy           // latar
    val Surface get() = pal.surface     // kartu, bilah navigasi
    val SurfaceHigh get() = pal.high    // input, chip, tombol tonal
    val Outline get() = pal.outline     // garis tipis
    val Muted get() = pal.muted         // teks sekunder
    val Subtle get() = pal.subtle       // teks tersier
    val OnAqua get() = pal.onAqua       // teks/ikon di atas Aqua
    val Gold get() = pal.gold           // aksen: lencana & sorotan
    val Brand get() = Brush.horizontalGradient(listOf(Ocean, Aqua))
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val AFont = androidx.compose.ui.text.font.FontFamily(
    listOf(400, 500, 600, 700, 800, 900).map { w ->
        androidx.compose.ui.text.font.Font(
            R.font.montserrat, androidx.compose.ui.text.font.FontWeight(w),
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)),
        )
    }
)

@Composable
fun AphodiusTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Aqua, secondary = C.Gold, background = C.Navy, surface = C.Surface,
            surfaceVariant = C.SurfaceHigh, outline = C.Outline,
            onPrimary = C.OnAqua, onBackground = Color.White, onSurface = Color.White,
        ),
        content = { androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontFamily = AFont, color = Color.White), content) },
    )
}

/* ---------------- Logo ---------------- */
// Rasio lebar/tinggi dari res/drawable/ic_beetle.xml dan ic_wordmark.xml (dibuat tools/branding/build.py)
const val BEETLE_RATIO = 0.9006f
const val WORDMARK_RATIO = 8.3256f

@Composable
fun BeetleMark(height: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_beetle), null, modifier.size(height * BEETLE_RATIO, height))
}

@Composable
fun Wordmark(height: Dp, modifier: Modifier = Modifier, tint: Color = Color.White) {
    Icon(painterResource(R.drawable.ic_wordmark), "Aphodius", tint = tint, modifier = modifier.size(height * WORDMARK_RATIO, height))
}

/** Latar low-poly: beberapa segitiga putih transparan (sama dengan ikon aplikasi). */
@Composable
fun LowPolyBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val kx = size.width / 108f
        val ky = size.height / 108f
        fun poly(alpha: Float, vararg p: Float) {
            val path = Path()
            path.moveTo(p[0] * kx, p[1] * ky)
            var i = 2
            while (i < p.size) { path.lineTo(p[i] * kx, p[i + 1] * ky); i += 2 }
            path.close()
            drawPath(path, Color.White.copy(alpha = alpha))
        }
        poly(.06f, 0f, 0f, 62f, 0f, 0f, 58f)
        poly(.035f, 62f, 0f, 108f, 0f, 108f, 40f, 86f, 30f)
        poly(.05f, 0f, 58f, 40f, 108f, 0f, 108f)
        poly(.045f, 108f, 40f, 108f, 108f, 70f, 108f)
        poly(.02f, 0f, 58f, 62f, 0f, 86f, 30f, 40f, 108f)
    }
}

/* ---------------- Komponen ---------------- */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .background(if (selected) C.Aqua else C.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text, color = if (selected) C.OnAqua else C.Muted, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** primary = true: tombol utama (Aqua). primary = false: tonal transparan, aman di atas gambar. */
@Composable
fun AButton(text: String, icon: ImageVector?, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val fg = if (primary) C.OnAqua else Color.White
    Row(
        modifier.height(48.dp).clip(shape)
            .background(if (primary) C.Aqua else Color.White.copy(alpha = .14f))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 0.5.sp)
    }
}

/** Tombol ikon bulat. glass = true untuk di atas gambar/video. */
@Composable
fun IconBtn(
    icon: ImageVector, desc: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, glass: Boolean = false, size: Dp = 40.dp, tint: Color = Color.White,
) {
    val hit = if (size < 48.dp) 48.dp else size
    Box(
        modifier.size(hit).clip(CircleShape).clickable(onClickLabel = desc, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).clip(CircleShape).background(if (glass) Color.Black.copy(alpha = .42f) else C.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = tint, modifier = Modifier.size(size * 0.5f))
        }
    }
}
