@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.mashhad
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import org.json.*

val Bg = Color(0xFF07111C); val CardBg = Color(0xFF0D1A2A); val Red = Color(0xFFD7261E)

val JSONObject.isSeries get() = has("series_id")
val JSONObject.key get() = if (isSeries) "s" + optString("series_id") else (if (optString("stream_type") == "live") "l" else "m") + optString("stream_id")
val JSONObject.img get() = optString(if (isSeries) "cover" else "stream_icon")
val JSONObject.title get() = optString("name").replace(Regex("^\\s*(\\|[^|]*\\||[A-Za-z]{2,3}\\s*[|\\-])\\s*"), "").replace(Regex("[\\[(].*?[\\])]"), "").trim()
fun JSONArray.all() = list { it }

// أكمل المشاهدة
fun history(c: Context) = JSONArray(c.getSharedPreferences("cw", 0).getString("a", "[]")).all()
fun keep(c: Context, list: List<JSONObject>) = c.getSharedPreferences("cw", 0).edit().putString("a", JSONArray(list.take(30)).toString()).apply()

class MainActivity : ComponentActivity() {
  var changed by mutableStateOf(0)
  private var current: JSONObject? = null
  private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
    val m = current ?: return@registerForActivityResult
    val pos = r.data?.getLongExtra("pos", 0) ?: 0; val dur = r.data?.getLongExtra("dur", 0) ?: 0
    if (dur > 120 && pos > 30) {
      val rest = history(this).filter { it.optString("key") != m.getString("key") }
      keep(this, if (pos < dur - minOf(120, dur / 20)) listOf(m.put("pos", pos).put("dur", dur)) + rest else rest)
      changed++
    }
  }
  // m: key, url, name, img, type, season, episode, id, pos
  fun play(m: JSONObject) {
    current = m
    val i = Intent(this, PlayerActivity::class.java).putExtra("resume", m.optInt("pos"))
    listOf("url", "name", "type", "season", "episode", "id").forEach { i.putExtra(it, m.optString(it)) }
    player.launch(i)
  }
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    window.statusBarColor = android.graphics.Color.parseColor("#07111c")
    setContent {
      MaterialTheme(darkColorScheme(primary = Red, background = Bg, surface = Bg, surfaceContainer = CardBg, secondaryContainer = Red)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Surface(Modifier.fillMaxSize()) { App(this) } }
      }
    }
  }
}

@Composable fun App(act: MainActivity) {
  var server by remember { mutableStateOf<Server?>(null) }
  var setup by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf("") }
  var input by remember { mutableStateOf<Server?>(null) }
  var attempt by remember { mutableStateOf(0) }
  LaunchedEffect(attempt) {
    error = ""
    runCatching { withContext(Dispatchers.IO) {
      input?.let { Repo.save(act, it) } ?: runCatching { Repo.server(act, true) }.getOrElse { Repo.server(act) ?: throw it }
    } }.onSuccess { server = it; setup = it == null }.onFailure { error = why(it) }
  }
  server?.let { Home(act, it) } ?: Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Text("شوف", color = Red, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
    if (setup) {
      val f = remember { mutableStateListOf("", "", "") }
      Text("أول مستخدم يدخل بيانات الاكستريم، وتُحمَّل تلقائياً لجميع المستخدمين.")
      listOf("http://server.com:8080", "Username", "Password").forEachIndexed { i, l ->
        OutlinedTextField(f[i], { f[i] = it }, Modifier.fillMaxWidth(), label = { Text(l) }, singleLine = true) }
      Button({ input = Server(f[0].trim().trimEnd('/'), f[1].trim(), f[2].trim()); attempt++ }, Modifier.fillMaxWidth()) { Text("حفظ ودخول") }
    } else if (error.isEmpty()) CircularProgressIndicator() else TextButton({ attempt++ }) { Text("إعادة المحاولة") }
    Text(error)
  }
}

@Composable fun Home(act: MainActivity, s: Server) {
  var tab by remember { mutableStateOf(0) }
  var version by remember { mutableStateOf(0) }
  var error by remember { mutableStateOf("") }
  var opened by remember { mutableStateOf<JSONObject?>(null) }
  var more by remember { mutableStateOf<Pair<String, String>?>(null) }
  // يظهر المحفوظ فوراً، وكل قائمة تنعرض أول ما توصل
  @Composable fun load(action: String) = produceState<List<JSONObject>?>(null, action, version) {
    withContext(Dispatchers.IO) { runCatching { Repo.list(act, s, action).all() } }
      .onSuccess { value = it }.onFailure { error = why(it) }
  }.value
  @Composable fun data(action: String) = load(action).orEmpty()
  val vc = data("get_vod_categories"); val sc = data("get_series_categories")
  fun path(c: JSONObject, tv: Boolean) = (if (tv) "get_series" else "get_vod_streams") + "&category_id=" + c.optString("category_id")
  BackHandler(more != null) { more = null }
  val open = { x: JSONObject -> opened = x }
  Scaffold(bottomBar = { NavigationBar(containerColor = CardBg) {
    listOf("⌂" to "الرئيسية", "▦" to "الأقسام", "▭" to "مباشر", "⌕" to "بحث", "☺" to "الحساب").forEachIndexed { i, t ->
      NavigationBarItem(tab == i, { tab = i; more = null }, { Text(t.first, fontSize = 22.sp) }, label = { Text(t.second) }) }
  } }) { pad -> Column(Modifier.padding(pad).fillMaxSize()) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Box(Modifier.size(46.dp).clip(CircleShape).background(Red), Alignment.Center) { Text("ش", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
      Text(more?.first ?: "شوف", fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
    val m = more
    if (m != null) key(m.second) { Posters(data(m.second), open) }
    else when (tab) {
      0 -> if (vc.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) {
        if (error.isEmpty()) CircularProgressIndicator() else Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(error, Modifier.padding(16.dp))
          Button({ error = ""; version++ }) { Text("إعادة المحاولة") }
        }
      } else {
        val resume = remember(act.changed) { history(act) }
        val rows = vc.map { it to false } + sc.map { it to true }
        LazyColumn {
          item {
            val hero = data(path(vc[0], false)).sortedByDescending { it.optLong("added") }.take(10)
            if (hero.isNotEmpty()) {
              val p = rememberPagerState { hero.size }
              LaunchedEffect(p.currentPage, hero.size) { delay(5000); p.animateScrollToPage((p.currentPage + 1) % hero.size) }
              HorizontalPager(p) { i ->
                Box(Modifier.fillMaxWidth().aspectRatio(2.1f).clickable { open(hero[i]) }, Alignment.Center) {
                  AsyncImage(hero[i].img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                  Text(hero[i].title, Modifier.background(Color(0x99000000)).padding(8.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                  Button({ open(hero[i]) }, Modifier.align(Alignment.BottomStart).padding(12.dp)) { Text("▶ شاهِد الآن") }
                }
              }
            }
          }
          if (resume.isNotEmpty()) item {
            Heading("أكمل المشاهدة")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              items(resume) { r -> Column(Modifier.width(130.dp).clickable { act.play(r) }) {
                AsyncImage(r.optString("img"), null, Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
                LinearProgressIndicator({ r.optInt("pos") / r.optInt("dur", 1).toFloat() }, Modifier.fillMaxWidth())
                Text(r.optString("name"), maxLines = 1) } }
            }
          }
          items(rows, key = { path(it.first, it.second) }) { (c, tv) ->
            val name = c.optString("category_name")
            Heading(name) { more = name to path(c, tv) }
            val l = load(path(c, tv))
            if (l == null) Box(Modifier.fillMaxWidth().height(230.dp), Alignment.Center) { CircularProgressIndicator() }
            else LazyRow(Modifier.height(230.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              items(l.take(20)) { Poster(it, Modifier.width(120.dp), open) } }
          }
        }
      }
      1 -> {
        var isSeries by remember { mutableStateOf(false) }
        Chips(listOf("أفلام", "مسلسلات"), if (isSeries) 1 else 0) { isSeries = it == 1 }
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          items(if (isSeries) sc else vc) { c -> Text(c.optString("category_name"), Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
            .clickable { more = c.optString("category_name") to path(c, isSeries) }
            .padding(16.dp), fontWeight = FontWeight.Bold) }
        }
      }
      2 -> {
        val live = data("get_live_streams"); val cats = data("get_live_categories")
        var sel by remember { mutableStateOf(0) }; var q by remember { mutableStateOf("") }
        Search(q, "ابحث عن قناة...") { q = it }
        Chips(listOf("الكل") + cats.map { it.optString("category_name") }, sel) { sel = it }
        val shown = live.filter { (sel == 0 || it.optString("category_id") == cats.getOrNull(sel - 1)?.optString("category_id")) && it.optString("name").contains(q, true) }
        Posters(shown) { c -> act.play(JSONObject().put("key", c.key).put("type", "live").put("url", s.url("live", c.optString("stream_id"), "m3u8"))) }
      }
      3 -> {
        var q by remember { mutableStateOf("") }
        Search(q, "ابحث عن فيلم أو مسلسل...") { q = it }
        // القائمة الكاملة تتحمل فقط عند فتح البحث
        val movies = data("get_vod_streams"); val series = data("get_series")
        if (movies.isEmpty()) Text("جاري تجهيز البحث… " + error, Modifier.padding(16.dp))
        Posters(remember(q, movies, series) { if (q.length < 2) emptyList() else (movies + series).filter { it.optString("name").contains(q, true) }.take(60) }, open)
      }
      else -> Column(Modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text("متصل بالسيرفر ✓")
        Button({ keep(act, emptyList()); act.changed++ }) { Text("مسح «أكمل المشاهدة»") }
        Button({ Repo.clear(act); error = ""; version++ }) { Text("تحديث المحتوى") }
        Text(error)
      }
    }
  } }
  opened?.let { x -> ModalBottomSheet({ opened = null }, containerColor = CardBg) { Details(act, s, x) } }
}

@Composable fun Details(act: MainActivity, s: Server, x: JSONObject) {
  val saved = history(act).firstOrNull { it.optString("key") == x.key }
  fun meta() = JSONObject().put("key", x.key).put("name", x.title).put("img", x.img)
  Text(x.title, Modifier.padding(16.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
  saved?.let { Button({ act.play(it) }, Modifier.padding(horizontal = 16.dp)) { Text("⏯ متابعة من ${it.optInt("pos") / 60} د " + it.optString("season").let { n -> if (n.isEmpty()) "" else "• م$n ح${it.optString("episode")}" }) } }
  if (!x.isSeries) {
    Button({ act.play(meta().put("type", "movie").put("id", x.optString("stream_id"))
      .put("url", s.url("movie", x.optString("stream_id"), x.optString("container_extension", "mp4")))) }, Modifier.padding(16.dp).fillMaxWidth()) { Text("▶ تشغيل") }
  } else {
    val eps by produceState<List<Pair<String, Watch>>?>(null) {
      value = withContext(Dispatchers.IO) { runCatching { Repo.episodes(s, x.optString("series_id")) }.getOrDefault(emptyList()) } }
    var season by remember { mutableStateOf(0) }
    val all = eps ?: return CircularProgressIndicator(Modifier.padding(16.dp))
    val seasons = all.map { it.second.season }.distinct()
    Chips(seasons.map { "الموسم $it" }, season) { season = it }
    LazyColumn { items(all.filter { it.second.season == seasons.getOrNull(season) }) { (label, w) ->
      Text(label, Modifier.fillMaxWidth().clickable { act.play(meta().put("type", "tv").put("url", w.url)
        .put("season", w.season).put("episode", w.episode)) }.padding(16.dp)) } }
  }
  Spacer(Modifier.height(32.dp))
}

@Composable fun Heading(t: String, more: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
  Text(t, fontSize = 21.sp, fontWeight = FontWeight.Bold)
  if (more != null) TextButton(more) { Text("المزيد") }
}
@Composable fun Chips(labels: List<String>, selected: Int, pick: (Int) -> Unit) =
  LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(labels.size) { FilterChip(it == selected, { pick(it) }, { Text(labels[it]) }) } }
@Composable fun Search(q: String, hint: String, change: (String) -> Unit) =
  OutlinedTextField(q, change, Modifier.fillMaxWidth().padding(16.dp, 8.dp), placeholder = { Text(hint) }, singleLine = true)
@Composable fun Poster(x: JSONObject, m: Modifier, open: (JSONObject) -> Unit) = Column(m.clickable { open(x) }) {
  AsyncImage(x.img, x.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)).background(CardBg), contentScale = ContentScale.Crop)
  x.optDouble("rating", 0.0).let { if (it > 0 && it <= 10) Text("IMDb $it", fontSize = 12.sp) }
  Text(x.title, maxLines = 1, fontWeight = FontWeight.Bold)
}
@Composable fun Posters(list: List<JSONObject>, open: (JSONObject) -> Unit) =
  LazyVerticalGrid(GridCells.Adaptive(105.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    items(list) { Poster(it, Modifier, open) } }