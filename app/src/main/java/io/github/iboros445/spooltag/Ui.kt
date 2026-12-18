@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.iboros445.spooltag

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SpoolTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
        }
    }
}

@Composable
fun AppUi(a: MainActivity) {
    val st = a.app
    BackHandler(enabled = st.screen !is Screen.Home) {
        if (st.screen is Screen.Write) a.leaveWrite(Screen.Detail((st.screen as Screen.Write).session.ref.color))
        else st.back()
    }
    when (val s = st.screen) {
        Screen.Home -> HomeScreen(a)
        is Screen.Detail -> DetailScreen(a, s.color)
        is Screen.Write -> WriteScreen(a, s.session)
    }
    st.identified?.let { IdentifyDialog(a, it) }
    st.probe?.let { ProbeDialog(a, it) }
}

// ---------------------------------------------------------------- shared bits

@Composable
fun Swatch(colors: List<Color>, size: Dp) {
    val brush = if (colors.size > 1) Brush.sweepGradient(colors + colors.first())
    else SolidColor(colors.firstOrNull() ?: Color.Gray)
    Box(
        Modifier.size(size).clip(CircleShape).background(brush)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape)
    )
}

@Composable
private fun BackButton(onClick: () -> Unit) = IconButton(onClick = onClick) {
    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "חזרה")
}

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun NfcBanner(a: MainActivity) {
    val (msg, settings) = when (a.app.nfc) {
        NfcStatus.OK -> return
        NfcStatus.MISSING -> "אין NFC במכשיר הזה." to false
        NfcStatus.OFF -> "ה-NFC כבוי." to true
        NfcStatus.NO_MIFARE -> "המכשיר לא מצהיר על תמיכה ב-MIFARE Classic. ייתכן שהצריבה לא תעבוד." to false
    }
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Text(msg, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
            if (settings) TextButton(onClick = { a.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) {
                Text("הגדרות")
            }
        }
    }
}

// ---------------------------------------------------------------- home

@Composable
private fun HomeScreen(a: MainActivity) {
    val st = a.app
    Scaffold(
        topBar = { TopAppBar(title = { Text("SpoolTag") }) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(st.tab == 0, { st.tab = 0 }, { Icon(Icons.Filled.Home, null) }, label = { Text("חומרים") })
                NavigationBarItem(st.tab == 1, { st.tab = 1 }, { Icon(Icons.Filled.List, null) }, label = { Text("היסטוריה") })
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            NfcBanner(a)
            if (st.tab == 0) CatalogTab(a) else HistoryTab(a)
        }
    }
}

@Composable
private fun CatalogTab(a: MainActivity) {
    var query by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf<String?>(null) }
    val used = a.store.used
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val shown = remember(query, cat) {
        a.catalog.materials.filter { cat == null || it.category == cat }.mapNotNull { m ->
            val cs = m.colors.filter { c ->
                val hay = "${m.category} ${m.name} ${c.name} ${c.materialId}"
                words.all { hay.contains(it, ignoreCase = true) }
            }
            if (cs.isEmpty()) null else m to cs
        }
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        placeholder = { Text("חיפוש: petg black") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        singleLine = true,
    )
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item { FilterChip(cat == null, { cat = null }, { Text("הכל") }) }
        items(a.catalog.categories) { c -> FilterChip(cat == c, { cat = if (cat == c) null else c }, { Text(c) }) }
    }
    Text(
        "הצמד מדבקה לגב הטלפון כדי לזהות אותה",
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((m, cs) in shown) {
            item(key = "h/${m.category}/${m.name}", span = { GridItemSpan(maxLineSpan) }) {
                Text(m.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            items(cs, key = { "c/${m.category}/${m.name}/${it.name}" }) { c ->
                ColorCell(c, c.dumps.count { it.index !in used }) { a.app.screen = Screen.Detail(c) }
            }
        }
    }
}

@Composable
private fun ColorCell(c: FColor, free: Int, onClick: () -> Unit) {
    Card(onClick = onClick) {
        Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Swatch(c.swatch, 44.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                c.name, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$free/${c.dumps.size} פנויים", style = MaterialTheme.typography.labelSmall,
                color = if (free == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryTab(a: MainActivity) {
    val h = a.store.history
    if (h.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("עוד לא נצרבו מדבקות", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val fmt = remember { SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault()) }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(h) { e ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Swatch(listOf(hexColor(e.hex)), 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = MaterialTheme.typography.bodyLarge)
                        Mono("UID ${e.uid} · ${fmt.format(Date(e.time))}")
                    }
                    when (e.ams) {
                        AmsSafety.SAFE -> Text("עמיד ל-AMS", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        AmsSafety.VULNERABLE -> Text("AMS יהרוס", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                        AmsSafety.UNKNOWN -> {}
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- colour detail

@Composable
private fun DetailScreen(a: MainActivity, c: FColor) {
    val used = a.store.used
    var sel by remember(c) { mutableStateOf(c.dumps.firstOrNull { it.index !in used } ?: c.dumps.first()) }
    var confirm by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(c.material.name) }, navigationIcon = { BackButton { a.app.back() } }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = { confirm = true },
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(52.dp),
                ) { Text("צרוב מדבקה (#${sel.n})") }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            NfcBanner(a)
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(c.swatch, 64.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(c.name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${c.type} · ${c.materialId} · ${c.variant}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoChip("פיה", "${c.nozzleMin}–${c.nozzleMax}°")
                InfoChip("משטח", "${c.bed}°")
                if (c.dryTemp > 0) InfoChip("ייבוש", "${c.dryTemp}° · ${c.dryHours}ש׳")
            }
            Text(
                "בחר דאמפ. לכל גליל צריך UID משלו, אחרת ה-AMS מערבב ביניהם את מעקב הכמות.",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            c.dumps.forEach { d ->
                val isUsed = d.index in used
                Row(
                    Modifier.fillMaxWidth().clickable { sel = d }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = sel === d, onClick = { sel = d })
                    Text("#${d.n}", Modifier.width(36.dp))
                    Mono(d.uid, Modifier.weight(1f))
                    if (isUsed) Text("בשימוש", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { a.store.setUsed(d.index, !isUsed) }) { Text(if (isUsed) "שחרר" else "סמן") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("לצרוב ${c.name} #${sel.n}?") },
        text = {
            Text(
                (if (sel.index in used) "הדאמפ הזה כבר מסומן כבשימוש על מדבקה אחרת.\n\n" else "") +
                    "אחרי הצריבה המדבקה ננעלת לתמיד ואי אפשר לצרוב אותה שוב. " +
                    "הצריבה בשני שלבים: קודם UID (שום דבר לא ננעל), ואז הנתונים."
            )
        },
        confirmButton = { TextButton(onClick = { confirm = false; a.startWrite(sel) }) { Text("צרוב") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("ביטול") } },
    )
}

@Composable
private fun InfoChip(label: String, value: String) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}

// ---------------------------------------------------------------- write flow

@Composable
private fun WriteScreen(a: MainActivity, ws: WriteSession) {
    val ref = ws.ref
    val exit = { a.leaveWrite(Screen.Detail(ref.color)) }
    Scaffold(
        topBar = { TopAppBar(title = { Text("צריבה") }, navigationIcon = { BackButton(exit) }) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Swatch(ref.color.swatch, 72.dp)
            Spacer(Modifier.height(12.dp))
            Text(ref.color.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Mono("#${ref.n} · UID ${ref.uid}")
            Spacer(Modifier.height(40.dp))
            when (val p = ws.phase) {
                Phase.Wait -> Step(
                    "הצמד מדבקה ריקה לגב הטלפון",
                    "שלב 1 מתוך 2: הגדרת ה-UID. בשלב הזה שום דבר עוד לא ננעל.",
                )
                Phase.Working -> {
                    if (ws.progress > 0f) CircularProgressIndicator(progress = { ws.progress }, modifier = Modifier.size(64.dp))
                    else CircularProgressIndicator(Modifier.size(64.dp))
                    Spacer(Modifier.height(16.dp))
                    Step("כותב… אל תזיז את הטלפון", null)
                }
                is Phase.Retap -> Step(
                    "הרם את הטלפון מהמדבקה והצמד שוב",
                    "ה-UID עודכן ל-${p.uid}. שלב 2 מתוך 2: כתיבת הנתונים ונעילה.",
                )
                is Phase.Done -> {
                    if (p.ams == AmsSafety.VULNERABLE) {
                        Icon(Icons.Filled.Warning, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(12.dp))
                        Step("נצרבה, אבל ה-AMS יהרוס אותה", AMS_VULNERABLE)
                    } else {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Step(
                            "המדבקה מוכנה",
                            "הדבק אותה על הגליל, קרוב למרכז, והכנס ל-AMS.\n\n" +
                                if (p.ams == AmsSafety.SAFE) AMS_SAFE else AMS_UNKNOWN,
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    val next = ref.color.dumps.firstOrNull { it.index !in a.store.used }
                    if (next != null) Button(onClick = { a.startWrite(next) }, Modifier.fillMaxWidth()) {
                        Text("צרוב עוד מדבקה באותו צבע (#${next.n})")
                    }
                    OutlinedButton(onClick = { a.leaveWrite(Screen.Home) }, Modifier.fillMaxWidth()) { Text("סיום") }
                }
                is Phase.Failed -> {
                    Icon(Icons.Filled.Warning, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Step(if (p.retry) "הצמד שוב כדי להמשיך" else "הצריבה נעצרה", p.msg)
                    Spacer(Modifier.height(24.dp))
                    if (!p.retry) Button(onClick = { ws.phase = Phase.Wait }, Modifier.fillMaxWidth()) {
                        Text("נסה עם מדבקה אחרת")
                    }
                    OutlinedButton(onClick = exit, Modifier.fillMaxWidth()) { Text("חזרה") }
                }
            }
        }
    }
}

@Composable
private fun Step(title: String, body: String?) {
    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    if (body != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- identify

@Composable
private fun IdentifyDialog(a: MainActivity, r: Identified) {
    val close = { a.app.identified = null }
    val name = r.ref?.let { "${it.color.title} #${it.n}" }
    val (title, body) = when (r.kind) {
        TagKind.BLANK -> "מדבקה ריקה" to "מוכנה לצריבה. בחר חומר וצבע ולחץ \"צרוב\"."
        TagKind.WRITTEN -> "מדבקה צרובה" to "$name\nהדאמפ סומן כבשימוש."
        TagKind.PARTIAL -> "צריבה שלא הסתיימה" to "ה-UID כבר שייך ל-$name אבל הנתונים עוד לא נכתבו."
        TagKind.LOCKED -> "מדבקה נעולה" to
            ("מפתחות לא ברירת מחדל ולא מוכרים: כנראה תג מקורי של Bambu, או מדבקה שהצריבה שלה נכשלה." +
                (name?.let { "\nה-UID תואם ל-$it אבל התוכן לא." } ?: ""))
        TagKind.NOT_CLASSIC -> "לא MIFARE Classic" to "סוג התג: ${r.info}"
        TagKind.READ_ERROR -> "שגיאת קריאה" to "החזק את הטלפון יציב על המדבקה ונסה שוב."
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column {
                r.ref?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Swatch(it.color.swatch, 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(it.color.title)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(body)
                Spacer(Modifier.height(8.dp))
                Mono("UID ${r.uid}")
            }
        },
        confirmButton = {
            when {
                r.kind == TagKind.PARTIAL && r.ref != null ->
                    TextButton(onClick = { a.startWrite(r.ref) }) { Text("המשך צריבה") }
                r.kind == TagKind.WRITTEN && r.ref != null ->
                    TextButton(onClick = { a.startAmsTest(r.ref) }) { Text("בדיקת עמידות ל-AMS") }
                else -> TextButton(onClick = close) { Text("סגור") }
            }
        },
        dismissButton = {
            if (r.kind == TagKind.PARTIAL || r.kind == TagKind.WRITTEN) TextButton(onClick = close) { Text("סגור") }
        },
    )
}

private const val AMS_VULNERABLE =
    "המדבקה מקבלת כתיבה לבלוק 0. ה-AMS כותב לשם זבל אחרי שהוא קורא אותה, והיא מפסיקה לעבוד לגמרי. " +
        "אל תכניס אותה ל-AMS. כנראה שכל המדבקות מאותה סדרה יתנהגו ככה: צריך מדבקות FUID " +
        "או סדרה אחרת שעוברת את הבדיקה."
private const val AMS_SAFE = "בדיקת AMS: המדבקה מסרבת לכתיבה לבלוק 0, אז ה-AMS לא יוכל להרוס אותה."
private const val AMS_UNKNOWN = "בדיקת AMS לא הושלמה. אפשר לבדוק שוב מחלון הזיהוי (הצמד את המדבקה במסך הראשי)."

@Composable
private fun ProbeDialog(a: MainActivity, p: Probe) {
    val close = { a.app.probe = null }
    val (title, body) = when (p) {
        is Probe.Armed -> "הצמד את המדבקה שוב" to "הרם את הטלפון והצמד אותו למדבקה כדי להריץ את הבדיקה. אל תזיז אותו בזמן הבדיקה."
        is Probe.Running -> "בודק…" to "אל תזיז את הטלפון."
        is Probe.Result -> when (p.ams) {
            AmsSafety.SAFE -> "עמידה ל-AMS" to AMS_SAFE
            AmsSafety.VULNERABLE -> "ה-AMS יהרוס אותה" to AMS_VULNERABLE
            AmsSafety.UNKNOWN -> "לא הצלחתי לבדוק" to "אין גישה לסקטור 0 עם המפתחות של הדאמפ."
        }
    }
    AlertDialog(
        onDismissRequest = close,
        icon = {
            when {
                p is Probe.Running -> CircularProgressIndicator(Modifier.size(32.dp))
                p is Probe.Result && p.ams == AmsSafety.VULNERABLE ->
                    Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                p is Probe.Result && p.ams == AmsSafety.SAFE ->
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                else -> {}
            }
        },
        title = { Text(title) },
        text = {
            Column {
                Text("${p.ref.color.title} #${p.ref.n}")
                Spacer(Modifier.height(8.dp))
                Text(body)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(if (p is Probe.Result) "סגור" else "ביטול") } },
    )
}
